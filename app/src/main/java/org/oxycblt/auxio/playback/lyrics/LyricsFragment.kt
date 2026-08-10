/*
 * Copyright (c) 2026 Auxio Project
 * LyricsFragment.kt is part of Auxio.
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

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.oxycblt.auxio.R
import org.oxycblt.auxio.databinding.FragmentLyricsBinding
import org.oxycblt.auxio.playback.PlaybackViewModel
import org.oxycblt.auxio.playback.dsToMs
import org.oxycblt.auxio.ui.ViewBindingBottomSheetDialogFragment
import org.oxycblt.auxio.util.collectImmediately
import org.oxycblt.musikr.Song

/** A synced lyric sheet for the currently playing song. */
@AndroidEntryPoint
class LyricsFragment : ViewBindingBottomSheetDialogFragment<FragmentLyricsBinding>() {
    private val playbackModel: PlaybackViewModel by activityViewModels()
    private val lyricsAdapter = LyricsAdapter(::seekToLine)
    private var lyricsJob: Job? = null
    private var lyricsCursor: LyricsCursor? = null
    private var currentSongUri: Uri? = null

    @Inject lateinit var lyricsRepository: LyricsRepository

    override fun onCreateBinding(inflater: LayoutInflater) = FragmentLyricsBinding.inflate(inflater)

    override fun onBindingCreated(binding: FragmentLyricsBinding, savedInstanceState: Bundle?) {
        super.onBindingCreated(binding, savedInstanceState)
        binding.lyricsToolbar.setNavigationOnClickListener { dismiss() }
        binding.lyricsRecycler.adapter = lyricsAdapter
        collectImmediately(playbackModel.song, ::updateSong)
        collectImmediately(playbackModel.positionDs, ::updatePosition)
    }

    override fun onDestroyBinding(binding: FragmentLyricsBinding) {
        lyricsJob?.cancel()
        lyricsJob = null
        binding.lyricsRecycler.adapter = null
    }

    private fun updateSong(song: Song?) {
        lyricsJob?.cancel()
        lyricsCursor = null
        currentSongUri = song?.uri
        lyricsAdapter.submitList(emptyList())
        val binding = binding ?: return
        binding.lyricsEmpty.isVisible = true
        binding.lyricsEmpty.setText(
            if (song == null) R.string.lng_no_lyrics else R.string.lng_lyrics_loading
        )
        if (song == null) {
            return
        }

        lyricsJob =
            viewLifecycleOwner.lifecycleScope.launch {
                val lines = lyricsRepository.load(song)
                if (currentSongUri != song.uri) {
                    return@launch
                }
                lyricsCursor = LyricsCursor(lines)
                lyricsAdapter.submitList(lines)
                binding.lyricsEmpty.isVisible = lines.isEmpty()
                if (lines.isEmpty()) {
                    binding.lyricsEmpty.setText(R.string.lng_no_lyrics)
                }
                updatePosition(playbackModel.positionDs.value)
            }
    }

    private fun updatePosition(positionDs: Long) {
        val binding = binding ?: return
        val cursor = lyricsCursor ?: return
        if (!cursor.update(positionDs.dsToMs())) return
        val activeIndex = cursor.activeIndex
        if (lyricsAdapter.setActiveIndex(activeIndex) && activeIndex >= 0) {
            binding.lyricsRecycler.smoothScrollToPosition(activeIndex)
        }
    }

    private fun seekToLine(line: LyricLine) {
        val song = playbackModel.song.value ?: return
        // Round the target up to a deci-second boundary: the position flow is quantized with
        // floorDiv(100), so seeking to an exact start would be reported one tick as slightly
        // before the line, briefly re-highlighting the previous line.
        val targetMs = ((line.startMs + 99) / 100) * 100
        playbackModel.seekToMs(targetMs.coerceIn(0L, song.durationMs))
    }

    companion object {
        private const val TAG = "LyricsFragment"

        fun show(fragmentManager: FragmentManager) {
            if (fragmentManager.findFragmentByTag(TAG) == null) {
                LyricsFragment().show(fragmentManager, TAG)
            }
        }
    }
}
