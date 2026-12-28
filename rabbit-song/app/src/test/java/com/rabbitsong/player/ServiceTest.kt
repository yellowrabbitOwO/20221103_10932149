package com.rabbitsong.player

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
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

    @Test fun `controller plays from ids, buttons change mode and close stops`() {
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
        assertEquals(listOf("順序・循環列表", "關閉"), session.mediaButtonPreferences.map { it.displayName.toString() })

        controller.sendCustomCommand(SessionCommand("com.rabbitsong.MODE", Bundle.EMPTY), Bundle.EMPTY)
        runMainLooperUntil { Store.data.value.mode.shuffle }
        runMainLooperUntil { session.mediaButtonPreferences[0].displayName == "隨機・單次播放列表" }

        controller.play()
        controller.sendCustomCommand(SessionCommand("com.rabbitsong.CLOSE", Bundle.EMPTY), Bundle.EMPTY)
        runMainLooperUntil { !session.player.playWhenReady && session.player.playbackState == Player.STATE_IDLE }
        controller.release()
    }
}
