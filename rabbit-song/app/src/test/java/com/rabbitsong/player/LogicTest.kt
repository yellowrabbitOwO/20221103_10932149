package com.rabbitsong.player

import com.rabbitsong.player.ui.decodeText
import com.rabbitsong.player.ui.fillGaps
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LogicTest {
    @Test fun `parses lrc with offsets, repeated stamps and tags`() {
        val lines = Lyrics.parse("[ti:x]\n[offset:+500]\n[00:01.50][01:00]<00:01.5>hello\n雜訊\n[00:03:25]b")
        assertEquals(listOf(1000L, 2750L, 59500L), lines.map { it.timeMs })
        assertEquals(listOf("hello", "b", "hello"), lines.map { it.text })
    }

    @Test fun `parses srt`() {
        val lines = Lyrics.parse("1\r\n00:00:01,200 --> 00:00:02,000\r\nhi\r\nyo\r\n\r\n2\r\n01:00:00,000 --> 01:00:01,000\r\nend")
        assertEquals(listOf(Lyrics.Line(1200, "hi\nyo"), Lyrics.Line(3_600_000, "end")), lines)
    }

    @Test fun `merges japanese romaji and chinese`() {
        val rows = Lyrics.merge(listOf("[00:01]うさぎ\n[00:02]\n[00:05]うた", "[00:01.20]usagi\n[00:05]uta", "兔子\n歌"))
        assertEquals(listOf("うさぎ", "usagi", "兔子"), rows[0].texts)
        assertEquals(listOf("", null, null), rows[1].texts)
        assertEquals(listOf("うた", "uta", "歌"), rows[2].texts)
        assertEquals(-1, Lyrics.indexAt(rows, 500))
        assertEquals(1, Lyrics.indexAt(rows, 4999))
    }

    @Test fun `timed translation still wins as base when first language is plain`() {
        val rows = Lyrics.merge(listOf("a\nb", "[00:01]甲\n[00:02]乙"))
        assertEquals(listOf(LyricRow(1000, listOf("a", "甲")), LyricRow(2000, listOf("b", "乙"))), rows)
    }

    @Test fun `partial sync keeps every line`() {
        val lrc = Lyrics.toLrc(fillGaps(listOf(Lyrics.Line(61_230, "a"), Lyrics.Line(null, "b"))))
        assertEquals("[01:01.23]a\n[01:01.24]b", lrc)
        assertEquals(2, Lyrics.parse(lrc).size)
    }

    @Test fun `decodes big5`() = assertEquals("兔之歌", decodeText("兔之歌".toByteArray(charset("Big5"))))

    @Test fun `notification buttons cycle order and repeat independently`() {
        val orders = generateSequence(PlayMode()) { it.nextOrder() }.take(4).toList()
        assertEquals(OrderSetting.entries.toSet(), orders.take(3).map { it.order }.toSet())
        assertEquals(orders[0].order, orders[3].order)
        assertEquals(1, orders.map { it.repeat }.toSet().size)
        val repeats = generateSequence(PlayMode()) { it.nextRepeat() }.take(5).toList()
        assertEquals(RepeatSetting.entries.toSet(), repeats.take(4).map { it.repeat }.toSet())
        assertEquals(repeats[0], repeats[4])
    }

    @Test fun `spectrum peak follows frequency`() {
        fun peak(hz: Int): Int {
            val a = Spectrum.analyze(FloatArray(1024) { sin(2 * PI * hz * it / 44100).toFloat() }, 44100)
            return a.indices.maxBy { a[it] }
        }
        assertTrue(peak(200) < peak(1000)); assertTrue(peak(1000) < peak(8000))
        assertTrue(Spectrum.analyze(FloatArray(1024), 44100).all { it < 0.01f })
    }

    @Test fun `saved queue drops missing songs and remaps shuffle order`() {
        val saved = SavedQueue(listOf("a", "b", "c", "d"), listOf(3, 1, 0, 2))
        assertEquals(saved, saved.keepOnly(setOf("a", "b", "c", "d")))
        assertEquals(SavedQueue(listOf("a", "c", "d"), listOf(2, 0, 1)), saved.keepOnly(setOf("a", "c", "d")))
        assertEquals(SavedQueue(listOf("a", "b"), listOf(0, 1)), SavedQueue(listOf("a", "b")).keepOnly(setOf("a", "b")))
        assertEquals(SavedQueue(), saved.keepOnly(emptySet()))
    }

    @Test fun `audio detection`() {
        assertTrue(Library.isAudio("a.FLAC", "application/octet-stream"))
        assertFalse(Library.isAudio("list.m3u", "audio/x-mpegurl"))
        assertFalse(Library.isAudio("cover.jpg", "image/jpeg"))
    }
}
