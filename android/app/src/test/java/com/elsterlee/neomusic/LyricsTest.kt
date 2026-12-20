package com.elsterlee.neomusic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTest {
    @Test fun repeatedTagsAndFractionalSecondsAreSorted() {
        val lines = parseLyrics(
            "\uFEFF[ar:歌手]\r\n [01:00] [0:1.2] 回声 \r[00:02:34] <00:02.34>往事\n[00:03.056]明天"
        )
        assertEquals(
            listOf(
                LyricLine(1_200, "回声"), LyricLine(2_340, "往事"),
                LyricLine(3_056, "明天"), LyricLine(60_000, "回声")
            ),
            lines
        )
    }

    @Test fun offsetAppliesToWholeSectionAndTranslationCanHaveItsOwn() {
        val lines = parseLyrics(
            """
            [00:00.1]开场
            [00:03]第一句
            [00:03]第一句
            [OFFSET: +500]
            [neomusic:translation]
            [offset:-500]
            [00:02]First line
            """.trimIndent()
        )
        assertEquals(listOf(LyricLine(0, "开场"), LyricLine(2_500, "第一句\nFirst line")), lines)
    }

    @Test fun translationsUseNearestUnambiguousLineWithoutCreatingExtraStops() {
        val lines = parseLyrics(
            """
            [00:01.000]第一句
            [00:02.000]第二句
            [00:02.080]第三句
            [00:03.000]第四句
            [neomusic:translation]
            [00:01.050]First
            [00:02.040]Ambiguous
            [00:03.000]Fourth
            [00:03.010]Near duplicate
            [00:08.000]Unmatched
            """.trimIndent()
        )
        assertEquals(listOf("第一句\nFirst", "第二句", "第三句", "第四句\nFourth"), lines.map { it.text })
    }

    @Test fun seeksMatchExactBoundaryBetweenLinesAndOutro() {
        val lines = parseLyrics("[00:01]开场\n[00:03]第二句\n[00:04]第三句")
        assertEquals(-1, lines.activeLine(999))
        assertEquals(0, lines.activeLine(1_000))
        assertEquals(1, lines.activeLine(3_999))
        assertEquals(2, lines.activeLine(Long.MAX_VALUE))
        assertEquals(1, lines.activeLine(3_000))
    }

    @Test fun plainLyricsSkipMetadataButKeepSectionTitles() {
        val lines = parseLyrics("[ti:标题]\r\n[by:作者]\n[Chorus]\n\n 海浪 ")
        assertEquals(listOf(LyricLine(null, "[Chorus]"), LyricLine(null, "海浪")), lines)
        assertEquals(-1, lines.activeLine(10_000))
        assertTrue(parseLyrics("[ar:歌手][al:专辑]\n[00:00]\n").isEmpty())
        assertEquals(-1, emptyList<LyricLine>().activeLine(0))
    }

    @Test fun brokenTagsAndCreditsDoNotDisruptTimedLyrics() {
        val lines = parseLyrics(
            """
            {"t":0,"c":[{"tx":"作曲"}]}
            [00:60]invalid seconds
            [99999999999999999999:00]overflow
            [offset:999999999999999999999]
            [00:04.123]最后一句
            [00:05.5
            """.trimIndent()
        )
        assertEquals(listOf(LyricLine(4_123, "最后一句")), lines)
    }
}
