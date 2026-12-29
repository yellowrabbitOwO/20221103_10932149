package com.rabbitsong.player

import android.app.Application
import android.content.ComponentName
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

/** 畫面用的播放狀態與操作。 */
class PlayerUi {
    data class QueueEntry(val index: Int, val songId: String)

    var songId by mutableStateOf<String?>(null)
    var index by mutableStateOf(0)
    var playing by mutableStateOf(false)
    var durationMs by mutableStateOf(0L)
    /** 依實際播放順序排列（隨機時就是隨機後的順序）。 */
    var queue by mutableStateOf<List<QueueEntry>>(emptyList())
    private var player: Player? = null

    /** 測試可直接指定，正常情況由播放器提供。 */
    var fixedPosition: Long? = null
    val positionMs: Long get() = fixedPosition ?: player?.currentPosition ?: 0

    fun attach(p: Player) {
        player = p
        p.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = sync(player)
        })
        sync(p)
    }

    private fun sync(p: Player) {
        songId = p.currentMediaItem?.mediaId
        index = p.currentMediaItemIndex
        playing = p.playWhenReady && p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED
        // 還原後尚未載入音檔時，先用掃描到的長度，進度條才能顯示與拖曳
        durationMs = p.duration.takeIf { it > 0 }
            ?: Store.data.value.library.find { it.id == songId }?.durationMs ?: 0
        val timeline = p.currentTimeline
        queue = if (timeline.windowCount != p.mediaItemCount) emptyList()
        else RabbitPlayer.playOrder(timeline, p.shuffleModeEnabled).map { QueueEntry(it, p.getMediaItemAt(it).mediaId) }
    }

    private fun item(id: String) = MediaItem.Builder().setMediaId(id).build()

    fun play(songIds: List<String>, start: String) = player?.run {
        setMediaItems(songIds.map(::item), songIds.indexOf(start).coerceAtLeast(0), 0)
        prepare()
        play()
    }

    /** 播放整組歌曲：順序播放從第一首開始，隨機播放則隨機挑一首開始。 */
    fun playAll(songIds: List<String>, shuffle: Boolean) {
        if (songIds.isNotEmpty()) play(songIds, if (shuffle) songIds.random() else songIds.first())
    }

    fun toggle() = player?.run {
        if (playing) pause() else {
            if (playbackState == Player.STATE_IDLE) prepare()
            play()
        }
    }

    fun next() = player?.seekToNextMediaItem()
    fun previous() = player?.seekToPrevious()
    fun seekTo(ms: Long) = player?.seekTo(ms.coerceIn(0, durationMs.coerceAtLeast(0)))
    fun seekBy(seconds: Int) = seekTo(positionMs + seconds * 1000L)

    fun jumpTo(index: Int) = player?.run {
        seekTo(index, 0)
        if (playbackState == Player.STATE_IDLE) prepare()
        play()
    }

    fun removeFromQueue(index: Int) = player?.removeMediaItem(index)

    fun release() {
        (player as? MediaController)?.release()
        player = null
    }
}

class PlayerViewModel(app: Application) : AndroidViewModel(app) {
    val ui = PlayerUi()

    init {
        viewModelScope.launch {
            try {
                val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
                ui.attach(MediaController.Builder(app, token).buildAsync().await())
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Store.messages.tryEmit("播放服務啟動失敗：${e.message}")
            }
        }
    }

    override fun onCleared() = ui.release()
}
