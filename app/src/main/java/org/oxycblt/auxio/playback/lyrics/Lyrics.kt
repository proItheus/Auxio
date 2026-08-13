/*
 * Copyright (c) 2026 Auxio Project
 * Lyrics.kt is part of Auxio.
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

/** A line of lyrics and the position at which it starts. */
data class LyricLine(val startMs: Long, val text: String)

/** Parser and timing helpers for the LRC lyric format. */
object LyricsParser {
    private val timestampPattern = Regex("""\[(\d+):(\d{1,2})(?:[.,:](\d{1,3}))?\]""")
    private val offsetPattern = Regex("""^\[offset\s*:\s*([+-]?\d+)\]$""", RegexOption.IGNORE_CASE)

    /**
     * Parse an LRC document into chronologically ordered lyric lines.
     *
     * Header tags such as `[ar:...]` and `[offset:...]` are ignored. Multiple timestamps on one
     * line are expanded into separate lines, as required by the LRC format.
     */
    fun parse(document: String): List<LyricLine> {
        val lines = document.removePrefix("\uFEFF").lineSequence().toList()
        val offsetMs =
            lines
                .asSequence()
                .map(String::trim)
                .mapNotNull { line ->
                    offsetPattern.matchEntire(line)?.groupValues?.get(1)?.toLongOrNull()
                }
                .firstOrNull() ?: 0L

        return lines
            .flatMap { rawLine ->
                val line = rawLine.trim()
                val timestamps = timestampPattern.findAll(line).toList()
                if (timestamps.isEmpty()) {
                    return@flatMap emptyList()
                }

                val text = line.substring(timestamps.last().range.last + 1).trim()
                if (text.isEmpty()) {
                    return@flatMap emptyList()
                }

                timestamps.mapNotNull { match ->
                    val minutes = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                    val seconds = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                    if (seconds >= 60L) {
                        return@mapNotNull null
                    }

                    val fraction = match.groupValues[3]
                    val fractionMs =
                        when (fraction.length) {
                            0 -> 0L
                            1 -> fraction.toLongOrNull()?.times(100L)
                            2 -> fraction.toLongOrNull()?.times(10L)
                            else -> fraction.take(3).toLongOrNull()
                        } ?: return@mapNotNull null

                    val timestampMs =
                        runCatching {
                                val timestamp =
                                    Math.addExact(
                                        Math.addExact(
                                            Math.multiplyExact(minutes, 60_000L),
                                            seconds * 1_000L,
                                        ),
                                        fractionMs,
                                    )
                                Math.addExact(timestamp, offsetMs)
                            }
                            .getOrNull()
                            ?.coerceAtLeast(0L) ?: return@mapNotNull null
                    LyricLine(timestampMs, text)
                }
            }
            .distinct()
            .sortedBy(LyricLine::startMs)
    }

    /**
     * Return the last line that started at or before [positionMs], or `-1` before the first line.
     */
    fun activeIndex(lines: List<LyricLine>, positionMs: Long): Int {
        var low = 0
        var high = lines.lastIndex
        var active = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (lines[middle].startMs <= positionMs) {
                active = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return active
    }
}

/**
 * Tracks the active line of a sorted [LyricLine] list, advancing only when the position leaves the
 * current line's interval.
 */
class LyricsCursor(private val lines: List<LyricLine>) {
    private var index = -1

    /** The current active line index; -1 before the first line. */
    val activeIndex: Int
        get() = index

    /** The index of [line] in the lyric list, or -1. */
    fun indexOf(line: LyricLine): Int = lines.indexOf(line)

    /** The end of the line at [index]: the next line's start, or [Long.MAX_VALUE] for the last. */
    fun intervalEnd(index: Int): Long = lines.getOrNull(index + 1)?.startMs ?: Long.MAX_VALUE

    /** Advance the cursor to [positionMs]. Returns true iff [activeIndex] changed. */
    fun update(positionMs: Long): Boolean {
        val nextStart = lines.getOrNull(index + 1)?.startMs ?: Long.MAX_VALUE
        val currentStart = lines.getOrNull(index)?.startMs ?: 0L
        // O(1) fast path: position still inside the current line's interval.
        if (positionMs < nextStart && positionMs >= currentStart) return false
        val newIndex = LyricsParser.activeIndex(lines, positionMs)
        if (newIndex == index) return false
        index = newIndex
        return true
    }
}
