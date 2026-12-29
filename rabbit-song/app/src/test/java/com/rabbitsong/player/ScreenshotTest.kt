package com.rabbitsong.player

import android.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.rabbitsong.player.ui.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi", sdk = [36])
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()
    private val player = PlayerUi()

    @Before fun seed() {
        val names = listOf("月の兎.flac", "Moonlight Hop.mp3", "晚安曲.m4a", "紅蘿蔔進行曲.mp3", "Yellow Ears.ogg")
        val songs = names.mapIndexed { i, n -> Song("song$i", n, "收藏", listOf("Usagi", "", "小白")[i % 3], 180_000L + i * 21_000, tagsRead = true, hasArt = i == 0) }
        Store.update {
            AppData(
                folderUri = "x", library = songs,
                groups = listOf(Group("g1", "睡前", listOf("song0", "song2")), Group("g2", "開車", listOf("song1"))),
                prefs = mapOf("song0" to SongPrefs(gainDb = 3f, lyrics = listOf(
                    LyricTrack("日文", "[00:10]月の光に\n[00:15]兎が跳ねる\n[00:20]静かな夜に\n[00:26]歌が聞こえる"),
                    LyricTrack("羅馬拼音", "tsuki no hikari ni\nusagi ga haneru\nshizuka na yoru ni\nuta ga kikoeru"),
                    LyricTrack("中文翻譯", "在月光之下\n兔子跳躍著\n在寂靜的夜裡\n聽見了歌聲"),
                ))),
            )
        }
        runBlocking { Covers.setColor(ApplicationProvider.getApplicationContext(), "song1", Color.rgb(62, 123, 250)) }
        player.apply {
            songId = "song0"; playing = false; durationMs = 180_000; fixedPosition = 16_000
            queue = songs.mapIndexed { i, s -> PlayerUi.QueueEntry(i, s.id) }
        }
    }

    private fun shot(name: String) = captureScreenRoboImage("build/shots/$name.png")

    @Test fun library() {
        rule.setContent { RabbitTheme { RabbitAppScreen(player) } }
        shot("library")
        rule.onAllNodesWithContentDescription("加入群組")[1].performClick()
        rule.waitForIdle(); shot("add_to_group")
        rule.onNodeWithText("睡前").performClick()
        assertEquals(listOf("song0", "song2", "song1"), Store.data.value.groups[0].songIds)
        rule.onNodeWithText("完成").performClick()
        rule.onNodeWithText("群組").performClick()
        rule.onNodeWithText("睡前").performClick()
        rule.waitForIdle(); shot("group")
        rule.onNodeWithText("播放群組").assertIsEnabled()
        rule.onAllNodesWithContentDescription("移出群組")[0].performClick()
        rule.waitForIdle()
        assertEquals(listOf("song2", "song1"), Store.data.value.groups[0].songIds)
        rule.onNodeWithContentDescription("刪除群組").performClick()
        rule.onNodeWithText("刪除").performClick()
        rule.waitForIdle()
        assertEquals(listOf("g2"), Store.data.value.groups.map { it.id })
        assertEquals(5, Store.data.value.library.size)
    }

    private fun nowPlaying(page: Int) = rule.setContent {
        val data by Store.data.collectAsState()
        RabbitTheme { NowPlaying(player, data, page) {} }
    }

    @Test fun cover() { nowPlaying(0); shot("cover") }
    @Test fun lyrics() { nowPlaying(1); rule.mainClock.advanceTimeBy(1000); shot("lyrics") }

    @Test fun sheets() {
        nowPlaying(0)
        for ((label, name) in listOf("1x" to "speed", "+3 dB" to "volume", "圖片" to "image")) {
            rule.onNodeWithText(label).performClick()
            rule.waitForIdle(); shot(name)
            androidx.test.espresso.Espresso.pressBack()
            rule.waitForIdle()
        }
    }

    @Test fun speakerDialog() {
        SpeakerGuard.reset()
        SpeakerGuard.mayStart(speaker = true)
        rule.mainClock.autoAdvance = false // 音量會持續更新，畫面不會閒置
        rule.setContent { RabbitTheme { RabbitAppScreen(player) } }
        rule.mainClock.advanceTimeBy(1000)
        shot("speaker")
        rule.onNodeWithText("目前音量", substring = true).assertExists()
        rule.onNodeWithText("不要播放").performClick()
        rule.mainClock.advanceTimeBy(1000)
        assertEquals(false, SpeakerGuard.waiting.value)
    }

    @Test fun queueFromMiniPlayer() {
        player.index = 2; player.songId = "song2"
        rule.setContent { RabbitTheme { RabbitAppScreen(player) } }
        rule.onNodeWithContentDescription("播放列表").performClick()
        rule.waitForIdle(); shot("queue")
        rule.onNodeWithText("第 3 首，共 5 首・按順序播放・循環列表").assertExists()
        rule.onNodeWithContentDescription("正在播放").assertExists()
    }

    @Test fun queueFromNowPlaying() {
        nowPlaying(0)
        rule.onNodeWithText("播放列表").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("目前播放列表").assertExists()
    }

    @Test fun modeMenus() {
        nowPlaying(0)
        rule.onNodeWithContentDescription("播放順序：按順序播放").performClick()
        rule.waitForIdle(); shot("menu_order")
        rule.onNodeWithText("隨機播放（每輪回到排序頂端）").performClick()
        assertEquals(OrderSetting.SHUFFLE_KEEP, Store.data.value.mode.order)
        rule.onNodeWithContentDescription("重複模式：循環列表").performClick()
        rule.waitForIdle(); shot("menu_repeat")
        RepeatSetting.entries.forEach { rule.onNodeWithText(it.label).assertExists() }
        rule.onNodeWithText("單首播放後停止").performClick()
        assertEquals(RepeatSetting.STOP_AFTER_ONE, Store.data.value.mode.repeat)
    }

    @Test fun appDefaultCover() {
        nowPlaying(0)
        rule.onNodeWithText("圖片").performClick()
        rule.onNodeWithText("改用 App 預設圖片").performClick()
        rule.waitUntil(5000) { Store.data.value.prefsOf("song0").cover == Covers.APP_DEFAULT }
        rule.waitUntil(5000) { rule.onAllNodesWithText("歌曲圖片").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("圖片").performClick()
        rule.onNodeWithText("改用歌曲內建圖片").performClick()
        rule.waitUntil(5000) { Store.data.value.prefsOf("song0").cover == null }
    }

    @Test fun artworkForNotification() {
        val app = ApplicationProvider.getApplicationContext<RabbitApp>()
        val plain = Song("x", "x.mp3", hasArt = false)
        val uri = Covers.artworkUri(app, plain, null)!!
        // 通知欄走 Media3 的載圖流程，確認它真的讀得到預設圖片
        val bitmap = androidx.media3.datasource.DataSourceBitmapLoader(app).loadBitmap(uri).get()
        assertEquals(bitmap.width, bitmap.height)
        assertEquals(uri, Covers.artworkUri(app, plain.copy(hasArt = true), Covers.APP_DEFAULT))
        assertEquals(null, Covers.artworkUri(app, plain.copy(hasArt = true), null))
    }

    @Test fun editLyrics() {
        nowPlaying(0)
        rule.onAllNodesWithText("歌詞")[1].performClick()
        rule.waitForIdle(); shot("lyrics_editor")
        rule.onNodeWithText("對時間").performClick()
        rule.waitForIdle(); shot("lyrics_sync")
        rule.onNodeWithText("標記這一句").performClick()
        rule.onNodeWithText("完成").performClick()
        rule.onNodeWithText("儲存").performClick()
        rule.waitForIdle()
        val saved = Lyrics.parse(Store.data.value.prefsOf("song0").lyrics[0].text)
        assertEquals(listOf(Lyrics.Line(15_000, "兎が跳ねる"), Lyrics.Line(16_000, "月の光に")), saved.take(2))
    }

    @Test fun logo() {
        rule.setContent {
            Row {
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(180.dp).background(Yellow))
                Image(painterResource(R.drawable.logo_dark), null, Modifier.size(180.dp).background(Ink))
            }
        }
        rule.onRoot().captureRoboImage("build/shots/logo.png")
    }
}
