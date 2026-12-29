package com.rabbitsong.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.pow

fun mediaItemFor(context: Context, data: AppData, song: Song): MediaItem = MediaItem.Builder()
    .setMediaId(song.id)
    .setUri(song.id)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(data.titleOf(song))
            .setArtist(song.artist.ifEmpty { null })
            .setArtworkUri(Covers.artworkUri(context, song, data.prefsOf(song.id).cover))
            .build()
    ).build()

/** 背景播放與通知欄的固定媒體播放器。 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var exo: ExoPlayer
    private lateinit var player: RabbitPlayer
    private var session: MediaSession? = null
    private var enhancer: LoudnessEnhancer? = null

    override fun onCreate() {
        super.onCreate()
        exo = ExoPlayer.Builder(this, RenderersFactory(this))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        val audioSession = getSystemService(AudioManager::class.java).generateAudioSessionId()
        exo.audioSessionId = audioSession
        enhancer = try {
            LoudnessEnhancer(audioSession)
        } catch (e: RuntimeException) {
            Log.w(TAG, "LoudnessEnhancer unavailable; boost disabled", e)
            null
        }
        exo.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = applyGain(Store.data.value)
            override fun onIsPlayingChanged(isPlaying: Boolean) =
                Spectrum.setPlaying(isPlaying, exo.playbackParameters.speed)
            override fun onPlaybackParametersChanged(p: PlaybackParameters) =
                Spectrum.setPlaying(exo.isPlaying, p.speed)
        })
        exo.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = saveQueue(events)
        })
        player = RabbitPlayer(exo, { Store.messages.tryEmit(it) }) { SpeakerGuard.mayStart(SpeakerGuard.isSpeaker(this)) }

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) }
        )
        // 暫停後立刻退出前景服務，通知才能滑掉；滑掉後播放器會停在 IDLE，不能再把通知叫回來
        setForegroundServiceTimeoutMs(0)
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)

        session = MediaSession.Builder(this, player)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .setCallback(Callback())
            .setMediaButtonPreferences(buttons(Store.data.value.mode))
            .build()

        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(deviceCallback, null)
        scope.launch {
            SpeakerGuard.approved.collect {
                if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
                exo.play()
            }
        }
        scope.launch {
            SpeakerGuard.waiting.collectLatest { waiting ->
                val manager = getSystemService(NotificationManager::class.java)
                if (!waiting) manager.cancel(SPEAKER_NOTIFICATION)
                else if (!SpeakerGuard.appVisible) {
                    manager.notify(SPEAKER_NOTIFICATION, speakerNotification())
                    delay(SPEAKER_TIMEOUT_MS)
                    // 已經打開 App 看到確認視窗時就不要自動取消
                    if (!SpeakerGuard.appVisible) SpeakerGuard.cancel()
                }
            }
        }

        scope.launch {
            var old: AppData? = null
            Store.data.collect { data ->
                val before = old
                old = data
                if (before?.mode != data.mode) {
                    player.applyMode(data.mode)
                    session?.setMediaButtonPreferences(buttons(data.mode))
                }
                if (before?.speed != data.speed) exo.setPlaybackSpeed(data.speed)
                if (before?.prefs != data.prefs) applyGain(data)
                if (before?.prefs != data.prefs || before.library != data.library) refreshMetadata(data)
            }
        }
        // 要在套用播放模式之後，否則還原的隨機順序會被重排
        restoreQueue()
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = onRouteChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = onRouteChanged()
    }

    private fun onRouteChanged() {
        checkRoute()
        // 系統更新實際輸出路徑可能比通知慢，稍後再確認一次
        scope.launch { delay(500); checkRoute() }
    }

    /** 播放中的歌若變成未經同意的外放，立刻暫停並詢問。 */
    private fun checkRoute() {
        val speaker = SpeakerGuard.isSpeaker(this)
        if (!speaker) SpeakerGuard.reset()
        else if (exo.playWhenReady && !SpeakerGuard.mayContinue(true)) exo.pause()
    }

    /** App 不在畫面上時改用通知確認；通知本身不發出聲音。 */
    private fun speakerNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(SPEAKER_CHANNEL, "外放確認", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(true)
            }
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun answer(action: String, code: Int) = PendingIntent.getService(
            this, code, Intent(this, PlaybackService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, SPEAKER_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("要用手機喇叭播放嗎？")
            .setContentText("沒有連接藍牙或耳機，目前音量 ${SpeakerGuard.volume(this).label}")
            .setContentIntent(open)
            .setDeleteIntent(answer(SPEAKER_NO, 1))
            .setAutoCancel(true)
            .setTimeoutAfter(SPEAKER_TIMEOUT_MS)
            .addAction(Notification.Action.Builder(null, "外放播放", answer(SPEAKER_YES, 2)).build())
            .addAction(Notification.Action.Builder(null, "不要播放", answer(SPEAKER_NO, 1)).build())
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            SPEAKER_YES -> SpeakerGuard.approve()
            SPEAKER_NO -> SpeakerGuard.cancel()
            else -> return super.onStartCommand(intent, flags, startId)
        }
        return START_NOT_STICKY
    }

    private var restored = false

    private fun restoreQueue() {
        val data = Store.data.value
        val songs = data.library.associateBy { it.id }
        val queue = Store.queue.value.keepOnly(songs.keys)
        val last = Store.position.value
        if (queue.songIds.isNotEmpty()) {
            val same = Store.queue.value.songIds == queue.songIds && queue.songIds.getOrNull(last.index) == last.songId
            val index = if (same) last.index else queue.songIds.indexOf(last.songId)
            player.restore(
                queue.songIds.map { mediaItemFor(this, data, songs.getValue(it)) }, queue.order,
                index.coerceAtLeast(0), if (index >= 0) last.positionMs else 0,
            )
        }
        restored = true
        scope.launch {
            // 播放中定期記錄位置，App 被系統強制關閉也只差幾秒
            while (true) { delay(5_000); if (exo.isPlaying) savePosition() }
        }
    }

    private fun saveQueue(events: Player.Events) {
        if (!restored) return
        if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
            Store.queue.value = SavedQueue(
                List(exo.mediaItemCount) { exo.getMediaItemAt(it).mediaId }, RabbitPlayer.playOrder(exo.currentTimeline, true),
            )
        }
        savePosition()
    }

    private fun savePosition() {
        val id = exo.currentMediaItem?.mediaId.orEmpty()
        Store.position.value = SavedPosition(id, exo.currentMediaItemIndex, exo.currentPosition)
    }

    /** 降低音量用播放器音量，提高音量用內建限幅的 LoudnessEnhancer，避免爆音。 */
    private fun applyGain(data: AppData) {
        val db = exo.currentMediaItem?.let { data.prefsOf(it.mediaId).gainDb } ?: 0f
        exo.volume = if (db < 0) 10f.pow(db / 20f) else 1f
        try {
            enhancer?.setTargetGain((db.coerceAtLeast(0f) * 100).toInt())
            enhancer?.enabled = db > 0
        } catch (e: RuntimeException) {
            Log.w(TAG, "setTargetGain failed", e)
        }
    }

    /** 改了歌名或圖片時，同步更新佇列與通知欄，不中斷播放。 */
    private fun refreshMetadata(data: AppData) {
        val songs = data.library.associateBy { it.id }
        for (i in 0 until exo.mediaItemCount) {
            val old = exo.getMediaItemAt(i)
            val new = mediaItemFor(this, data, songs[old.mediaId] ?: continue)
            if (new.mediaMetadata.title != old.mediaMetadata.title ||
                new.mediaMetadata.artworkUri != old.mediaMetadata.artworkUri
            ) exo.replaceMediaItem(i, new)
        }
    }

    /** 系統會自動放上一首、播放、下一首與進度條，剩下兩格給順序與重複。 */
    private fun buttons(mode: PlayMode) = listOf(
        button(mode.order.icon, mode.order.label, ORDER),
        button(mode.repeat.icon, mode.repeat.label, REPEAT),
    )

    private fun button(icon: Int, label: String, command: SessionCommand) =
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(icon)
            .setDisplayName(label)
            .setSessionCommand(command)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()

    private inner class Callback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo) =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(ORDER).add(REPEAT).build()
                ).build()

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ORDER.customAction -> Store.update { it.copy(mode = it.mode.nextOrder()) }
                REPEAT.customAction -> Store.update { it.copy(mode = it.mode.nextRepeat()) }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        // 控制端只傳歌曲 ID，這裡補回實際檔案位置
        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            val data = Store.data.value
            val songs = data.library.associateBy { it.id }
            return Futures.immediateFuture(
                mediaItems.mapNotNull { songs[it.mediaId] }.map { mediaItemFor(this@PlaybackService, data, it) }
            )
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            player.expectNewQueue()
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        savePosition()
        restored = false
        scope.cancel()
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceCallback)
        getSystemService(NotificationManager::class.java).cancel(SPEAKER_NOTIFICATION)
        SpeakerGuard.reset()
        Spectrum.setPlaying(false, 1f)
        session?.release()
        session = null
        exo.release()
        enhancer?.release()
        super.onDestroy()
    }

    private class RenderersFactory(context: Context) : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink = DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(TeeAudioProcessor(Spectrum)))
            .build()
    }

    companion object {
        private const val TAG = "PlaybackService"
        private const val SPEAKER_CHANNEL = "speaker"
        private const val SPEAKER_NOTIFICATION = 77
        private const val SPEAKER_TIMEOUT_MS = 60_000L
        const val SPEAKER_YES = "com.rabbitsong.SPEAKER_YES"
        const val SPEAKER_NO = "com.rabbitsong.SPEAKER_NO"
        private val ORDER = SessionCommand("com.rabbitsong.ORDER", Bundle.EMPTY)
        private val REPEAT = SessionCommand("com.rabbitsong.REPEAT", Bundle.EMPTY)
    }
}
