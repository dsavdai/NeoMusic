package com.elsterlee.neomusic

import java.util.TreeSet

internal data class LyricLine(val timeMs: Long?, val text: String)

private val timestamp = Regex("""(\d{1,8})\s*:\s*([0-5]?\d)(?:[.,:](\d{1,3})\d*)?""")
private val metadata = Regex("""(?i)(ar|al|ti|by|au|length|re|ve|tool|id|kana|offset)\s*:.*""")
private val wordTime = Regex("""<\d+:\d{1,2}(?:\.\d+)?>""")

internal fun parseLyrics(raw: String): List<LyricLine> {
    val plain = mutableListOf<LyricLine>()
    val timed = sortedMapOf<Long, MutableSet<String>>()

    // A stored NeoMusic translation can have its own offset and repeat the original timestamps.
    val sections = raw.removePrefix("\uFEFF").split("[neomusic:translation]", limit = 2)
    for ((index, section) in sections.withIndex()) {
        if (index == 1 && timed.isEmpty()) break
        val rows = mutableListOf<Pair<Long, String>>()
        var offset = 0
        for (rawLine in section.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("{\"t\":")) continue
            val times = mutableListOf<Long>()
            var start = 0
            while (line.getOrNull(start) == '[') {
                val end = line.indexOf(']', start + 1)
                if (end < 0) break
                val tag = line.substring(start + 1, end).trim()
                val match = timestamp.matchEntire(tag)
                if (match != null) {
                    val (min, sec, fraction) = match.destructured
                    times += min.toLong() * 60_000 + sec.toLong() * 1_000 + fraction.padEnd(3, '0').toInt()
                } else if (metadata.matches(tag)) {
                    if (tag.startsWith("offset", ignoreCase = true)) {
                        offset = tag.substringAfter(':').trim().toIntOrNull() ?: offset
                    }
                } else break
                start = end + 1
                while (line.getOrNull(start)?.isWhitespace() == true) start++
            }
            val text = line.substring(start).replace(wordTime, "").trim()
            if (text.isEmpty()) continue
            if (times.isEmpty()) plain += LyricLine(null, text)
            else times.forEach { rows += it to text }
        }
        // LRC offsets apply to all lines, even when the tag occurs at the end.
        val adjusted = rows.groupBy({ (it.first - offset).coerceAtLeast(0) }, { it.second })
        if (index == 0) {
            adjusted.forEach { (time, texts) -> timed[time] = texts.toMutableSet() }
        } else {
            // As in LyricsDocument.swift, prefer exact matches and never shift an original line.
            val unmatched = TreeSet(timed.keys).apply { removeAll(adjusted.keys) }
            for ((time, texts) in adjusted) {
                val target = timed[time] ?: unmatched.nearest(time)?.let(timed::get)
                target?.addAll(texts)
            }
        }
    }
    if (timed.isEmpty()) return plain
    return timed.map { (time, texts) ->
        LyricLine(time, if (texts.size == 1) texts.first() else texts.joinToString("\n"))
    }
}

/** A translation can drift by up to 50 ms, but tying two lines is ambiguous. */
private fun TreeSet<Long>.nearest(time: Long): Long? {
    val before = floor(time)?.takeIf { time - it <= 50 }
    val after = ceiling(time)?.takeIf { it - time <= 50 }
    return when {
        before == null -> after
        after == null -> before
        time - before == after - time -> null
        time - before < after - time -> before
        else -> after
    }
}

/** The last line reached by playback, or -1 for untimed text and the intro. */
internal fun List<LyricLine>.activeLine(positionMs: Long): Int {
    if (firstOrNull()?.timeMs == null) return -1
    val index = binarySearchBy(positionMs) { it.timeMs }
    return if (index >= 0) index else -index - 2
}
