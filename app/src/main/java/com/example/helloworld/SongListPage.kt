package com.example.helloworld

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ListView
import android.widget.TextView

class SongListPage(activity: MainActivity) : ChromeListPage(activity, MainTab.SONGS) {

    override val id = PAGE_ID

    private lateinit var adapter: TrackListAdapter
    private lateinit var messageContainer: View
    private lateinit var statusText: TextView
    private lateinit var retryButton: Button
    private lateinit var audioList: ListView
    private var currentTracks: List<Track> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup
    ): View = inflater.inflate(R.layout.page_song_list, container, false)

    override fun onViewCreated(view: View) {
        messageContainer = view.findViewById(R.id.messageContainer)
        statusText = view.findViewById(R.id.statusText)
        retryButton = view.findViewById(R.id.retryButton)
        audioList = view.findViewById(R.id.audioList)

        setupChrome(view)
        setupList(audioList)

        adapter = TrackListAdapter(activity)
        audioList.adapter = adapter
        audioList.setOnItemClickListener { _, _, position, _ ->
            activity.playTrack(position)
        }
        retryButton.setOnClickListener {
            activity.onRetryClicked()
        }
    }

    override fun onLibraryChanged(tracks: List<Track>) {
        if (tracks == currentTracks) return
        currentTracks = tracks.toList()
        adapter.submit(currentTracks)
        if (currentTracks.isNotEmpty()) {
            applyRestoredScroll(audioList)
        }
    }

    fun showMessage(message: String, showRetry: Boolean) {
        statusText.text = message
        retryButton.visibility = if (showRetry) View.VISIBLE else View.GONE
        messageContainer.visibility = View.VISIBLE
        audioList.visibility = View.GONE
    }

    fun showList() {
        messageContainer.visibility = View.GONE
        audioList.visibility = View.VISIBLE
    }

    companion object {
        const val PAGE_ID = "song_list"
    }
}
