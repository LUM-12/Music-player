package com.example.helloworld

import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import java.util.Locale

class AlbumsPage(activity: MainActivity) : ChromeListPage(activity, MainTab.ALBUMS) {

    override val id = PAGE_ID

    private lateinit var adapter: BrowseRowAdapter
    private lateinit var albumsList: ListView
    private var currentTracks: List<Track> = emptyList()
    private var currentEntries: List<BrowseEntry> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup
    ): View = inflater.inflate(R.layout.page_albums, container, false)

    override fun onViewCreated(view: View) {
        albumsList = view.findViewById(R.id.albumsList)
        setupChrome(view)
        setupList(albumsList)
        adapter = BrowseRowAdapter(activity)
        albumsList.adapter = adapter
        albumsList.setOnItemClickListener { _, _, position, _ ->
            currentEntries.getOrNull(position)?.let { entry ->
                activity.openAlbumSongs(entry.name)
            }
        }
    }

    override fun onLibraryChanged(tracks: List<Track>) {
        if (tracks == currentTracks) return
        currentTracks = tracks.toList()
        currentEntries = currentTracks
            .groupBy { normalizedAlbum(it) }
            .map { (name, songs) -> BrowseEntry(name, songs.size) }
            .sortedWith(
                compareBy<BrowseEntry> { it.name.lowercase(Locale.ROOT) }
                    .thenBy { it.name }
            )
        adapter.submit(currentEntries)
        if (currentEntries.isNotEmpty()) {
            applyRestoredScroll(albumsList)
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

    companion object {
        const val PAGE_ID = "albums"
    }
}
