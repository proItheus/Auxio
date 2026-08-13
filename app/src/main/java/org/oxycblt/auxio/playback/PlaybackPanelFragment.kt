/*
 * Copyright (c) 2021 Auxio Project
 * PlaybackPanelFragment.kt is part of Auxio.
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
 
package org.oxycblt.auxio.playback

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.dynamicanimation.animation.SpringForce
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.oxycblt.auxio.R
import org.oxycblt.auxio.databinding.FragmentPlaybackPanelBinding
import org.oxycblt.auxio.databinding.ViewLyricsBinding
import org.oxycblt.auxio.detail.DetailViewModel
import org.oxycblt.auxio.list.ListViewModel
import org.oxycblt.auxio.music.resolve
import org.oxycblt.auxio.music.resolveNames
import org.oxycblt.auxio.playback.lyrics.LyricLine
import org.oxycblt.auxio.playback.lyrics.LyricsAdapter
import org.oxycblt.auxio.playback.lyrics.LyricsCursor
import org.oxycblt.auxio.playback.lyrics.LyricsRepository
import org.oxycblt.auxio.playback.queue.QueueViewModel
import org.oxycblt.auxio.playback.state.RepeatMode
import org.oxycblt.auxio.playback.ui.StyledSeekBar
import org.oxycblt.auxio.playback.ui.stepper.Direction
import org.oxycblt.auxio.playback.ui.stepper.StepperOverlay
import org.oxycblt.auxio.playback.ui.swiper.CarouselTransformer
import org.oxycblt.auxio.playback.ui.swiper.CoverPagerAdapter
import org.oxycblt.auxio.playback.ui.swiper.UserAwarePagerCallback
import org.oxycblt.auxio.ui.ViewBindingFragment
import org.oxycblt.auxio.util.collectImmediately
import org.oxycblt.auxio.util.dampen
import org.oxycblt.auxio.util.recycler
import org.oxycblt.auxio.util.showToast
import org.oxycblt.auxio.util.smoothScrollByPageTo
import org.oxycblt.auxio.util.systemBarInsetsCompat
import org.oxycblt.musikr.MusicParent
import org.oxycblt.musikr.Song
import timber.log.Timber as L

/**
 * A [ViewBindingFragment] more information about the currently playing song, alongside all
 * available controls.
 *
 * @author Alexander Capehart (OxygenCobalt)
 *
 * TODO: Improve flickering situation on play button
 */
@AndroidEntryPoint
class PlaybackPanelFragment :
    ViewBindingFragment<FragmentPlaybackPanelBinding>(),
    Toolbar.OnMenuItemClickListener,
    StyledSeekBar.Listener,
    StepperOverlay.Listener {
    private val coverPagerAdapter = CoverPagerAdapter(this)
    private val playbackModel: PlaybackViewModel by activityViewModels()
    private val detailModel: DetailViewModel by activityViewModels()
    private val listModel: ListViewModel by activityViewModels()
    private val queueModel: QueueViewModel by viewModels()
    private val lyricsAdapter = LyricsAdapter(::seekToLyric)
    private var equalizerLauncher: ActivityResultLauncher<Intent>? = null
    private var userAwarePagerCallback: UserAwarePagerCallback? = null
    private var lyricsBinding: ViewLyricsBinding? = null
    private var lyricsLoadJob: Job? = null
    private var lyricPlaybackJob: Job? = null
    private var lyricsCursor: LyricsCursor? = null
    private var lyricsSongUri: Uri? = null
    private var lyricsVisible = false
    private var currentPagerPosition = 0
    private var lastLyricsInteractionElapsed = 0L

    @Inject lateinit var lyricsRepository: LyricsRepository

    override fun onCreateBinding(inflater: LayoutInflater) =
        FragmentPlaybackPanelBinding.inflate(inflater)

    override fun onBindingCreated(
        binding: FragmentPlaybackPanelBinding,
        savedInstanceState: Bundle?,
    ) {
        super.onBindingCreated(binding, savedInstanceState)

        // AudioEffect expects you to use startActivityForResult with the panel intent. There is no
        // contract analogue for this intent, so the generic contract is used instead.
        equalizerLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                // Nothing to do
            }

        // --- UI SETUP ---
        binding.root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.systemBarInsetsCompat
            view.updatePadding(bottom = bars.bottom)
            insets
        }

        binding.playbackToolbar.apply {
            setNavigationOnClickListener { playbackModel.openMain() }
            setOnMenuItemClickListener(this@PlaybackPanelFragment)
        }

        binding.playbackPager.apply {
            adapter = coverPagerAdapter
            userAwarePagerCallback =
                UserAwarePagerCallback(this) {
                        // Posting the queue goto command prevents the seekbar pos from desyncing
                        // from the song's duration, which creates a visual flicker in the seekbar.
                        post { queueModel.goto(it) }
                    }
                    .also { it.attach() }
            setPageTransformer(CarouselTransformer())
            recycler().apply {
                // Make it possible to collapse the bottom sheet from the ViewPager's touch area.
                isNestedScrollingEnabled = false
                // Visual effect consistency
                // TODO: Custom overscroll?
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            // Make it easier to collapse the bottom sheet
            dampen()
            offscreenPageLimit = 1
        }

        lyricsBinding =
            ViewLyricsBinding.inflate(layoutInflater, binding.playbackLyricsContainer, true)
        lyricsBinding?.lyricsRecycler?.apply {
            adapter = lyricsAdapter
            // Remember when the user last touched the lyrics so the active-line refocus can
            // stand back while they browse the list.
            setOnTouchListener { _, event ->
                if (
                    event.actionMasked == MotionEvent.ACTION_DOWN ||
                        event.actionMasked == MotionEvent.ACTION_MOVE
                ) {
                    lastLyricsInteractionElapsed = SystemClock.uptimeMillis()
                }
                false
            }
        }

        // Set up fast seek overlay
        binding.playbackSong.apply {
            isSelected = true
            setOnClickListener { navigateToCurrentSong() }
        }
        binding.playbackArtist.apply {
            isSelected = true
            setOnClickListener { navigateToCurrentArtist() }
        }
        binding.playbackAlbum?.apply {
            isSelected = true
            setOnClickListener { navigateToCurrentAlbum() }
        }

        binding.playbackSeekBar?.listener = this

        // Set up actions
        // TODO: Add better playback button accessibility
        binding.playbackRepeat.setOnClickListener { playbackModel.toggleRepeatMode() }
        binding.playbackSkipPrev.setOnClickListener { playbackModel.prev() }
        binding.playbackPlayPause.apply {
            @SuppressLint("RestrictedApi")
            setCornerSpringForce(
                SpringForce().apply {
                    stiffness = 700f
                    dampingRatio = 0.9f
                }
            )
            setOnClickListener { playbackModel.togglePlaying() }
        }
        binding.playbackSkipNext.setOnClickListener { playbackModel.next() }
        binding.playbackShuffle.setOnClickListener { playbackModel.toggleShuffled() }
        binding.playbackMore?.setOnClickListener {
            playbackModel.song.value?.let {
                listModel.openMenu(R.menu.playback_song, it, PlaySong.ByItself)
            }
        }

        // --- VIEWMODEL SETUP --
        collectImmediately(playbackModel.song, ::updateSong)
        collectImmediately(playbackModel.parent, ::updateParent)
        collectImmediately(playbackModel.positionDs, ::updatePosition)
        collectImmediately(playbackModel.repeatMode, ::updateRepeat)
        collectImmediately(playbackModel.isPlaying, ::updatePlaying)
        collectImmediately(playbackModel.isShuffled, ::updateShuffled)
        collectImmediately(playbackModel.pagerQueue, ::updatePager)
    }

    // FIXME: Old code!! Maybe not necessary anymore?
    //    override fun onStart() {
    //        super.onStart()
    //        playbackModel.song.value?.let { requireBinding().playbackCover.bind(it) }
    //        requireBinding().root.viewTreeObserver.addOnGlobalLayoutListener(this)
    //    }

    //    override fun onStop() {
    //        super.onStop()
    //        requireBinding().root.viewTreeObserver.removeOnGlobalLayoutListener(this)
    //    }

    //    override fun onGlobalLayout() {
    //        if (binding == null || lastCoverWidth < 0) {
    //            return
    //        }
    // Hacky workaround for cover radius not being preserved in between sizing changes
    // (i.e split screen or landscape mode)
    // For some reason ConstraintLayout does several passes on 1:1 elements that causes their
    // size to radically change, so we wait until it stabilizes and then force an image
    // reload if needed. Optimistically this is a no-op from coil caching, but when the cover
    // did accidentally load the wrong image (with weird corner radius intended for bigger
    // covers) we can force it to reload.
    // If this breaks, it's fine since we also started a load as we normally did w/state
    // updates, so the cover will not break.
    //        val binding = requireBinding()
    //        val coverWidth = binding.playbackCover.width
    //        if (lastCoverWidth != coverWidth) {
    //            lastCoverWidth = coverWidth
    //        } else {
    //            playbackModel.song.value?.let { binding.playbackCover.bind(it) }
    //            lastCoverWidth = -1
    //        }
    //    }

    override fun onDestroyBinding(binding: FragmentPlaybackPanelBinding) {
        equalizerLauncher = null
        lyricsLoadJob?.cancel()
        lyricsLoadJob = null
        lyricPlaybackJob?.cancel()
        lyricPlaybackJob = null
        lyricsCursor = null
        lyricsSongUri = null
        lyricsBinding?.lyricsRecycler?.adapter = null
        lyricsBinding = null
        lyricsVisible = false
        binding.playbackRepeat.clearPendingIcon()
        binding.playbackSong.isSelected = false
        binding.playbackArtist.isSelected = false
        binding.playbackAlbum?.isSelected = false
        binding.playbackToolbar.setOnMenuItemClickListener(null)
        userAwarePagerCallback?.release()
        binding.playbackPager.adapter = null
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_open_equalizer) {
            // Launch the system equalizer app, if possible.
            L.d("Launching equalizer")
            val equalizerIntent =
                Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
                    // Provide audio session ID so the equalizer can show options for this app
                    // in particular.
                    .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, playbackModel.currentAudioSessionId)
                    // Signal music type so that the equalizer settings are appropriate for
                    // music playback.
                    .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            try {
                requireNotNull(equalizerLauncher) { "Equalizer panel launcher was not available" }
                    .launch(equalizerIntent)
            } catch (e: ActivityNotFoundException) {
                requireContext().showToast(R.string.err_no_app)
            }
            return true
        }

        if (item.itemId == R.id.action_open_lyrics) {
            if (lyricsVisible) {
                hideLyrics()
            } else {
                onSingleTap()
            }
            return true
        }

        return false
    }

    override fun onSeekConfirmed(positionDs: Long) {
        playbackModel.seekTo(positionDs)
    }

    private fun updateSong(song: Song?) {
        if (song == null) {
            hideLyrics()
            return
        }

        val binding = requireBinding()
        val context = requireContext()
        L.d("Updating song display: $song")
        binding.playbackSong.text = song.name.resolve(context)
        binding.playbackArtist.text = song.artists.resolveNames(context)
        binding.playbackAlbum?.text = song.album.name.resolve(context)
        binding.playbackSeekBar?.durationDs = song.durationMs.msToDs()

        if (lyricsLoadJob?.isActive == true && lyricsSongUri != song.uri) {
            lyricsLoadJob?.cancel()
            lyricsLoadJob = null
        }
        if (lyricsVisible && lyricsSongUri != song.uri) {
            loadLyrics(song)
        }
    }

    private fun updateParent(parent: MusicParent?) {
        val binding = requireBinding()
        val context = requireContext()
        binding.playbackToolbar.subtitle =
            parent?.run { name.resolve(context) } ?: context.getString(R.string.lbl_all_songs)
    }

    private fun updatePosition(positionDs: Long) {
        requireBinding().playbackSeekBar?.positionDs = positionDs

        val cursor = lyricsCursor ?: return
        if (!cursor.update(positionDs.dsToMs())) return
        val activeIndex = cursor.activeIndex
        val idle = SystemClock.uptimeMillis() - lastLyricsInteractionElapsed
        if (
            lyricsAdapter.setActiveIndex(activeIndex) &&
                activeIndex >= 0 &&
                idle >= LYRICS_REFOCUS_DELAY_MS
        ) {
            centerOnLyric(activeIndex)
        }
    }

    /** Smoothly scroll so the active lyric line sits in the vertical center of the view. */
    private fun centerOnLyric(index: Int) {
        val recycler = lyricsBinding?.lyricsRecycler ?: return
        val layoutManager = recycler.layoutManager as? LinearLayoutManager ?: return
        val scroller =
            object : LinearSmoothScroller(recycler.context) {
                override fun calculateDtToFit(
                    viewStart: Int,
                    viewEnd: Int,
                    boxStart: Int,
                    boxEnd: Int,
                    snapPreference: Int,
                ): Int =
                    (boxStart + (boxEnd - boxStart) / 2) - (viewStart + (viewEnd - viewStart) / 2)
            }
        scroller.targetPosition = index
        layoutManager.startSmoothScroll(scroller)
    }

    private fun updateRepeat(repeatMode: RepeatMode) {
        val repeatButton = requireBinding().playbackRepeat
        repeatButton.isChecked = repeatMode != RepeatMode.NONE
        repeatButton.setIconResource(repeatMode.icon)
    }

    private fun updatePlaying(isPlaying: Boolean) {
        requireBinding().playbackPlayPause.isChecked = isPlaying
        requireBinding().playbackSeekBar?.setWaveEnabled(isPlaying)
    }

    private fun updateShuffled(isShuffled: Boolean) {
        requireBinding().playbackShuffle.isChecked = isShuffled
    }

    private fun updatePager(queue: PagerQueue) {
        // Right now there's easily 140ms of frame skipping when going next/prev. This is primarily
        // the fault of specifically the nested bottom sheet UI setup, which is intractable to
        // optimize. If I don't do multiple remeasures/relayouts on every slightest state
        // instability
        // I will suddenly encounter insane issues where the sheet fails to measure, appears below
        // the sidebar, flies away, not changing with ui scale, etc, often only on third-party OEM
        // ROMs that randomly mangle  SDK APIs and the SystemUI chrome for no reason.
        //
        // Historically this was not an issue, as I did not animate next/prev. Now I do, and it's
        // highly noticeable. So at least for plain next/prev I have to hack around it, do not
        // execute any transition until the state has fully adjudicated and laid out the UI. It's
        // not effective for swiping but there's nothing I can do there.
        //
        // Eventually one day Claude Fable 6.7 will probably be able to figure out that you need to
        // reflect into System.FoobaCrumbo::beegieConnector(GoolaUtils.PlubBud) and call it
        // specifically with 0x189B31FA alongside disabling the AndroidX Helpo SuperCharge by
        // manually clobbering `BottomSheetM2InternalBoogieCompat::scrimbloManager` to null for it
        // to not actually randomly mangle the sheets and do it in 1 clean layout, but for now I
        // must do this to keep my sanity.
        //
        // Actual snippet here was codex, just cleaned & adapted it / cognitive ownership
        requireBinding().playbackPager.apply {
            if (!isAttachedToWindow) {
                post { updatePagerImpl(queue) }
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isHardwareAccelerated) {
                // New version using post-Q frame hooks
                viewTreeObserver.registerFrameCommitCallback {
                    post { postOnAnimation { updatePagerImpl(queue) } }
                }
                postInvalidateOnAnimation()
            } else {
                // Let current layout happen, then wait for the next to conclude
                postOnAnimation { postOnAnimation { updatePagerImpl(queue) } }
            }
        }
    }

    private fun updatePagerImpl(queue: PagerQueue) {
        // Android insanity means this may be executed after view destruction
        // but only on some devices.
        val binding = binding ?: return

        val command = playbackModel.pagerCommand.consume()
        if (command == null) {
            // This probably shouldn't happen in practice, as QueueViewModel directly
            // attaches to PlaybackStateManager and will basically always initialize
            // with a command as a result.
            //
            // If it does happen we should just make sure the UI state is aligned. Don't
            // want broken UI.
            coverPagerAdapter.update(queue.queue, null)
            binding.playbackPager.setCurrentItem(queue.index, false)
            return
        }

        if (command.update != null) {
            // queue needs to be updated.
            coverPagerAdapter.update(queue.queue, command.update)
        }

        if (command.scroll != null) {
            // we need to scroll, however the smooth scroll only really looks best
            // when we are only doing next/prev due to various factors. better to
            // just not animate on outright gotos or queue updates
            val delta = binding.playbackPager.currentItem - command.scroll
            if (delta == 0) {
                // user scroll, carry on
                return
            }
            if (command.update == null && abs(delta) == 1) {
                binding.playbackPager.smoothScrollByPageTo(command.scroll)
            } else {
                binding.playbackPager.setCurrentItem(command.scroll, false)
            }
        }
    }

    override fun onSingleTap() {
        if (lyricsVisible || lyricsLoadJob?.isActive == true) return
        playbackModel.song.value?.let(::loadLyrics)
    }

    private fun loadLyrics(song: Song) {
        val songUri = song.uri
        lyricsLoadJob?.cancel()
        lyricPlaybackJob?.cancel()
        lyricPlaybackJob = null
        lyricsSongUri = songUri
        lyricsCursor = null
        lastLyricsInteractionElapsed = 0L
        lyricsAdapter.submitList(emptyList())
        if (lyricsVisible) {
            lyricsBinding?.lyricsEmpty?.apply {
                isVisible = true
                setText(R.string.lng_lyrics_loading)
            }
        }

        lyricsLoadJob =
            viewLifecycleOwner.lifecycleScope.launch {
                val lines = lyricsRepository.load(song)
                if (lyricsSongUri != songUri || playbackModel.song.value?.uri != songUri) {
                    return@launch
                }
                if (lines.isEmpty()) {
                    if (lyricsVisible) {
                        hideLyrics()
                    } else {
                        lyricsSongUri = null
                    }
                    return@launch
                }

                lyricsCursor = LyricsCursor(lines)
                lyricsAdapter.submitList(lines)
                lyricsBinding?.lyricsEmpty?.isVisible = false
                if (!lyricsVisible) {
                    lyricsVisible = true
                    binding?.apply {
                        playbackPager.isInvisible = true
                        playbackInfoContainer.isInvisible = true
                        playbackLyricsContainer.isVisible = true
                    }
                    updateLyricsAction()
                }
                updatePosition(playbackModel.positionDs.value)
            }
    }

    private fun hideLyrics() {
        lyricsLoadJob?.cancel()
        lyricsLoadJob = null
        lyricsCursor = null
        lyricsSongUri = null
        lyricsAdapter.submitList(emptyList())
        lyricsVisible = false
        binding?.apply {
            playbackLyricsContainer.isVisible = false
            playbackPager.isInvisible = false
            playbackInfoContainer.isInvisible = false
        }
        updateLyricsAction()
    }

    private fun updateLyricsAction() {
        binding
            ?.playbackToolbar
            ?.getMenuButton(R.id.action_open_lyrics)
            ?.setIconResource(
                if (lyricsVisible) R.drawable.ic_close_24 else R.drawable.ic_lyrics_24
            )
    }

    private fun seekToLyric(line: LyricLine) {
        val song = playbackModel.song.value ?: return
        val cursor = lyricsCursor ?: return
        // Round the target up to a deci-second boundary: the position flow is quantized with
        // floorDiv(100), so seeking to an exact start would be reported one tick as slightly
        // before the line, briefly re-highlighting the previous line.
        val targetMs = ((line.startMs + 99) / 100) * 100
        playbackModel.seekToMs(targetMs.coerceIn(0L, song.durationMs))
        playLyricOnce(cursor, line)
    }

    /**
     * If playback was paused when the line was tapped, play just this line and pause again at its
     * end, making it easy to learn a song line by line. Tapping another line, loading a new song,
     * or leaving the fragment cancels the pending pause.
     */
    private fun playLyricOnce(cursor: LyricsCursor, line: LyricLine) {
        lyricPlaybackJob?.cancel()
        if (playbackModel.isPlaying.value) return
        val index = cursor.indexOf(line)
        if (index < 0) return
        val startMs = line.startMs
        val endMs = cursor.intervalEnd(index)
        playbackModel.play()
        lyricPlaybackJob =
            viewLifecycleOwner.lifecycleScope.launch {
                // play() above takes effect asynchronously: the isPlaying flow still reports
                // paused here, and reading it now would skip the monitor and pause again
                // immediately. Wait until the player actually starts before tracking the end.
                playbackModel.isPlaying.first { it }
                // The seek may also not have landed yet: wait until the position actually
                // enters the line's interval before arming the end boundary, otherwise a
                // backward seek looks like it already passed the end and pauses immediately.
                while (isActive && playbackModel.isPlaying.value) {
                    val positionMs = playbackModel.positionDs.value.dsToMs()
                    if (positionMs >= startMs && positionMs < endMs) break
                    delay(50)
                }
                while (isActive && playbackModel.isPlaying.value) {
                    if (playbackModel.positionDs.value.dsToMs() >= endMs) break
                    delay(50)
                }
                playbackModel.pause()
            }
    }

    private fun navigateToCurrentSong() {
        playbackModel.song.value?.let(detailModel::showAlbum)
    }

    private fun navigateToCurrentArtist() {
        playbackModel.song.value?.let(detailModel::showArtist)
    }

    private fun navigateToCurrentAlbum() {
        playbackModel.song.value?.let { detailModel.showAlbum(it.album) }
    }

    override fun seek(direction: Direction) {
        when (direction) {
            Direction.FORWARDS -> playbackModel.stepForward()
            Direction.BACKWARDS -> playbackModel.stepBackwards()
        }
    }

    private companion object {
        /**
         * How long the user must stop touching the lyrics before the active line refocus resumes.
         */
        private const val LYRICS_REFOCUS_DELAY_MS = 500L
    }
}
