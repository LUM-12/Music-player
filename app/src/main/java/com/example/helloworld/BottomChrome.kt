package com.example.helloworld

import android.graphics.Typeface
import android.view.View
import android.widget.Button
import android.widget.TextView

enum class MainTab {
    SONGS,
    ALBUMS,
    ARTISTS
}

/**
 * Binds the shared mini player and bottom tab bar included in browse pages.
 */
class BottomChrome(
    private val host: MainActivity,
    private val root: View,
    private val activeTab: MainTab
) {
    private val miniPlayerTitle: TextView = root.findViewById(R.id.miniPlayerTitle)
    private val miniPlayerArtist: TextView = root.findViewById(R.id.miniPlayerArtist)
    private val miniPlayPauseButton: Button = root.findViewById(R.id.miniPlayPauseButton)
    private val songsTab: Button = root.findViewById(R.id.songsTab)
    private val albumsTab: Button = root.findViewById(R.id.albumsTab)
    private val artistsTab: Button = root.findViewById(R.id.artistsTab)
    private val normalTypeface = songsTab.typeface
    private val selectedTypeface = Typeface.create(normalTypeface, Typeface.BOLD)

    fun bind() {
        root.findViewById<View>(R.id.miniPlayer).setOnClickListener {
            host.openNowPlaying()
        }
        miniPlayPauseButton.setOnClickListener {
            host.togglePlayback()
        }
        songsTab.setOnClickListener { host.selectTab(MainTab.SONGS) }
        albumsTab.setOnClickListener { host.selectTab(MainTab.ALBUMS) }
        artistsTab.setOnClickListener { host.selectTab(MainTab.ARTISTS) }
        updateTabSelection()
    }

    fun updateNowPlaying(track: Track?, isPlaying: Boolean) {
        miniPlayerTitle.text = track?.title ?: host.getString(R.string.nothing_playing)
        miniPlayerArtist.text = track?.artist ?: ""
        miniPlayPauseButton.text =
            host.getString(if (isPlaying) R.string.pause else R.string.play)
    }

    private fun updateTabSelection() {
        styleTab(songsTab, activeTab == MainTab.SONGS)
        styleTab(albumsTab, activeTab == MainTab.ALBUMS)
        styleTab(artistsTab, activeTab == MainTab.ARTISTS)
    }

    private fun styleTab(button: Button, selected: Boolean) {
        button.isSelected = selected
        button.alpha = if (selected) 1f else 0.6f
        button.typeface = if (selected) selectedTypeface else normalTypeface
    }
}
