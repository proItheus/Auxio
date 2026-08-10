/*
 * Copyright (c) 2026 Auxio Project
 * LyricsAdapter.kt is part of Auxio.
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

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.R as AR
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as MR
import org.oxycblt.auxio.databinding.ItemLyricBinding
import org.oxycblt.auxio.util.getAttrColorCompat
import org.oxycblt.auxio.util.getAttrResourceId

/** Displays lyric lines and keeps the currently playing line visually distinct. */
class LyricsAdapter(private val onLineClick: (LyricLine) -> Unit) :
    RecyclerView.Adapter<LyricsAdapter.ViewHolder>() {
    private var lines = emptyList<LyricLine>()
    private var activeIndex = -1

    fun submitList(newLines: List<LyricLine>) {
        lines = newLines
        activeIndex = -1
        notifyDataSetChanged()
    }

    /** Update the active row and return whether the visible state changed. */
    fun setActiveIndex(index: Int): Boolean {
        if (index == activeIndex) {
            return false
        }
        val oldIndex = activeIndex
        activeIndex = index
        if (oldIndex >= 0) notifyItemChanged(oldIndex)
        if (activeIndex >= 0) notifyItemChanged(activeIndex)
        return true
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemLyricBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(lines[position], position == activeIndex)
    }

    override fun getItemCount() = lines.size

    inner class ViewHolder(private val binding: ItemLyricBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(line: LyricLine, isActive: Boolean) {
            binding.root.text = line.text
            binding.root.isActivated = isActive
            binding.root.alpha = if (isActive) 1f else INACTIVE_ALPHA
            TextViewCompat.setTextAppearance(
                binding.root,
                binding.root.context.getAttrResourceId(
                    if (isActive) {
                        MR.attr.textAppearanceTitleLargeEmphasized
                    } else {
                        MR.attr.textAppearanceBodyLarge
                    }
                ),
            )
            binding.root.setTextColor(
                binding.root.context.getAttrColorCompat(
                    if (isActive) AR.attr.colorPrimary else android.R.attr.textColorSecondary
                )
            )
            binding.root.setOnClickListener { onLineClick(line) }
        }
    }

    private companion object {
        private const val INACTIVE_ALPHA = 0.7f
    }
}
