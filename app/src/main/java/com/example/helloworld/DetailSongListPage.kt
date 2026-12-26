package com.example.helloworld

import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import java.util.Locale

class DetailSongListPage(
    activity: MainActivity,
    private val kind: Kind,
    private val targetName: String
) : ChromeListPage(
    activity,
    if (kind == Kind.ALBUM) MainTab.ALBUMS else MainTab.ARTISTS
) {

    enum class Kind {
        ALBUM,
        ARTIST
    }

    override val id = when (kind) {
        Kind.ALBUM -> ALBUM_PREFIX + targetName
        Kind.ARTIST -> ARTIST_PREFIX + targetName
    }

    private lateinit var detailTitle: TextView
    private lateinit var detailList: ListView
    private lateinit var adapter: TrackListAdapter
    private var viewsReady = false
    private var currentSourceTracks: List<Track> = emptyList()
    private var displayTracks: List<Track> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup
    ): View = inflater.inflate(R.layout.page_detail_song_list, container, false)

    override fun onViewCreated(view: View) {
        detailTitle = view.findViewById(R.id.detailTitle)
        detailTitle.text = targetName
        detailList = view.findViewById(R.id.detailSongList)

        setupChrome(view)
        setupList(detailList)

        adapter = TrackListAdapter(activity) { track ->
            if (kind == Kind.ALBUM) track.artist else track.album
        }
        detailList.adapter = adapter
        detailList.setOnItemClickListener { _, _, position, _ ->
            if (position in displayTracks.indices) {
                activity.playQueue(displayTracks, position)
            }
        }
        view.findViewById<Button>(R.id.backButton).setOnClickListener {
            activity.navigateBack()
        }

        viewsReady = true
        refreshList()
    }

    override fun onLibraryChanged(tracks: List<Track>) {
        if (tracks == currentSourceTracks) return
        currentSourceTracks = tracks.toList()
        if (viewsReady) {
            refreshList()
        }
    }

    private fun refreshList() {
        val filtered = currentSourceTracks.filter { track ->
            if (kind == Kind.ALBUM) {
                normalizedAlbum(track) == targetName
            } else {
                normalizedArtist(track) == targetName
            }
        }
        val sorted = when (kind) {
            Kind.ALBUM -> filtered.sortedWith(
                compareBy<Track> { it.discNumber }
                    .thenBy { it.trackNumber }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
                    .thenBy { it.id }
            )
            Kind.ARTIST -> filtered.sortedWith(
                compareBy<Track> { normalizedAlbum(it).lowercase(Locale.ROOT) }
                    .thenBy { it.discNumber }
                    .thenBy { it.trackNumber }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
                    .thenBy { it.id }
            )
        }
        if (sorted == displayTracks) return
        displayTracks = sorted
        adapter.submit(displayTracks)
        if (displayTracks.isNotEmpty()) {
            applyRestoredScroll(detailList)
        }
    }

    private fun normalizedAlbum(track: Track): String {
        val album = track.album.trim()
        return if (album.isEmpty() || album == MediaStore.UNKNOWN_STRING) {
            activity.getString(R.string.unknown_album)
        } else {
            album
        }
    }

    private fun normalizedArtist(track: Track): String {
        val artist = track.artist.trim()
        return if (artist.isEmpty() || artist == MediaStore.UNKNOWN_STRING) {
            activity.getString(R.string.unknown_artist)
        } else {
            artist
        }
    }

    companion object {
        const val ALBUM_PREFIX = "album_songs:"
        const val ARTIST_PREFIX = "artist_songs:"

        fun albumPageId(albumName: String): String = ALBUM_PREFIX + albumName

        fun artistPageId(artistName: String): String = ARTIST_PREFIX + artistName
    }
}
