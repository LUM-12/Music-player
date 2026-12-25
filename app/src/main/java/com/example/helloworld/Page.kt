package com.example.helloworld

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup

/**
 * A screen hosted inside [MainActivity]. Pages own their view hierarchy and
 * receive callbacks when they become visible or hidden.
 */
abstract class Page(val activity: MainActivity) {

    abstract val id: String

    abstract fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup
    ): View

    open fun onViewCreated(view: View) {}

    open fun onShown() {}

    open fun onHidden() {}
}

/**
 * Keeps all registered pages inflated in a container and switches between them
 * by toggling visibility. Retaining the views keeps per-page state such as the
 * song list scroll position intact when navigating between pages.
 */
class PageManager(
    private val container: ViewGroup,
    pages: List<Page>
) {
    private val pagesById = pages.associateBy { it.id }
    private val views = mutableMapOf<String, View>()
    private val backStack = ArrayDeque<String>()

    var currentPageId: String? = null
        private set

    var onPageChanged: ((String) -> Unit)? = null

    init {
        val inflater = LayoutInflater.from(container.context)
        for (page in pages) {
            val view = page.onCreateView(inflater, container)
            view.visibility = View.GONE
            container.addView(view)
            views[page.id] = view
            page.onViewCreated(view)
        }
    }

    fun show(pageId: String, addToBackStack: Boolean = false) {
        val target = requireNotNull(pagesById[pageId]) { "Unknown page: $pageId" }
        val current = currentPageId
        if (current == pageId) return
        if (current != null) {
            if (addToBackStack) backStack.addLast(current)
            pagesById.getValue(current).onHidden()
            views.getValue(current).visibility = View.GONE
        }
        currentPageId = pageId
        views.getValue(pageId).visibility = View.VISIBLE
        target.onShown()
        onPageChanged?.invoke(pageId)
    }

    fun navigateTo(pageId: String) {
        show(pageId, addToBackStack = true)
    }

    fun canGoBack(): Boolean = backStack.isNotEmpty()

    fun goBack(): Boolean {
        val previous = backStack.removeLastOrNull() ?: return false
        show(previous, addToBackStack = false)
        return true
    }

    fun saveState(outState: Bundle) {
        outState.putString(KEY_CURRENT_PAGE, currentPageId)
        outState.putStringArrayList(KEY_BACK_STACK, ArrayList(backStack))
    }

    fun restoreState(state: Bundle) {
        val savedCurrent = state.getString(KEY_CURRENT_PAGE)
        val savedStack = state.getStringArrayList(KEY_BACK_STACK)
        backStack.clear()
        if (savedStack != null) {
            for (pageId in savedStack) {
                if (pageId in pagesById && pageId != savedCurrent) {
                    backStack.addLast(pageId)
                }
            }
        }
        val target = savedCurrent?.takeIf { it in pagesById } ?: pagesById.keys.first()
        show(target, addToBackStack = false)
    }

    companion object {
        private const val KEY_CURRENT_PAGE = "current_page"
        private const val KEY_BACK_STACK = "back_stack"
    }
}
