package com.example.helloworld

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView

class SongListPage(activity: MainActivity) : Page(activity) {

    override val id = PAGE_ID

    private lateinit var adapter: TrackAdapter
    private lateinit var messageContainer: View
    private lateinit var statusText: TextView
    private lateinit var retryButton: Button
    private lateinit var audioList: ListView
    private lateinit var miniPlayerTitle: TextView
    private lateinit var miniPlayerArtist: TextView
    private lateinit var miniPlayPauseButton: Button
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
        miniPlayerTitle = view.findViewById(R.id.miniPlayerTitle)
        miniPlayerArtist = view.findViewById(R.id.miniPlayerArtist)
        miniPlayPauseButton = view.findViewById(R.id.miniPlayPauseButton)

        adapter = TrackAdapter(activity, mutableListOf())
        audioList.adapter = adapter
        audioList.setOnItemClickListener { _, _, position, _ ->
            activity.playTrack(position)
        }

        view.findViewById<Button>(R.id.retryButton).setOnClickListener {
            activity.onRetryClicked()
        }
        view.findViewById<View>(R.id.miniPlayer).setOnClickListener {
            activity.openNowPlaying()
        }
        miniPlayPauseButton.setOnClickListener {
            activity.togglePlayback()
        }
    }

    fun setTracks(tracks: List<Track>) {
        if (tracks == currentTracks) return
        currentTracks = tracks.toList()
        adapter.clear()
        adapter.addAll(currentTracks)
        adapter.notifyDataSetChanged()
    }

    fun updateNowPlaying(track: Track?, isPlaying: Boolean) {
        miniPlayerTitle.text = track?.title ?: activity.getString(R.string.nothing_playing)
        miniPlayerArtist.text = track?.artist ?: ""
        miniPlayPauseButton.text =
            activity.getString(if (isPlaying) R.string.pause else R.string.play)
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

    private class TrackAdapter(
        context: Context,
        items: MutableList<Track>
    ) : ArrayAdapter<Track>(context, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.audio_list_item, parent, false)
            val track = getItem(position)!!
            view.findViewById<TextView>(R.id.trackTitle).text = track.title
            view.findViewById<TextView>(R.id.trackArtist).text = track.artist
            return view
        }
    }

    companion object {
        const val PAGE_ID = "song_list"
    }
}
