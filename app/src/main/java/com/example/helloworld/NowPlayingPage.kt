package com.example.helloworld

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

class NowPlayingPage(activity: MainActivity) : Page(activity) {

    override val id = PAGE_ID

    private lateinit var albumArt: ImageView
    private lateinit var albumArtLoader: AlbumArtLoader
    private lateinit var nowPlayingTitle: TextView
    private lateinit var nowPlayingArtist: TextView
    private lateinit var playPauseButton: Button
    private lateinit var seekBar: SeekBar
    private lateinit var elapsedText: TextView
    private lateinit var totalText: TextView
    private var artTargetSizePx = 1
    private var artTrackId: Long? = null
    private var artInitialized = false
    private var userSeeking = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup
    ): View = inflater.inflate(R.layout.page_now_playing, container, false)

    override fun onViewCreated(view: View) {
        albumArt = view.findViewById(R.id.albumArt)
        albumArtLoader = AlbumArtLoader(activity)
        artTargetSizePx = activity.resources.getDimensionPixelSize(R.dimen.album_art_size)
        nowPlayingTitle = view.findViewById(R.id.nowPlayingTitle)
        nowPlayingArtist = view.findViewById(R.id.nowPlayingArtist)
        playPauseButton = view.findViewById(R.id.playPauseButton)
        seekBar = view.findViewById(R.id.seekBar)
        elapsedText = view.findViewById(R.id.elapsedText)
        totalText = view.findViewById(R.id.totalText)

        view.findViewById<Button>(R.id.backButton).setOnClickListener {
            activity.navigateBack()
        }
        playPauseButton.setOnClickListener {
            activity.togglePlayback()
        }
        view.findViewById<Button>(R.id.prevButton).setOnClickListener {
            activity.skipPrevious()
        }
        view.findViewById<Button>(R.id.nextButton).setOnClickListener {
            activity.skipNext()
        }
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    elapsedText.text = formatTime(progress)
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(bar: SeekBar?) {
                userSeeking = false
                activity.seekTo(bar?.progress ?: 0)
            }
        })
    }

    override fun onDestroy() {
        if (::albumArtLoader.isInitialized) {
            albumArtLoader.shutdown()
        }
    }

    override fun updateNowPlaying(track: Track?, isPlaying: Boolean) {
        nowPlayingTitle.text = track?.title ?: activity.getString(R.string.nothing_playing)
        nowPlayingArtist.text = track?.artist ?: ""
        playPauseButton.text =
            activity.getString(if (isPlaying) R.string.pause else R.string.play)
        updateAlbumArt(track)
    }

    private fun updateAlbumArt(track: Track?) {
        val newTrackId = track?.id
        if (artInitialized && newTrackId == artTrackId) return
        artInitialized = true
        artTrackId = newTrackId

        // Clear the previous song's art synchronously so quick skips never show it.
        albumArt.setImageResource(R.drawable.ic_album_art_placeholder)
        if (track == null) {
            albumArtLoader.clear()
            return
        }
        val requestedTrackId = track.id
        albumArtLoader.load(track.uri, artTargetSizePx) { bitmap ->
            if (artTrackId != requestedTrackId) return@load
            if (bitmap != null) {
                albumArt.setImageBitmap(bitmap)
            } else {
                albumArt.setImageResource(R.drawable.ic_album_art_placeholder)
            }
        }
    }

    fun updateProgress(duration: Int, position: Int, hasTrack: Boolean) {
        seekBar.isEnabled = hasTrack && duration > 0
        if (duration > 0) {
            if (seekBar.max != duration) {
                seekBar.max = duration
            }
            totalText.text = formatTime(duration)
            if (!userSeeking) {
                val clamped = position.coerceIn(0, duration)
                seekBar.progress = clamped
                elapsedText.text = formatTime(clamped)
            }
        } else {
            seekBar.max = 0
            totalText.text = formatTime(0)
            if (!userSeeking) {
                seekBar.progress = 0
                elapsedText.text = formatTime(0)
            }
        }
    }

    fun cancelSeeking() {
        userSeeking = false
    }

    private fun formatTime(ms: Int): String {
        val totalSeconds = ms.coerceAtLeast(0) / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    companion object {
        const val PAGE_ID = "now_playing"
    }
}
