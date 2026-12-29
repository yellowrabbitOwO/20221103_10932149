package com.rabbitsong.player

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.test.utils.robolectric.RobolectricUtil.runMainLooperUntil
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import com.google.common.collect.ImmutableList
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ServiceTest {
    private var service = Robolectric.buildService(PlaybackService::class.java, Intent())

    private fun startService(): PlaybackService = service.create().get()

    @After fun tearDown() {
        service.destroy()
    }

    private fun sessionOf(service: PlaybackService) = PlaybackService::class.java.getDeclaredField("session")
        .apply { isAccessible = true }.get(service) as MediaSession

    @Test fun `activity starts and connects to the service`() {
        val app = ApplicationProvider.getApplicationContext<RabbitApp>()
        val service = startService()
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, PlaybackService::class.java),
            service.onBind(Intent(MediaSessionService.SERVICE_INTERFACE)),
        )
        ActivityScenario.launch(MainActivity::class.java).use {
            it.onActivity { a -> assertFalse(a.isFinishing) }
            runMainLooperUntil { sessionOf(service).connectedControllers.isNotEmpty() }
        }
    }

    @Test fun `controller plays from ids, order and repeat are separate buttons`() {
        val app = ApplicationProvider.getApplicationContext<RabbitApp>()
        val ids = listOf("a", "b").map { "file://" + File(app.cacheDir, "$it.mp3").path }
        Store.update { AppData(library = ids.map { id -> Song(id, id.substringAfterLast('/')) }, mode = PlayMode()) }
        val session = sessionOf(startService())
        val future = MediaController.Builder(app, session.token).buildAsync()
        runMainLooperUntil { future.isDone }
        val controller = future.get()

        controller.setMediaItems(ids.map { androidx.media3.common.MediaItem.Builder().setMediaId(it).build() }, 1, 0)
        runMainLooperUntil { session.player.mediaItemCount == 2 }
        assertEquals(1, session.player.currentMediaItemIndex)
        assertEquals("b", session.player.mediaMetadata.title.toString())
        assertEquals(listOf("按順序播放", "循環列表"), session.mediaButtonPreferences.map { it.displayName.toString() })

        controller.sendCustomCommand(SessionCommand("com.rabbitsong.ORDER", Bundle.EMPTY), Bundle.EMPTY)
        controller.sendCustomCommand(SessionCommand("com.rabbitsong.REPEAT", Bundle.EMPTY), Bundle.EMPTY)
        runMainLooperUntil {
            session.mediaButtonPreferences.map { it.displayName.toString() } == listOf("隨機播放（每輪重新排序）", "單首播放後停止")
        }
        controller.release()
    }

    @Test fun `queue shown in the app matches the real play order`() {
        val app = ApplicationProvider.getApplicationContext<RabbitApp>()
        val ids = List(8) { "file://" + File(app.cacheDir, "q$it.mp3").path }
        Store.update { AppData(library = ids.map { id -> Song(id, id.substringAfterLast('/')) }) }
        val session = sessionOf(startService())
        val future = MediaController.Builder(app, session.token).buildAsync()
        runMainLooperUntil { future.isDone }
        val ui = PlayerUi().apply { attach(future.get()) }
        fun real() = RabbitPlayer.playOrder(session.player.currentTimeline, session.player.shuffleModeEnabled)

        ui.play(ids, ids[3])
        runMainLooperUntil { session.player.mediaItemCount == 8 && ui.queue.size == 8 }
        assertEquals(ids, ui.queue.map { it.songId })

        Store.update { it.copy(mode = it.mode.withOrder(OrderSetting.SHUFFLE_KEEP)) }
        runMainLooperUntil { session.player.shuffleModeEnabled && ui.queue.map { it.index } == real() }
        assertEquals(ids.toSet(), ui.queue.map { it.songId }.toSet())
        assertEquals(ui.index, ui.queue.first().index)

        // 播放群組：隨機模式下整組都在列表裡，順序模式下從第一首開始
        ui.playAll(ids.take(4), shuffle = true)
        runMainLooperUntil { session.player.mediaItemCount == 4 && ui.queue.map { it.index } == real() }
        assertEquals(ids.take(4).toSet(), ui.queue.map { it.songId }.toSet())
        assertEquals(ui.index, ui.queue.first().index)
        Store.update { it.copy(mode = PlayMode()) }
        ui.playAll(ids, shuffle = false)
        runMainLooperUntil { session.player.mediaItemCount == 8 && ui.queue.map { it.songId } == ids }
        assertEquals(0, session.player.currentMediaItemIndex)

        val removed = ui.queue.last()
        ui.removeFromQueue(removed.index)
        runMainLooperUntil { session.player.mediaItemCount == 7 && ui.queue.map { it.index } == real() }
        assertFalse(removed.songId in ui.queue.map { it.songId })
        ui.release()
    }

    private fun device(type: Int) = AudioDeviceInfoBuilder.newBuilder().setType(type).build()

    private fun route(app: RabbitApp, type: Int) {
        val shadow = shadowOf(app.getSystemService(AudioManager::class.java))
        shadow.setAudioDevicesForAttributes(SpeakerGuard.music, ImmutableList.of(device(type)))
        shadow.setOutputDevices(listOf(device(type)))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun `speaker needs confirmation, bluetooth does not, and losing bluetooth pauses`() {
        val app = ApplicationProvider.getApplicationContext<RabbitApp>()
        SpeakerGuard.reset()
        route(app, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val ids = listOf(File.createTempFile("tone", ".wav").apply { writeBytes(silentWav(60)) }.let { "file://" + it.path })
        Store.update { AppData(library = ids.map { Song(it, "tone.wav") }) }
        val service = startService()
        val session = sessionOf(service)
        val future = MediaController.Builder(app, session.token).buildAsync()
        runMainLooperUntil { future.isDone }
        val ui = PlayerUi().apply { attach(future.get()) }

        // 外放：擋下，而且畫面不能顯示成播放中
        ui.play(ids, ids[0])
        runMainLooperUntil { SpeakerGuard.waiting.value && session.player.mediaItemCount == 1 }
        runMainLooperUntil { !ui.playing }
        assertFalse(session.player.playWhenReady)

        // App 不在畫面上時改發通知，顯示音量與兩個選項
        val manager = app.getSystemService(NotificationManager::class.java)
        runMainLooperUntil { shadowOf(manager).getNotification(77) != null }
        val notification = shadowOf(manager).getNotification(77)
        assertTrue(notification.extras.getCharSequence("android.text").toString().contains("目前音量"))
        assertEquals(listOf("外放播放", "不要播放"), notification.actions.map { it.title.toString() })

        // 取消後仍不播放，再按一次會再問；同意才播放
        service.onStartCommand(Intent(PlaybackService.SPEAKER_NO), 0, 1)
        runMainLooperUntil { shadowOf(manager).getNotification(77) == null }
        assertFalse(session.player.playWhenReady)
        ui.toggle()
        runMainLooperUntil { SpeakerGuard.waiting.value }
        service.onStartCommand(Intent(PlaybackService.SPEAKER_YES), 0, 2)
        runMainLooperUntil { session.player.playWhenReady && ui.playing }

        // 同意後裝置有其他變動也能繼續播，但暫停再播放每次都要重問
        shadowOf(app.getSystemService(AudioManager::class.java)).addOutputDevice(device(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE), true)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertTrue(session.player.playWhenReady)
        repeat(2) {
            session.player.pause(); session.player.play()
            assertFalse(session.player.playWhenReady)
            assertTrue(SpeakerGuard.waiting.value)
            SpeakerGuard.approve()
            runMainLooperUntil { session.player.playWhenReady }
        }

        // 藍牙：不問；中斷後立刻暫停並重新確認
        session.player.pause()
        route(app, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        session.player.play()
        assertTrue(session.player.playWhenReady)
        assertFalse(SpeakerGuard.waiting.value)
        // 先耗完之前排定的檢查，確保接下來的暫停來自斷線通知
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertTrue(session.player.playWhenReady)
        val audio = app.getSystemService(AudioManager::class.java)
        val bluetooth = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).single()
        shadowOf(audio).setAudioDevicesForAttributes(
            SpeakerGuard.music, ImmutableList.of(device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)),
        )
        shadowOf(audio).removeOutputDevice(bluetooth, true)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(session.player.playWhenReady)
        assertTrue(SpeakerGuard.waiting.value)
        ui.release()
    }

    private fun silentWav(seconds: Int): ByteArray {
        val pcm = 8000 * 2 * seconds
        return ByteBuffer.allocate(44 + pcm).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + pcm).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(8000).putInt(16000).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm).array()
    }

    @Test fun `queue, song, position and shuffle order survive a restart without playing`() {
        val app = ApplicationProvider.getApplicationContext<RabbitApp>()
        SpeakerGuard.reset()
        val ids = List(6) { "file://" + File(app.cacheDir, "r$it.wav").apply { writeBytes(silentWav(60)) }.path }
        Store.update { AppData(library = ids.map { Song(it, "x.mp3", durationMs = 90_000) }, mode = PlayMode(shuffle = true, renewEachCycle = false)) }
        val first = sessionOf(startService()).player
        val future = MediaController.Builder(app, sessionOf(service.get()).token).buildAsync()
        runMainLooperUntil { future.isDone }
        val ui = PlayerUi().apply { attach(future.get()) }
        ui.play(ids, ids[2])
        runMainLooperUntil { first.mediaItemCount == 6 && ui.queue.size == 6 }
        ui.next()
        runMainLooperUntil { first.currentMediaItemIndex != 2 && first.playbackState == Player.STATE_READY }
        ui.seekTo(42_000)
        runMainLooperUntil { first.currentPosition == 42_000L }
        val index = first.currentMediaItemIndex
        val order = RabbitPlayer.playOrder(first.currentTimeline, true)
        ui.release()
        service.destroy()

        // 檔案真的寫出去了，不是只留在記憶體
        val files = listOf("queue.json", "position.json").map { File(app.filesDir, it) }
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && !(files.all { it.exists() } && "42000" in files[1].readText())) Thread.sleep(50)
        assertEquals(SavedQueue(ids, order), kotlinx.serialization.json.Json.decodeFromString(SavedQueue.serializer(), files[0].readText()))
        assertEquals(SavedPosition(ids[index], index, 42_000), kotlinx.serialization.json.Json.decodeFromString(SavedPosition.serializer(), files[1].readText()))

        val again = Robolectric.buildService(PlaybackService::class.java, Intent()).create()
        try {
            val player = sessionOf(again.get()).player
            assertEquals(index, player.currentMediaItemIndex)
            assertEquals(42_000L, player.currentPosition)
            assertEquals(order, RabbitPlayer.playOrder(player.currentTimeline, true))
            assertFalse(player.playWhenReady)
            assertFalse(SpeakerGuard.waiting.value)
            val shown = PlayerUi().apply { attach(player) }
            assertEquals(ids[index], shown.songId)
            assertEquals(90_000L, shown.durationMs)
            // 按下播放並同意外放後，從原本的位置接著播
            SpeakerGuard.appVisible = true // App 開著時，詢問不會因模擬時鐘快轉 60 秒而逾時
            shown.toggle()
            runMainLooperUntil { SpeakerGuard.waiting.value && player.playbackState == Player.STATE_READY }
            assertEquals(42_000L, player.currentPosition)
            SpeakerGuard.approve()
            runMainLooperUntil { player.isPlaying }
            assertEquals(index, player.currentMediaItemIndex)
        } finally {
            SpeakerGuard.appVisible = false
            service = again
        }
    }
}
