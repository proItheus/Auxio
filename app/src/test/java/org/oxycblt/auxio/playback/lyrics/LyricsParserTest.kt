/*
 * Copyright (c) 2026 Auxio Project
 * LyricsParserTest.kt is part of Auxio.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
 
package org.oxycblt.auxio.playback.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsParserTest {
    @Test
    fun parsesHeadersMultipleTimestampsAndOffset() {
        val lines =
            LyricsParser.parse(
                """
                [ar:Artist]
                                    [offset:-100]
                                    [00:01.25][00:03]hello
                                    [00:02,5]world
                                    [00:70.00]invalid
                """
                    .trimIndent()
            )

        assertEquals(
            listOf(LyricLine(1_150, "hello"), LyricLine(2_400, "world"), LyricLine(2_900, "hello")),
            lines,
        )
    }

    @Test
    fun activeIndexUsesLatestStartedLine() {
        val lines = listOf(LyricLine(1_000, "one"), LyricLine(2_500, "two"))

        assertEquals(-1, LyricsParser.activeIndex(lines, 999))
        assertEquals(0, LyricsParser.activeIndex(lines, 1_000))
        assertEquals(0, LyricsParser.activeIndex(lines, 2_499))
        assertEquals(1, LyricsParser.activeIndex(lines, 2_500))
    }
}
