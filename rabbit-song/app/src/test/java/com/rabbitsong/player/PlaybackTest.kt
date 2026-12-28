package com.rabbitsong.player

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 用真正的 ExoPlayer 播放短 WAV，驗證順序與重複規則。 */
@RunWith(AndroidJUnit4::class)
class PlaybackTest {
    private lateinit var exo: ExoPlayer
    private lateinit var player: RabbitPlayer
    private val heard = mutableListOf<Int>()

    private fun wav(name: String): Uri {
        val pcm = 8000 / 5 * 2
        val b = ByteBuffer.allocate(44 + pcm).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + pcm).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(8000).putInt(16000).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm)
        val f = File.createTempFile(name, ".wav").apply { writeBytes(b.array()) }
        return Uri.fromFile(f)
    }

    @Before fun setUp() {
        exo = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext()).build()
        player = RabbitPlayer(exo)
        exo.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) heard += exo.currentMediaItemIndex
            }
        })
    }

    @After fun tearDown() = exo.release()

    private fun start(mode: PlayMode, count: Int, at: Int) {
        player.applyMode(mode)
        player.expectNewQueue()
        heard += at
        exo.setMediaItems(List(count) { MediaItem.fromUri(wav("song$it")) }, at, 0)
        exo.prepare()
        exo.play()
    }

    private fun runUntil(done: () -> Boolean) =
        androidx.media3.test.utils.robolectric.RobolectricUtil.runMainLooperUntil { done() }

    @Test fun `list once plays to the end and rewinds to the top`() {
        start(PlayMode(repeat = RepeatSetting.LIST_ONCE), 3, 1)
        runUntil { !exo.playWhenReady }
        assertEquals(listOf(1, 2, 0), heard)
        assertEquals(0, exo.currentMediaItemIndex)
    }

    @Test fun `shuffle list once plays every song exactly once`() {
        start(PlayMode(shuffle = true, repeat = RepeatSetting.LIST_ONCE), 6, 4)
        runUntil { !exo.playWhenReady }
        assertEquals(4, heard.first())
        assertEquals((0..5).toSet(), heard.take(6).toSet())
    }

    @Test fun `stop after one pauses at the start of the same song`() {
        start(PlayMode(repeat = RepeatSetting.STOP_AFTER_ONE), 3, 1)
        runUntil { !exo.playWhenReady }
        runUntil { exo.currentPosition == 0L }
        assertEquals(1, exo.currentMediaItemIndex)
        exo.play()
        runUntil { !exo.playWhenReady }
        assertEquals(1, exo.currentMediaItemIndex)
    }

    @Test fun `stop after one works on the last song`() {
        start(PlayMode(repeat = RepeatSetting.STOP_AFTER_ONE), 2, 1)
        runUntil { !exo.playWhenReady }
        TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(exo)
        assertEquals(1, exo.currentMediaItemIndex)
        assertEquals(0L, exo.currentPosition)
    }

    @Test fun `repeat one stays on the song but next still moves`() {
        start(PlayMode(repeat = RepeatSetting.REPEAT_ONE), 2, 1)
        runUntil { heard.size >= 4 }
        assertEquals(setOf(1), heard.toSet())
        player.seekToNextMediaItem()
        assertEquals(0, exo.currentMediaItemIndex)
    }

    @Test fun `renewed shuffle covers all songs each cycle without back to back repeats`() {
        start(PlayMode(shuffle = true, renewEachCycle = true), 6, 2)
        runUntil { heard.size >= 30 }
        val cycles = heard.take(30).chunked(6)
        cycles.forEach { assertEquals((0..5).toSet(), it.toSet()) }
        assertTrue(cycles.toSet().size > 1)
        heard.zipWithNext().forEach { (a, b) -> assertNotEquals(a, b) }
    }

    @Test fun `kept shuffle repeats the same order`() {
        start(PlayMode(shuffle = true, renewEachCycle = false), 6, 2)
        runUntil { heard.size >= 18 }
        assertEquals(1, heard.take(18).chunked(6).toSet().size)
    }

    @Test fun `previous on the last shuffled song returns to the one before it`() {
        start(PlayMode(shuffle = true, renewEachCycle = true), 6, 0)
        exo.pause()
        repeat(5) { player.seekToNextMediaItem() }
        val before = heard[4]
        player.seekToPreviousMediaItem()
        assertEquals(before, exo.currentMediaItemIndex)
    }

    @Test fun `next and previous wrap around`() {
        start(PlayMode(repeat = RepeatSetting.LIST_ONCE), 3, 2)
        exo.pause()
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        player.seekToNext()
        assertEquals(0, exo.currentMediaItemIndex)
        player.seekToPreviousMediaItem()
        assertEquals(2, exo.currentMediaItemIndex)
    }

    @Test fun `broken file is skipped`() {
        player.applyMode(PlayMode(repeat = RepeatSetting.LIST_ONCE))
        exo.setMediaItems(listOf(MediaItem.fromUri("file:///missing.mp3"), MediaItem.fromUri(wav("good"))))
        exo.prepare(); exo.play()
        runUntil { exo.currentMediaItemIndex == 1 && exo.playbackState == Player.STATE_READY }
    }
}
