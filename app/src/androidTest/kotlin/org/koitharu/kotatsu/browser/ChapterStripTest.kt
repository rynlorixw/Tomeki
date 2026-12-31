package org.koitharu.kotatsu.browser

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterStripTest {
    private val url = "https://toontop.io/titles/Example-story/Zz01234-chapter-14.1"

    @SuppressLint("SetJavaScriptEnabled")
    private fun document(extra: String = "", test: suspend (WebView) -> Unit) = runBlocking<Unit> {
        val ready = CompletableDeferred<Unit>()
        val html = """
            <body><header>Navigation</header>$extra
            <div id="images"><div><img width="480" height="800"
              src="data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='480' height='800'%3E%3C/svg%3E"></div>
            <div id="later"></div></div></body>
        """
        withContext(Dispatchers.Main) {
            val web = WebView(InstrumentationRegistry.getInstrumentation().targetContext)
            try {
                web.settings.javaScriptEnabled = true
                web.layout(0, 0, 720, 1080)
                web.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                        WebResourceResponse("text/html", "utf-8", html.byteInputStream())
                    override fun onPageFinished(view: WebView, url: String) { ready.complete(Unit) }
                }
                web.loadUrl(url)
                withTimeout(10000) {
                    ready.await()
                    test(web)
                }
            } finally {
                web.destroy()
            }
        }
    }

    private suspend fun WebView.checkScript(script: String, expected: String = "true") {
        val reply = CompletableDeferred<String>()
        evaluateJavascript(script) { reply.complete(it) }
        assertEquals(expected, reply.await())
    }

    @Test fun singlePageKeepsLazySiblingsAndRestoresControls() = document { web ->
        for (manual in listOf(false, true)) {
            web.checkScript(WebChapterScript.show(url, manual))
            web.checkScript("document.querySelector('header').offsetHeight === 0")
            web.checkScript("document.getElementById('later').textContent='second';document.getElementById('later').offsetWidth > 0")
            web.checkScript(WebChapterScript.hide(url))
            web.checkScript("document.querySelector('header').offsetHeight > 0")
            web.checkScript(WebChapterScript.resume(url))
            web.checkScript(WebChapterScript.close(url))
            web.checkScript("!document.querySelector('[data-tomeki-chapter-focus]')")
        }
    }

    @Test fun siteCheckRemainsVisible() = document("<div id='challenge-form'>Verify</div>") { web ->
        web.checkScript(WebChapterScript.show(url, manual = true), "false")
        web.checkScript("document.getElementById('challenge-form').offsetHeight > 0")
    }

    @Test fun waitForReaderTipsWithoutDismissingThem() = document(
        "<div role='dialog' aria-modal='true'><h2>Reader controls</h2>Tap the page to show or hide the reader controls.</div>"
    ) { web ->
        web.checkScript(WebChapterScript.show(url, manual = true), "\"tips\"")
        web.checkScript("document.querySelector('[role=dialog]').offsetHeight > 0")
        web.checkScript("document.querySelector('[role=dialog]').remove(); true")
        web.checkScript(WebChapterScript.show(url, manual = true))
    }
}
