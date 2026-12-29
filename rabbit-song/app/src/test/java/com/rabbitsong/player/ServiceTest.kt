package com.rabbitsong.player

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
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
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ServiceTest {
    private val service = Robolectric.buildService(PlaybackService::class.java, Intent())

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
}
