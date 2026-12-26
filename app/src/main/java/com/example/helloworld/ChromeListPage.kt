package com.example.helloworld

import android.os.Bundle
import android.view.View
import android.widget.ListView

/**
 * Base for browse/list pages that include the shared mini player and tabs.
 */
abstract class ChromeListPage(
    activity: MainActivity,
    private val activeTab: MainTab
) : Page(activity) {

    private val scrollState = ListScrollState()
    private var lastTrack: Track? = null
    private var lastPlaying = false
    private var hasNowPlaying = false
    protected lateinit var chrome: BottomChrome
        private set

    protected fun setupChrome(view: View) {
        chrome = BottomChrome(activity, view, activeTab)
        chrome.bind()
        if (hasNowPlaying) {
            chrome.updateNowPlaying(lastTrack, lastPlaying)
        }
    }

    protected fun setupList(listView: ListView) {
        scrollState.attach(listView)
    }

    protected fun applyRestoredScroll(listView: ListView) {
        scrollState.restorePending(listView)
    }

    override fun updateNowPlaying(track: Track?, isPlaying: Boolean) {
        lastTrack = track
        lastPlaying = isPlaying
        hasNowPlaying = true
        if (::chrome.isInitialized) {
            chrome.updateNowPlaying(track, isPlaying)
        }
    }

    override fun saveState(outState: Bundle) {
        scrollState.save(outState)
    }

    override fun restoreState(state: Bundle?) {
        scrollState.restore(state)
    }
}
