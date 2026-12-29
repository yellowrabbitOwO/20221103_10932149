package com.rabbitsong.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** 在 ExoPlayer 上實作企劃的播放順序與重複規則。 */
@OptIn(UnstableApi::class)
class RabbitPlayer(
    private val exo: ExoPlayer,
    private val onMessage: (String) -> Unit = {},
    /** 每次要開始播放前詢問；回傳 false 就維持暫停。 */
    private val mayPlay: () -> Boolean = { true },
) : ForwardingSimpleBasePlayer(exo) {

    private var mode = PlayMode()
    private var freshQueue = false
    private var errorsInRow = 0

    /** 在一輪最後一首時已換成下一輪順序，這裡留著原本的順序給「上一首」使用。 */
    private var finishedCycle: IntArray? = null

    init {
        exo.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (freshQueue && !timeline.isEmpty) {
                    freshQueue = false
                    restartShuffle()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = prepareNextCycle()

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // 單首播放後停止：回到這首開頭，再按播放就會重播
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    exo.seekTo(exo.currentMediaItemIndex, 0)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) errorsInRow = 0
                // 列表播完一次：停在列表開頭；單首播放後停止時則留在原本那首
                if (state == Player.STATE_ENDED && !exo.currentTimeline.isEmpty) {
                    exo.pause()
                    val index = if (mode.repeat == RepeatSetting.STOP_AFTER_ONE) exo.currentMediaItemIndex
                    else exo.currentTimeline.getFirstWindowIndex(exo.shuffleModeEnabled)
                    exo.seekTo(index, 0)
                }
            }

            override fun onPlayerError(error: PlaybackException) = skipBroken()
        })
    }

    fun applyMode(new: PlayMode) {
        val shuffleTurnedOn = new.shuffle && !mode.shuffle
        mode = new
        exo.repeatMode = when (new.repeat) {
            RepeatSetting.REPEAT_ONE -> Player.REPEAT_MODE_ONE
            RepeatSetting.LIST_LOOP -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        exo.pauseAtEndOfMediaItems = new.repeat == RepeatSetting.STOP_AFTER_ONE
        if (shuffleTurnedOn) restartShuffle()
        exo.shuffleModeEnabled = new.shuffle
        prepareNextCycle()
    }

    /** 即將以全新的播放列表取代目前內容。 */
    fun expectNewQueue() {
        freshQueue = true
    }

    /** 還原上次的播放列表，維持暫停，也不預先載入，所以不會跳出通知。 */
    fun restore(items: List<MediaItem>, order: List<Int>, index: Int, positionMs: Long) {
        exo.setMediaItems(items, index, positionMs)
        setOrder(order.toIntArray())
        finishedCycle = null
        prepareNextCycle()
    }

    private fun setOrder(order: IntArray) = exo.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order, order.size.toLong()))

    private fun restartShuffle() {
        finishedCycle = null
        if (exo.mediaItemCount > 0) setOrder(ShuffleQueue.startingWith(exo.currentMediaItemIndex, exo.mediaItemCount))
    }

    private fun prepareNextCycle() {
        val count = exo.mediaItemCount
        if (!mode.shuffle || count < 3 || freshQueue) return
        val current = exo.currentMediaItemIndex
        val timeline = exo.currentTimeline
        if (finishedCycle != null) {
            if (current == timeline.getLastWindowIndex(true)) return
            // 新的一輪開始：上一輪最後一首不必再固定排在最後
            val wrapped = current == timeline.getFirstWindowIndex(true)
            finishedCycle = null
            if (wrapped) setOrder(ShuffleQueue.startingWith(current, count))
        } else if (
            mode.renewEachCycle && mode.repeat != RepeatSetting.LIST_ONCE &&
            current == timeline.getLastWindowIndex(true)
        ) {
            finishedCycle = playOrder(timeline, true).toIntArray()
            setOrder(ShuffleQueue.nextCycleEndingWith(current, count))
        }
    }

    private fun skipBroken() {
        val name = exo.currentMediaItem?.mediaMetadata?.title ?: "這首歌"
        onMessage("無法播放：$name")
        val listMode = mode.repeat == RepeatSetting.LIST_LOOP || mode.repeat == RepeatSetting.LIST_ONCE
        val next = exo.currentTimeline.getNextWindowIndex(exo.currentMediaItemIndex, exo.repeatMode, exo.shuffleModeEnabled)
        if (listMode && next != C.INDEX_UNSET && ++errorsInRow < exo.mediaItemCount) {
            exo.seekTo(next, 0)
            exo.prepare()
        } else {
            errorsInRow = 0
            exo.pause()
        }
    }

    // 上一首／下一首永遠可按並會繞回；順序與重複只由 App 的設定控制，避免外部控制器改出不一致的狀態
    override fun getState(): State {
        val state = super.getState()
        if (exo.mediaItemCount == 0) return state
        return state.buildUpon().setAvailableCommands(
            state.availableCommands.buildUpon()
                .addAll(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .addAll(COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .removeAll(COMMAND_SET_SHUFFLE_MODE, COMMAND_SET_REPEAT_MODE)
                .build()
        ).build()
    }

    // App、通知欄、耳機按鍵的播放指令都會經過這裡
    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> =
        if (playWhenReady && !exo.playWhenReady && !mayPlay()) Futures.immediateVoidFuture()
        else super.handleSetPlayWhenReady(playWhenReady)

    // 停止後不保留「播放中」的意圖，否則重新準備時會跳過確認直接出聲
    override fun handleStop(): ListenableFuture<*> {
        exo.pause()
        return super.handleStop()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> jump(forward = true)
            COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ->
                if (seekCommand == COMMAND_SEEK_TO_PREVIOUS && exo.currentPosition > exo.maxSeekToPreviousPosition) exo.seekTo(0)
                else jump(forward = false)
            else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }

    private fun jump(forward: Boolean) {
        val timeline = exo.currentTimeline
        if (timeline.isEmpty) return
        val from = exo.currentMediaItemIndex
        val saved = finishedCycle
        val target = when {
            forward -> timeline.getNextWindowIndex(from, REPEAT_MODE_ALL, exo.shuffleModeEnabled)
            exo.shuffleModeEnabled && saved != null && saved.size == exo.mediaItemCount -> {
                finishedCycle = null
                setOrder(saved)
                saved[saved.size - 2]
            }
            else -> timeline.getPreviousWindowIndex(from, REPEAT_MODE_ALL, exo.shuffleModeEnabled)
        }
        if (target != C.INDEX_UNSET) exo.seekTo(target, 0)
    }

    companion object {
        fun playOrder(timeline: Timeline, shuffle: Boolean): List<Int> {
            if (timeline.isEmpty) return emptyList()
            val out = mutableListOf<Int>()
            var i = timeline.getFirstWindowIndex(shuffle)
            while (i != C.INDEX_UNSET) {
                out += i
                i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, shuffle)
            }
            return out
        }
    }
}
