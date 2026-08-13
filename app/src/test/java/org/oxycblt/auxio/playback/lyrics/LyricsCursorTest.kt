/*
 * Copyright (c) 2026 Auxio Project
 * LyricsCursorTest.kt is part of Auxio.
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsCursorTest {
    private val lines = listOf(LyricLine(1_000, "a"), LyricLine(2_500, "b"), LyricLine(4_000, "c"))

    @Test
    fun steadyStateAdvancesOnlyAtBoundaries() {
        val cursor = LyricsCursor(lines)
        assertEquals(-1, cursor.activeIndex)
        assertFalse(cursor.update(500))
        assertEquals(-1, cursor.activeIndex)
        assertTrue(cursor.update(1_000))
        assertEquals(0, cursor.activeIndex)
        assertFalse(cursor.update(2_499))
        assertEquals(0, cursor.activeIndex)
        assertTrue(cursor.update(2_500))
        assertEquals(1, cursor.activeIndex)
        assertFalse(cursor.update(3_999))
        assertEquals(1, cursor.activeIndex)
        assertTrue(cursor.update(4_000))
        assertEquals(2, cursor.activeIndex)
        assertFalse(cursor.update(10_000))
        assertEquals(2, cursor.activeIndex)
    }

    @Test
    fun seeksReSearchInBothDirections() {
        val cursor = LyricsCursor(lines)
        assertTrue(cursor.update(3_000))
        assertEquals(1, cursor.activeIndex)
        assertTrue(cursor.update(1_500))
        assertEquals(0, cursor.activeIndex) // backward seek
        assertTrue(cursor.update(8_000))
        assertEquals(2, cursor.activeIndex) // forward jump skips lines
        assertTrue(cursor.update(0))
        assertEquals(-1, cursor.activeIndex) // back into intro
    }

    @Test
    fun emptyLinesNeverAdvance() {
        val cursor = LyricsCursor(listOf())
        assertFalse(cursor.update(5_000))
        assertEquals(-1, cursor.activeIndex)
    }

    @Test
    fun lineIntervalsEndAtNextStart() {
        val cursor = LyricsCursor(lines)
        assertEquals(2_500, cursor.intervalEnd(0))
        assertEquals(4_000, cursor.intervalEnd(1))
        assertEquals(Long.MAX_VALUE, cursor.intervalEnd(2)) // last line has no end
        assertEquals(Long.MAX_VALUE, cursor.intervalEnd(99)) // out of range
    }

    @Test
    fun indexOfFindsLinesByValue() {
        val cursor = LyricsCursor(lines)
        assertEquals(0, cursor.indexOf(LyricLine(1_000, "a")))
        assertEquals(2, cursor.indexOf(LyricLine(4_000, "c")))
        assertEquals(-1, cursor.indexOf(LyricLine(9_999, "zzz")))
    }
}
