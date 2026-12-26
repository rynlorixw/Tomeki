package org.koitharu.kotatsu.browser

import android.graphics.Bitmap
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import com.google.android.material.snackbar.Snackbar
import org.koitharu.kotatsu.R
import java.io.ByteArrayInputStream

/** Jump to the discussion once, leaving subsequent browsing and scrolling to the reader. */
internal class ChapterCommentsClient(
    activity: BrowserActivity,
    private val blockAds: Boolean,
) : BrowserClient(activity) {
    private val mainFrame = MainFrameFailure()
    private var pending = true
    private var document = 0

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (super.shouldOverrideUrlLoading(view, request)) return true
        if (blockAds && BrowserRules.blocked(request.url.host.orEmpty())) return true
        if (request.isForMainFrame && request.hasGesture()) pending = false
        return false
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (!blockAds || request.isForMainFrame || !BrowserRules.blocked(request.url.host.orEmpty())) return null
        return WebResourceResponse("text/plain", "utf-8", 204, "No Content",
            emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        document++
        mainFrame.started(url)
        super.onPageStarted(view, url, favicon)
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) mainFrame.record(request.url.toString(), R.string.page_not_loaded)
        super.onReceivedError(view, request, error)
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        if (request.isForMainFrame) {
            // BrowserClient already presents the rate-limit dialog for HTTP 429.
            mainFrame.record(request.url.toString(), if (response.statusCode == 429) 0 else R.string.page_not_loaded)
        }
        super.onReceivedHttpError(view, request, response)
    }

    override fun onPageFinished(webView: WebView, url: String) {
        super.onPageFinished(webView, url)
        if (webView.url != url || BrowserRules.page(url) == null) return
        mainFrame.finish(url)?.let { error ->
            if (error != 0) Snackbar.make(webView, error, Snackbar.LENGTH_LONG).show()
            return
        }
        if (!pending) return
        pending = false
        findComments(webView, url, document, retries = 10)
    }

    private fun findComments(view: WebView, url: String, page: Int, retries: Int) {
        fun active() = page == document && view.isAttachedToWindow && !mainFrame.failed &&
            view.url == url && view.scrollY == 0

        if (!active()) return
        view.evaluateJavascript(FIND_COMMENTS) { result ->
            if (result == "true" || !active()) return@evaluateJavascript
            if (retries > 0) {
                view.postDelayed({ findComments(view, url, page, retries - 1) }, 500L)
            } else {
                Snackbar.make(view, R.string.tmk_comments_not_found, Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private companion object {
        const val FIND_COMMENTS = """
            (function() {
                if (window.scrollY > 0) return true;
                const visible = el => el.getClientRects().length && getComputedStyle(el).visibility === 'visible';
                const sections = document.querySelectorAll(
                    '#comments, #wpdcom, .wpdiscuz, #disqus_thread, .comments-area, #chapter-comments, ' +
                    '.chapter-comments, #comment-section, .comment-section, .comments-section, #respond'
                );
                const label = /^(?:\d+\s+)?(?:chapter\s+)?comments?(?:\s*[:(]?\s*\d+\)?)?$/i;
                const target = Array.from(sections).find(visible) ||
                    Array.from(document.querySelectorAll('h1,h2,h3,h4,h5,h6,[role="heading"]'))
                        .find(el => label.test(el.textContent.trim()) && visible(el));
                if (!target) return false;
                target.scrollIntoView({block: 'start', behavior: 'instant'});
                return true;
            })()
        """
    }
}
