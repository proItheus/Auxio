/*
 * Copyright (c) 2026 Auxio Project
 * EmbeddedLyricsTest.kt is part of Auxio.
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
import org.junit.Assert.assertNull
import org.junit.Test
import org.oxycblt.musikr.metadata.EmbeddedLyrics
import org.oxycblt.musikr.metadata.Metadata
import org.oxycblt.musikr.metadata.Properties

class EmbeddedLyricsTest {
    private fun metadata(
        id3v2: Map<String, List<String>> = emptyMap(),
        xiph: Map<String, List<String>> = emptyMap(),
        mp4: Map<String, List<String>> = emptyMap(),
    ) =
        Metadata(
            id3v2 = id3v2,
            xiph = xiph,
            mp4 = mp4,
            cover = null,
            properties = Properties("audio/mpeg", 1_000, 128, 44_100),
        )

    @Test
    fun picksId3v2Lyrics() {
        val lyrics = "[00:01.00]hello"
        val metadata =
            metadata(id3v2 = mapOf("LYRICS" to listOf(lyrics), "TIT2" to listOf("song")))

        assertEquals(lyrics, EmbeddedLyrics.pick(metadata))
    }

    @Test
    fun picksDescriptionedId3v2Lyrics() {
        val lyrics = "[00:01.00]hello"
        val metadata = metadata(id3v2 = mapOf("LYRICS:eng" to listOf(lyrics)))

        assertEquals(lyrics, EmbeddedLyrics.pick(metadata))
    }

    @Test
    fun fallsBackToXiphLyrics() {
        val lyrics = "[00:02.50]world"
        val metadata = metadata(xiph = mapOf("LYRICS" to listOf(lyrics)))

        assertEquals(lyrics, EmbeddedLyrics.pick(metadata))
    }

    @Test
    fun fallsBackToMp4Atom() {
        val lyrics = "[00:03.00]m4a"
        val metadata = metadata(mp4 = mapOf("\u00A9lyr" to listOf(lyrics)))

        assertEquals(lyrics, EmbeddedLyrics.pick(metadata))
    }

    @Test
    fun fallsBackToMp4Freeform() {
        val lyrics = "[00:04.00]freeform"
        val metadata = metadata(mp4 = mapOf("----:COM.APPLE.ITUNES:LYRICS" to listOf(lyrics)))

        assertEquals(lyrics, EmbeddedLyrics.pick(metadata))
    }

    @Test
    fun id3v2TakesPriority() {
        val id3v2Lyrics = "[00:01.00]first"
        val mp4Lyrics = "[00:02.00]second"
        val metadata =
            metadata(
                id3v2 = mapOf("LYRICS" to listOf(id3v2Lyrics)),
                mp4 = mapOf("\u00A9lyr" to listOf(mp4Lyrics)),
            )

        assertEquals(id3v2Lyrics, EmbeddedLyrics.pick(metadata))
    }

    @Test
    fun emptyMetadataReturnsNull() {
        assertNull(EmbeddedLyrics.pick(metadata()))
    }
}
