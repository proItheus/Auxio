/*
 * Copyright (c) 2026 Auxio Project
 * EmbeddedLyrics.kt is part of Auxio.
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
 
package org.oxycblt.musikr.metadata

import android.content.ContentResolver
import java.io.FileInputStream
import org.oxycblt.musikr.Song
import org.oxycblt.musikr.fs.AddedMs
import org.oxycblt.musikr.fs.File

/** Reads lyrics embedded in a song's audio tags. */
object EmbeddedLyrics {
    /**
     * Read the embedded lyrics of [song] via its audio tags.
     *
     * Supports the common synced-lyrics carriers: ID3v2 USLT frames, Xiph "LYRICS" comments, and
     * MP4 "©lyr"/freeform atoms. Returns null if the song has no lyrics or cannot be read. This
     * method is blocking and should only be called from a background context.
     */
    fun read(contentResolver: ContentResolver, song: Song): String? =
        runCatching {
                contentResolver.openFileDescriptor(song.uri, "r")?.use { fd ->
                    FileInputStream(fd.fileDescriptor).use { fis ->
                        val result = TagLibJNI.open(deviceFile(song), fis)
                        (result as? MetadataResult.Success)?.metadata?.let(::pick)
                    }
                }
            }
            .getOrNull()

    /** Return the first usable lyrics value in [metadata], or null if there is none. */
    fun pick(metadata: Metadata): String? =
        metadata.id3v2.entries
            .firstOrNull { it.key == "LYRICS" || it.key.startsWith("LYRICS:") }
            ?.value
            ?.firstOrNull()
            ?: metadata.xiph["LYRICS"]?.firstOrNull()
            ?: metadata.mp4["\u00A9lyr"]?.firstOrNull()
            ?: metadata.mp4["----:COM.APPLE.ITUNES:LYRICS"]?.firstOrNull()

    private fun deviceFile(song: Song) =
        File(
            uri = song.uri,
            path = song.path,
            addedMs =
                object : AddedMs {
                    override suspend fun resolve() = song.addedMs
                },
            modifiedMs = song.modifiedMs,
            mimeType = song.format.mimeType,
            size = song.size,
            parent = null,
        )
}
