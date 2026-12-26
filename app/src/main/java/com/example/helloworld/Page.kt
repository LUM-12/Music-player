package com.example.helloworld

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.widget.FrameLayout

/**
 * Single place to tune page transition timing and appearance.
 */
object PageAnimationConfig {
    const val OPEN_DURATION_MS = 350L
    const val CLOSE_DURATION_MS = 300L
    const val DIMMED_ALPHA = 0.75f
}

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

    open fun onDestroy() {}

    open fun saveState(outState: Bundle) {}

    open fun restoreState(state: Bundle?) {}

    open fun onLibraryChanged(tracks: List<Track>) {}

    open fun updateNowPlaying(track: Track?, isPlaying: Boolean) {}
}

/**
 * Keeps all registered pages inflated in a container and switches between them
 * by toggling visibility. Retaining the views keeps per-page state such as the
 * song list scroll position intact when navigating between pages.
 *
 * Forward navigation slides the new page up from the bottom with a fade while
 * dimming the previous page; going back reverses that motion. Animations use
 * framework animators and are skipped when the system disables animations or
 * when a page is restored without navigation (for example after rotation).
 */
class PageManager(
    private val container: ViewGroup,
    initialPages: List<Page>,
    private val pageFactory: ((String) -> Page?)? = null
) {
    private val pagesById = LinkedHashMap<String, Page>()
    private val views = mutableMapOf<String, View>()
    private val backStack = ArrayDeque<String>()
    private val inflater = LayoutInflater.from(container.context)

    private var transitionAnimator: ValueAnimator? = null
    private var touchBlocker: View? = null

    var currentPageId: String? = null
        private set

    var onPageChanged: ((String) -> Unit)? = null

    init {
        for (page in initialPages) {
            registerPage(page)
        }
    }

    private fun registerPage(page: Page) {
        val view = page.onCreateView(inflater, container)
        view.visibility = View.GONE
        container.addView(view)
        pagesById[page.id] = page
        views[page.id] = view
        page.onViewCreated(view)
    }

    private fun resolvePage(pageId: String): Page? {
        pagesById[pageId]?.let { return it }
        val created = pageFactory?.invoke(pageId) ?: return null
        registerPage(created)
        return created
    }

    fun allPages(): List<Page> = pagesById.values.toList()

    fun show(pageId: String, addToBackStack: Boolean = false) {
        switchTo(pageId, addToBackStack = addToBackStack, forward = true, animate = false)
    }

    fun navigateTo(pageId: String) {
        switchTo(pageId, addToBackStack = true, forward = true, animate = true)
    }

    fun switchTab(pageId: String, tabBackStack: List<String>) {
        resolvePage(pageId) ?: throw IllegalArgumentException("Unknown page: $pageId")
        if (currentPageId == pageId) {
            replaceBackStack(tabBackStack, pageId)
            onPageChanged?.invoke(pageId)
            return
        }
        replaceBackStack(tabBackStack, pageId)
        switchTo(pageId, addToBackStack = false, forward = true, animate = true)
    }

    private fun replaceBackStack(tabBackStack: List<String>, targetId: String) {
        backStack.clear()
        for (pageId in tabBackStack) {
            if (pageId != targetId && resolvePage(pageId) != null) {
                backStack.addLast(pageId)
            }
        }
    }

    fun canGoBack(): Boolean = backStack.isNotEmpty()

    fun goBack(): Boolean {
        val previous = backStack.removeLastOrNull() ?: return false
        switchTo(previous, addToBackStack = false, forward = false, animate = true)
        return true
    }

    fun saveState(outState: Bundle) {
        outState.putString(KEY_CURRENT_PAGE, currentPageId)
        outState.putStringArrayList(KEY_BACK_STACK, ArrayList(backStack))
        val pageStates = Bundle()
        for ((pageId, page) in pagesById) {
            val pageState = Bundle()
            page.saveState(pageState)
            pageStates.putBundle(pageId, pageState)
        }
        outState.putBundle(KEY_PAGE_STATES, pageStates)
    }

    fun restoreState(state: Bundle) {
        val savedCurrent = state.getString(KEY_CURRENT_PAGE)
        val savedStack = state.getStringArrayList(KEY_BACK_STACK)
        val savedPageStates = state.getBundle(KEY_PAGE_STATES)
        if (savedPageStates != null) {
            for (pageId in savedPageStates.keySet()) {
                val page = resolvePage(pageId) ?: continue
                page.restoreState(savedPageStates.getBundle(pageId))
            }
        }
        backStack.clear()
        if (savedStack != null) {
            for (pageId in savedStack) {
                if (pageId != savedCurrent && resolvePage(pageId) != null) {
                    backStack.addLast(pageId)
                }
            }
        }
        val target = savedCurrent?.takeIf { resolvePage(it) != null }
            ?: pagesById.keys.first()
        // Never animate when restoring state (rotation or saved instance).
        show(target, addToBackStack = false)
    }

    fun dispose() {
        cancelTransition(removeBlocker = true)
        for (page in pagesById.values.toList()) {
            page.onDestroy()
        }
    }

    private fun switchTo(
        pageId: String,
        addToBackStack: Boolean,
        forward: Boolean,
        animate: Boolean
    ) {
        val target = requireNotNull(resolvePage(pageId)) { "Unknown page: $pageId" }
        val current = currentPageId
        if (current == pageId) return

        if (current == null) {
            cancelTransition(removeBlocker = true)
            views.getValue(pageId).apply {
                visibility = View.VISIBLE
                alpha = 1f
                translationY = 0f
            }
            currentPageId = pageId
            target.onShown()
            onPageChanged?.invoke(pageId)
            return
        }

        if (addToBackStack) backStack.addLast(current)
        val fromPage = pagesById.getValue(current)
        val fromView = views.getValue(current)
        val toView = views.getValue(pageId)

        if (animate && areAnimationsEnabled()) {
            startTransition(fromView, toView, forward)
        } else {
            snapTransition(fromView, toView, forward)
        }
        fromPage.onHidden()
        currentPageId = pageId
        target.onShown()
        onPageChanged?.invoke(pageId)
    }

    private fun snapTransition(fromView: View, toView: View, forward: Boolean) {
        cancelTransition(removeBlocker = true)
        if (forward) {
            toView.bringToFront()
        } else {
            fromView.bringToFront()
        }
        fromView.visibility = View.GONE
        fromView.alpha = 1f
        fromView.translationY = 0f
        toView.visibility = View.VISIBLE
        toView.alpha = 1f
        toView.translationY = 0f
    }

    private fun startTransition(fromView: View, toView: View, forward: Boolean) {
        // A new navigation can arrive mid-animation (rapid taps/back). Stop the
        // current animator but keep the visual values so the next animation
        // continues smoothly from where the pages currently are.
        cancelTransition(removeBlocker = false)

        if (forward) {
            toView.bringToFront()
        } else {
            fromView.bringToFront()
        }

        val height = (if (container.height > 0) {
            container.height
        } else {
            container.resources.displayMetrics.heightPixels
        }).toFloat()

        // Prepare fully hidden pages at their off-screen starting position.
        if (toView.visibility != View.VISIBLE) {
            if (forward) {
                toView.alpha = 0f
                toView.translationY = height
            } else {
                toView.alpha = PageAnimationConfig.DIMMED_ALPHA
                toView.translationY = 0f
            }
        }
        fromView.visibility = View.VISIBLE
        toView.visibility = View.VISIBLE

        val fromStartY = fromView.translationY
        val fromStartAlpha = fromView.alpha
        val toStartY = toView.translationY
        val toStartAlpha = toView.alpha

        val fromEndY = if (forward) 0f else height
        val fromEndAlpha = if (forward) PageAnimationConfig.DIMMED_ALPHA else 0f
        val toEndY = 0f
        val toEndAlpha = 1f

        // Swallow touches for the duration of the transition so the page that
        // is leaving or arriving cannot be interacted with mid-flight.
        ensureTouchBlocker()

        val duration = if (forward) {
            PageAnimationConfig.OPEN_DURATION_MS
        } else {
            PageAnimationConfig.CLOSE_DURATION_MS
        }
        val interpolator: Interpolator = if (forward) {
            DecelerateInterpolator()
        } else {
            AccelerateInterpolator()
        }

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            this.interpolator = interpolator
            addUpdateListener { animation ->
                val fraction = animation.animatedValue as Float
                fromView.translationY = lerp(fromStartY, fromEndY, fraction)
                fromView.alpha = lerp(fromStartAlpha, fromEndAlpha, fraction)
                toView.translationY = lerp(toStartY, toEndY, fraction)
                toView.alpha = lerp(toStartAlpha, toEndAlpha, fraction)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (transitionAnimator === animation) {
                        transitionAnimator = null
                        finishTransition(fromView, toView)
                    }
                }
            })
        }
        transitionAnimator = animator
        animator.start()
    }

    private fun finishTransition(fromView: View, toView: View) {
        fromView.visibility = View.GONE
        fromView.alpha = 1f
        fromView.translationY = 0f
        toView.visibility = View.VISIBLE
        toView.alpha = 1f
        toView.translationY = 0f
        removeTouchBlocker()
    }

    private fun cancelTransition(removeBlocker: Boolean) {
        val animator = transitionAnimator
        transitionAnimator = null
        animator?.cancel()
        if (removeBlocker) {
            removeTouchBlocker()
        }
    }

    private fun ensureTouchBlocker() {
        val existing = touchBlocker
        if (existing != null) {
            existing.bringToFront()
            return
        }
        val blocker = View(container.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            isClickable = true
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        container.addView(blocker)
        touchBlocker = blocker
    }

    private fun removeTouchBlocker() {
        touchBlocker?.let { container.removeView(it) }
        touchBlocker = null
    }

    private fun areAnimationsEnabled(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            val scale = Settings.Global.getFloat(
                container.context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale > 0f
        }
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction

    companion object {
        private const val KEY_CURRENT_PAGE = "current_page"
        private const val KEY_BACK_STACK = "back_stack"
        private const val KEY_PAGE_STATES = "page_states"
    }
}
