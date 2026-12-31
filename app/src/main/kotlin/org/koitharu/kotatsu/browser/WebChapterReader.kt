package org.koitharu.kotatsu.browser

import android.annotation.SuppressLint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.isVisible
import org.koitharu.kotatsu.core.ui.util.SystemUiController
import org.koitharu.kotatsu.databinding.ActivityBrowserBinding

/** A reading strip in the existing tab for chapters that need their original document. */
@SuppressLint("ClickableViewAccessibility")
internal class WebChapterReader(
    private val binding: ActivityBrowserBinding,
    private val fullscreen: () -> Boolean,
    private val bars: () -> SystemUiController,
    private val onTouch: () -> Unit,
) {
    enum class Mode { OFF, READING, COMMENTS }

    var mode by mutableStateOf(Mode.OFF)
        private set
    private val web get() = binding.webView
    private var document: String? = null
    private var generation = 0
    private var switching = false
    private var afterTips: Runnable? = null
    private val accessibility = web.context.getSystemService(AccessibilityManager::class.java)

    init {
        // Observe gestures without consuming the WebView's scroll, zoom or accessibility events.
        val detector = GestureDetector(web.context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (mode == Mode.READING) showControls(!binding.browserControls.isVisible)
                return false
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (mode == Mode.READING && binding.browserControls.isVisible && e2.pointerCount == 1) {
                    showControls(false)
                }
                return false
            }
        })
        web.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onTouch()
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                afterTips?.let {
                    afterTips = null
                    web.postDelayed(it, 400)
                }
            }
            if (mode == Mode.READING) detector.onTouchEvent(event)
            false
        }
    }

    private fun showControls(visible: Boolean) {
        val show = visible || accessibility?.isTouchExplorationEnabled == true
        if (binding.browserControls.isVisible == show) return
        binding.browserControls.isVisible = show
        if (web.isAttachedToWindow) bars().setSystemUiVisible(show || !fullscreen())
    }

    fun onResume() {
        val url = document ?: return
        val request = generation
        web.evaluateJavascript(WebChapterScript.active(url)) { result ->
            if (generation == request && (result != "true" || web.url != url)) reset()
        }
    }

    fun reset() {
        generation++
        afterTips = null
        switching = false
        if (mode != Mode.OFF) showControls(true)
        mode = Mode.OFF
        document = null
    }

    fun tryOpen(url: String, manual: Boolean, allowed: () -> Boolean, unavailable: () -> Unit) {
        val request = ++generation
        afterTips = null
        fun valid() = generation == request && web.isAttachedToWindow && web.url == url &&
            mode == Mode.OFF && allowed()
        fun attempt(retries: Int) {
            if (!valid()) return
            web.evaluateJavascript(WebChapterScript.show(url, manual)) { result ->
                if (!valid()) {
                    if (result == "true" && generation == request && web.url == url) {
                        web.evaluateJavascript(WebChapterScript.close(url), null)
                    }
                    return@evaluateJavascript
                }
                if (result == "true") {
                    document = url
                    mode = Mode.READING
                } else if (result == "\"tips\"") {
                    // Recheck the same document after the user dismisses its tutorial.
                    afterTips = Runnable { attempt(2) }
                } else if (retries > 0 && web.scrollY == 0) {
                    web.postDelayed({ attempt(retries - 1) }, 600)
                } else if (manual) unavailable()
            }
        }
        // A cold chapter tab can finish navigation before its first image is decoded.
        val strip = BrowserRules.page(url)?.let(BrowserRules::usesChapterStrip) == true
        attempt(if (strip) 9 else if (manual) 1 else 2)
    }

    fun showComments() = change(Mode.COMMENTS)
    fun resume() = change(Mode.READING)
    fun close() = change(Mode.OFF)

    private fun change(next: Mode) {
        val url = document ?: return
        if (url != web.url) return reset()
        if (switching) return
        switching = true
        showControls(true)
        val request = ++generation
        val script = when (next) {
            Mode.COMMENTS -> WebChapterScript.hide(url)
            Mode.READING -> WebChapterScript.resume(url)
            Mode.OFF -> WebChapterScript.close(url)
        }
        web.evaluateJavascript(script) { result ->
            if (request != generation) return@evaluateJavascript
            switching = false
            if (result == "true" && next != Mode.OFF && web.url == url) mode = next else reset()
        }
    }
}
