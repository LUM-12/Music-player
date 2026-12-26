package com.example.helloworld

import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import java.util.Locale

class ArtistsPage(activity: MainActivity) : ChromeListPage(activity, MainTab.ARTISTS) {

    override val id = PAGE_ID

    private lateinit var adapter: BrowseRowAdapter
    private lateinit var artistsList: ListView
    private var currentTracks: List<Track> = emptyList()
    private var currentEntries: List<BrowseEntry> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup
    ): View = inflater.inflate(R.layout.page_artists, container, false)

    override fun onViewCreated(view: View) {
        artistsList = view.findViewById(R.id.artistsList)
        setupChrome(view)
        setupList(artistsList)
        adapter = BrowseRowAdapter(activity)
        artistsList.adapter = adapter
        artistsList.setOnItemClickListener { _, _, position, _ ->
            currentEntries.getOrNull(position)?.let { entry ->
                activity.openArtistSongs(entry.name)
            }
        }
    }

    override fun onLibraryChanged(tracks: List<Track>) {
        if (tracks == currentTracks) return
        currentTracks = tracks.toList()
        currentEntries = currentTracks
            .groupBy { normalizedArtist(it) }
            .map { (name, songs) -> BrowseEntry(name, songs.size) }
            .sortedWith(
                compareBy<BrowseEntry> { it.name.lowercase(Locale.ROOT) }
                    .thenBy { it.name }
            )
        adapter.submit(currentEntries)
        if (currentEntries.isNotEmpty()) {
            applyRestoredScroll(artistsList)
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
        const val PAGE_ID = "artists"
    }
}
