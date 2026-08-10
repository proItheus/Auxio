/*
 * Copyright (c) 2026 Auxio Project
 * LyricsRepository.kt is part of Auxio.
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

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File as IoFile
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.oxycblt.musikr.Song

/** Loads synced lyrics from a sibling LRC file or an embedded lyrics column. */
class LyricsRepository @Inject constructor(@ApplicationContext context: Context) {
    private val context = context.applicationContext
    private val contentResolver: ContentResolver
        get() = context.contentResolver

    /** Load and parse the first usable synced lyric source for [song]. */
    suspend fun load(song: Song): List<LyricLine> =
        withContext(Dispatchers.IO) {
            val names = sidecarNames(song)
            fun parse(source: String?) =
                source?.let { LyricsParser.parse(it).takeIf { lines -> lines.isNotEmpty() } }

            parse(readMediaStoreSidecar(song, names))
                ?: parse(readDocumentSidecar(song, names))
                ?: parse(readDirectSidecar(song, names))
                ?: parse(readEmbeddedLyrics(song.uri))
                ?: emptyList()
        }

    private fun sidecarNames(song: Song): List<String> {
        val fileName = song.path.name ?: return emptyList()
        val stem = fileName.substringBeforeLast('.', fileName)
        return listOf("$stem.lrc", "$stem.LRC").distinct()
    }

    private fun readMediaStoreSidecar(song: Song, names: List<String>): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || names.isEmpty()) {
            return null
        }
        val volumeName = song.path.volume.mediaStoreName ?: return null
        val relativePath =
            song.path.directory.components.unixString.let { directory ->
                if (directory.isEmpty()) "" else "$directory/"
            }
        val filesUri = MediaStore.Files.getContentUri(volumeName)
        val placeholders = names.joinToString(",") { "?" }
        val selection =
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
                "${MediaStore.MediaColumns.DISPLAY_NAME} IN ($placeholders)"
        val arguments = arrayOf(relativePath, *names.toTypedArray())
        val matches = mutableMapOf<String, Uri>()
        return runCatching {
                contentResolver
                    .query(
                        filesUri,
                        arrayOf(
                            MediaStore.Files.FileColumns._ID,
                            MediaStore.MediaColumns.DISPLAY_NAME,
                        ),
                        selection,
                        arguments,
                        null,
                    )
                    ?.use { cursor ->
                        val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                        val nameIndex =
                            cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                        while (cursor.moveToNext()) {
                            val name = cursor.getString(nameIndex)
                            val id = cursor.getLong(idIndex)
                            matches[name] = ContentUris.withAppendedId(filesUri, id)
                        }
                    }
                names.firstNotNullOfOrNull { name -> matches[name]?.let(::readText) }
            }
            .getOrNull()
    }

    private fun readDocumentSidecar(song: Song, names: List<String>): String? {
        if (names.isEmpty() || song.uri.scheme != ContentResolver.SCHEME_CONTENT) {
            return null
        }
        return runCatching {
                val authority = song.uri.authority ?: return@runCatching null
                val documentId = DocumentsContract.getDocumentId(song.uri)
                val separator = documentId.lastIndexOf('/')
                if (separator <= 0) return@runCatching null
                val parentId = documentId.substring(0, separator)
                val treeUri =
                    runCatching { DocumentsContract.getTreeDocumentId(song.uri) }
                        .getOrNull()
                        ?.let { treeId ->
                            DocumentsContract.buildTreeDocumentUri(authority, treeId)
                        }
                names.firstNotNullOfOrNull { name ->
                    val siblingId = "$parentId/$name"
                    val siblingUri =
                        if (treeUri != null) {
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, siblingId)
                        } else {
                            DocumentsContract.buildDocumentUri(authority, siblingId)
                        }
                    readText(siblingUri)
                }
            }
            .getOrNull()
    }

    private fun readDirectSidecar(song: Song, names: List<String>): String? {
        if (names.isEmpty()) {
            return null
        }
        val directory =
            if (song.uri.scheme == ContentResolver.SCHEME_FILE) {
                song.uri.path?.let(::IoFile)?.parentFile
            } else {
                song.path.volume.components
                    ?.components
                    ?.fold(IoFile(IoFile.separator)) { file, component -> file.resolve(component) }
                    ?.let { volumeRoot ->
                        song.path.directory.components.components.fold(volumeRoot) { file, component
                            ->
                            file.resolve(component)
                        }
                    }
            } ?: return null
        return names.firstNotNullOfOrNull { name ->
            readText(Uri.fromFile(IoFile(directory, name)))
        }
    }

    private fun readEmbeddedLyrics(uri: Uri): String? =
        runCatching {
                contentResolver
                    .query(uri, arrayOf(EMBEDDED_LYRICS_COLUMN), null, null, null)
                    ?.use { cursor ->
                        val index = cursor.getColumnIndex(EMBEDDED_LYRICS_COLUMN)
                        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
                    }
            }
            .getOrNull()

    private fun readText(uri: Uri): String? =
        runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    val bytes = ByteArray(MAX_SOURCE_BYTES)
                    var count = 0
                    while (count < bytes.size) {
                        val read = input.read(bytes, count, bytes.size - count)
                        if (read <= 0) break
                        count += read
                    }
                    if (count == 0) return@use null
                    decode(bytes, count)
                }
            }
            .getOrNull()

    private fun decode(bytes: ByteArray, count: Int): String {
        return when {
            count >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte() -> String(bytes, 3, count - 3, StandardCharsets.UTF_8)
            count >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, count - 2, StandardCharsets.UTF_16LE)
            count >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, count - 2, StandardCharsets.UTF_16BE)
            else -> String(bytes, 0, count, StandardCharsets.UTF_8)
        }
    }

    private companion object {
        private const val EMBEDDED_LYRICS_COLUMN = "lyrics"
        private const val MAX_SOURCE_BYTES = 1024 * 1024
    }
}
