package com.example.helloworld

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView

class TrackListAdapter(
    context: Context,
    private val subtitleFor: (Track) -> String = { it.artist }
) : ArrayAdapter<Track>(context, 0, mutableListOf()) {

    fun submit(items: List<Track>) {
        clear()
        addAll(items)
        notifyDataSetChanged()
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView
            ?: LayoutInflater.from(parent.context)
                .inflate(R.layout.audio_list_item, parent, false)
        val track = getItem(position)!!
        view.findViewById<TextView>(R.id.trackTitle).text = track.title
        view.findViewById<TextView>(R.id.trackArtist).text = subtitleFor(track)
        return view
    }
}
