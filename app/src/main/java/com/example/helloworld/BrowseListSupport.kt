package com.example.helloworld

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView

data class BrowseEntry(
    val name: String,
    val count: Int
)

class BrowseRowAdapter(context: Context) : ArrayAdapter<BrowseEntry>(context, 0, mutableListOf()) {

    fun submit(items: List<BrowseEntry>) {
        clear()
        addAll(items)
        notifyDataSetChanged()
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView
            ?: LayoutInflater.from(parent.context)
                .inflate(R.layout.browse_list_item, parent, false)
        val entry = getItem(position)!!
        view.findViewById<TextView>(R.id.browseTitle).text = entry.name
        view.findViewById<TextView>(R.id.browseSubtitle).text =
            parent.context.resources.getQuantityString(R.plurals.song_count, entry.count, entry.count)
        return view
    }
}
