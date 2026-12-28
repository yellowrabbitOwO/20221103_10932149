package com.rabbitsong.player

import java.util.Locale
import kotlin.math.abs

/** 一句歌詞；[texts] 的索引對應傳入的語言順序，該語言沒有這句時為 null。 */
data class LyricRow(val timeMs: Long?, val texts: List<String?>)

object Lyrics {
    data class Line(val timeMs: Long?, val text: String)

    private val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val wordStamp = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
    private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val infoTag = Regex("""^\[[a-zA-Z#]+:.*]$""")
    private val srtTime = Regex("""(\d+):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->""")

    /** 不同語言的時間差在此範圍內視為同一句。 */
    private const val SAME_LINE_MS = 400L

    fun parse(text: String): List<Line> {
        val source = text.removePrefix("\uFEFF").replace("\r\n", "\n")
        if (srtTime.containsMatchIn(source)) return parseSrt(source)
        val offset = offsetTag.find(source)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val out = mutableListOf<Line>()
        for (raw in source.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || infoTag.matches(line)) continue
            val times = mutableListOf<Long>()
            var rest = line
            while (true) {
                val m = stamp.matchAt(rest, 0) ?: break
                val (min, sec, frac) = m.destructured
                val time = min.toLong() * 60_000 + sec.toLong() * 1000 + fraction(frac)
                times += (time - offset).coerceAtLeast(0)
                rest = rest.substring(m.range.last + 1).trimStart()
            }
            val body = rest.replace(wordStamp, "").trim()
            if (times.isEmpty()) out += Line(null, body) else times.forEach { out += Line(it, body) }
        }
        // 只要有任何一句帶時間，就視為同步歌詞並捨棄沒有時間的雜訊行
        return if (out.any { it.timeMs != null }) out.filter { it.timeMs != null }.sortedBy { it.timeMs } else out
    }

    private fun fraction(digits: String) = if (digits.isEmpty()) 0L else digits.padEnd(3, '0').toLong()

    private fun parseSrt(source: String): List<Line> =
        source.split(Regex("""\n\s*\n""")).mapNotNull { block ->
            val lines = block.trim().lines()
            val i = lines.indexOfFirst { srtTime.containsMatchIn(it) }
            if (i < 0) return@mapNotNull null
            val (h, m, s, f) = srtTime.find(lines[i])!!.destructured
            val time = h.toLong() * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1000 + fraction(f)
            Line(time, lines.drop(i + 1).joinToString("\n") { it.trim() })
        }.sortedBy { it.timeMs }

    /**
     * 合併多語言歌詞。以第一個有時間的語言為基準，其他有時間的語言用時間對齊，
     * 純文字的語言則逐句對齊，所以翻譯不必再打一次時間。
     */
    fun merge(tracks: List<String>): List<LyricRow> {
        val parsed = tracks.map(::parse)
        val n = tracks.size
        val baseIndex = parsed.indexOfFirst { lines -> lines.any { it.timeMs != null } }

        class Row(val time: Long?) {
            val texts = arrayOfNulls<String>(n)
            fun add(track: Int, text: String) {
                texts[track] = texts[track]?.let { "$it\n$text" } ?: text
            }
        }

        if (baseIndex < 0) {
            val count = parsed.maxOfOrNull { it.size } ?: 0
            return List(count) { i -> LyricRow(null, parsed.map { it.getOrNull(i)?.text }) }
        }
        val rows = mutableListOf<Row>()
        for (line in parsed[baseIndex]) {
            // 同一時間重複出現的行（常見的雙語 LRC）併成同一句
            val row = rows.lastOrNull()?.takeIf { it.time == line.timeMs } ?: Row(line.timeMs).also { rows += it }
            row.add(baseIndex, line.text)
        }
        val base = rows.toList()
        // 空白行通常是間奏，翻譯不會有對應內容
        val textRows = base.filter { !it.texts[baseIndex].isNullOrBlank() }
        parsed.forEachIndexed { track, lines ->
            if (track == baseIndex) return@forEachIndexed
            if (lines.any { it.timeMs != null }) {
                for (line in lines) {
                    val near = base.minBy { abs(it.time!! - line.timeMs!!) }
                    if (abs(near.time!! - line.timeMs!!) <= SAME_LINE_MS) near.add(track, line.text)
                    else rows += Row(line.timeMs).also { it.add(track, line.text) }
                }
            } else {
                lines.forEachIndexed { i, line -> textRows.getOrNull(i)?.add(track, line.text) }
            }
        }
        return rows.sortedBy { it.time }.map { LyricRow(it.time, it.texts.toList()) }
    }

    /** 目前時間對應的句子索引，還沒到第一句時為 -1。 */
    fun indexAt(rows: List<LyricRow>, positionMs: Long): Int =
        rows.indexOfLast { it.timeMs != null && it.timeMs <= positionMs }

    fun toLrc(lines: List<Line>): String = lines.joinToString("\n") { l ->
        l.timeMs?.let {
            String.format(Locale.ROOT, "[%02d:%02d.%02d]%s", it / 60_000, it / 1000 % 60, it % 1000 / 10, l.text)
        } ?: l.text
    }
}
