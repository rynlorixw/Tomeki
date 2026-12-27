package org.koitharu.kotatsu.browser

import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.internal.platform.PlatformRegistry
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class BrowserAdFilterTest {
    @Before fun initializeDomainList() {
        // HiltTestApplication replaces BaseApp, which normally sets this for OkHttp.
        PlatformRegistry.applicationContext = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    }

    private val callbacks = object : BrowserCallback {
        override fun onHistoryChanged() = Unit
        override fun onLoadingStateChanged(isLoading: Boolean) = Unit
        override fun onTitleChanged(title: CharSequence, subtitle: CharSequence?) = Unit
    }

    @Test fun browserAndSettingsShareOneSwitchAndRespectEarlierChoices() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "ad-filter-test-" + System.nanoTime()
        val files = mutableSetOf<String>()
        val context = object : android.content.ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                files.add(prefix + name)
                return app.getSharedPreferences(prefix + name, mode)
            }
        }
        try {
            assertEquals(true, BrowserAdFilter.isEnabled(context))
            context.getSharedPreferences("smart_browser", 0).edit().putBoolean("ads", false).apply()
            assertEquals(false, BrowserAdFilter.isEnabled(context))
            val settings = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
            val key = org.koitharu.kotatsu.core.prefs.AppSettings.KEY_ADBLOCK
            BrowserAdFilter.setEnabled(context, true)
            assertEquals(true, settings.getBoolean(key, false))
            settings.edit().putBoolean(key, false).apply()
            assertEquals(false, BrowserAdFilter.isEnabled(context))
        } finally {
            files.forEach { app.deleteSharedPreferences(it) }
        }
    }

    @Test fun distinguishesSitesWithMultiPartPublicSuffixes() {
        val page = "https://images.reader.co.uk/chapter"
        assertEquals(false, BrowserRules.unsolicitedNavigation(page, "https://books.reader.co.uk/"))
        assertEquals(true, BrowserRules.unsolicitedNavigation(page, "https://other.co.uk/"))
    }

    @Test fun rejectsAnUnsolicitedRedirectButAllowsChapterNavigation() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val filter = BrowserAdFilter()
        val ready = CompletableDeferred<Unit>()
        val popupBlocked = CompletableDeferred<String>()
        val rejected = CompletableDeferred<Boolean>()
        val next = CompletableDeferred<String>()
        val start = "https://reader.example.org/series/"
        val chapter = start + "chapter-1"
        val web = withContext(Dispatchers.Main) {
            WebView(context).apply {
                settings.javaScriptEnabled = true
                webChromeClient = WebChromeClient()
                filter.configure(this, true)
                webViewClient = object : FilteredBrowserClient(callbacks, filter) {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                        WebResourceResponse("text/html", "utf-8", "<body>Sample</body>".byteInputStream())

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val blocked = super.shouldOverrideUrlLoading(view, request)
                        if (request.url.host == "other.example.com") rejected.complete(blocked)
                        return blocked
                    }

                    override fun onPageFinished(webView: WebView, url: String) {
                        super.onPageFinished(webView, url)
                        if (url == start) ready.complete(Unit) else next.complete(url)
                    }
                }
                loadUrl(start)
            }
        }
        try {
            withTimeout(15000) { ready.await() }
            withContext(Dispatchers.Main) {
                web.evaluateJavascript("window.open('/popup', '_blank') === null") { popupBlocked.complete(it) }
            }
            assertEquals("true", withTimeout(5000) { popupBlocked.await() })
            withContext(Dispatchers.Main) {
                web.evaluateJavascript("location.assign('https://other.example.com/promo')", null)
            }
            assertEquals(true, withTimeout(5000) { rejected.await() })
            withContext(Dispatchers.Main) {
                assertEquals(start, web.url)
                web.evaluateJavascript("location.assign('chapter-1')", null)
            }
            assertEquals(chapter, withTimeout(5000) { next.await() })
        } finally {
            withContext(Dispatchers.Main) { web.destroy() }
        }
    }

    @Test fun filtersAdsBeforeReaderInspectionAndRespectsTheToggle() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val web = withContext(Dispatchers.Main) {
            WebView(context).apply {
                settings.javaScriptEnabled = true
                webChromeClient = WebChromeClient()
            }
        }
        val filter = BrowserAdFilter()
        try {
            for (enabled in listOf(true, false, true)) {
                val ready = CompletableDeferred<Unit>()
                val result = CompletableDeferred<String>()
                val page = "https://reader.example.org/chapter/" + System.nanoTime()
                withContext(Dispatchers.Main) {
                    filter.configure(web, enabled)
                    web.webViewClient = object : FilteredBrowserClient(callbacks, filter) {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                            super.shouldInterceptRequest(view, request)?.let { return it }
                            // Serve every request here. No live site, DNS or personal data.
                            if (!request.isForMainFrame) {
                                return WebResourceResponse("application/javascript", "utf-8",
                                    "window.adFetched=true;".byteInputStream())
                            }
                            val body = """
                                <!doctype html><body class="ad-modal-open" style="overflow:hidden">
                                <div id="shield" style="position:fixed;inset:0"><div class="ad-overlay">Promotion</div></div>
                                <div class="reader">Chapter</div><div id="comments">Comments</div>
                                <div role="dialog" id="challenge-form">Verify</div>
                                <script src="/assets/ads.min.js"></script>
                            """
                            return WebResourceResponse("text/html", "utf-8", body.byteInputStream())
                        }
                        override fun onPageFinished(webView: WebView, url: String) {
                            super.onPageFinished(webView, url)
                            if (url == page) ready.complete(Unit)
                        }
                    }
                    web.loadUrl(page)
                }
                withTimeout(15000) { ready.await() }
                withContext(Dispatchers.Main) {
                    assertEquals(enabled, web.settings.supportMultipleWindows())
                    web.evaluateJavascript("""
                        (() => {
                          const late = document.createElement('div');
                          late.className = 'sticky-ads';
                          document.body.appendChild(late);
                          const popup = document.createElement('aside');
                          popup.className = 'ad-modal';
                          document.body.appendChild(popup);
                          const hidden = q => getComputedStyle(document.querySelector(q)).display === 'none';
                          const shield = getComputedStyle(document.querySelector('#shield'));
                          return [shield.pointerEvents === 'none',getComputedStyle(document.body).overflowY === 'auto',
                              hidden('.ad-overlay'),hidden('.sticky-ads'),hidden('.ad-modal'),!!window.adFetched,
                              hidden('.reader'),hidden('#comments'),hidden('#challenge-form')];
                        })()
                    """) { result.complete(it) }
                }
                val expected = if (enabled) "[true,true,true,true,true,false,false,false,false]" else "[false,false,false,false,false,true,false,false,false]"
                assertEquals(expected, withTimeout(5000) { result.await() })
            }
        } finally {
            withContext(Dispatchers.Main) { web.destroy() }
        }
    }
}
