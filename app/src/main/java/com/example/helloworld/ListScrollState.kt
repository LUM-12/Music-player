package com.example.helloworld

import android.os.Bundle
import android.widget.AbsListView
import android.widget.ListView

/**
 * Tracks a ListView's scroll position and restores it once data is available.
 * This keeps scroll positions across page navigation (views stay alive) and
 * across rotation (state is saved in the page's bundle and reapplied after the
 * library is reloaded).
 */
class ListScrollState {

    private var position = 0
    private var offset = 0
    private var pendingRestore = false

    fun attach(listView: ListView) {
        listView.isSaveEnabled = false
        listView.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScroll(
                view: AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int
            ) {
                if (totalItemCount > 0) {
                    position = firstVisibleItem
                    offset = view?.getChildAt(0)?.top ?: 0
                }
            }

            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
        })
    }

    fun save(outState: Bundle) {
        outState.putInt(KEY_POSITION, position)
        outState.putInt(KEY_OFFSET, offset)
    }

    fun restore(state: Bundle?) {
        if (state == null || !state.containsKey(KEY_POSITION)) return
        position = state.getInt(KEY_POSITION, 0)
        offset = state.getInt(KEY_OFFSET, 0)
        pendingRestore = true
    }

    fun restorePending(listView: ListView) {
        if (!pendingRestore) return
        pendingRestore = false
        val targetPosition = position
        val targetOffset = offset
        listView.post {
            val count = listView.adapter?.count ?: 0
            if (count > 0) {
                listView.setSelectionFromTop(
                    targetPosition.coerceIn(0, count - 1),
                    targetOffset
                )
            }
        }
    }

    companion object {
        private const val KEY_POSITION = "scroll_position"
        private const val KEY_OFFSET = "scroll_offset"
    }
}
