package org.koitharu.kotatsu.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.browser.cloudflare.ImageDocumentClient
import org.koitharu.kotatsu.browser.cloudflare.ReaderImage
import org.koitharu.kotatsu.browser.cloudflare.readImageDocument
import org.koitharu.kotatsu.local.data.CacheDir
import org.koitharu.kotatsu.local.data.LocalStorageCache
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class ReaderImageTest {
	@Test fun standaloneWebpReturnsToReaderWithoutSecondDownload() = checkImage(html = false)
	@Test fun htmlWithAnImageDoesNotBecomeAReaderPage() = checkImage(html = true)

	@Test fun nextPageCanLoadAsAnImageWithoutAVerificationWindow() = checkImage(html = false, direct = true)
	@Test fun directLoadRejectsAnHtmlCheck() = checkImage(html = true, direct = true)

	private fun checkImage(html: Boolean, direct: Boolean = false) = runBlocking<Unit> {
		val context = InstrumentationRegistry.getInstrumentation().targetContext
		val cache = LocalStorageCache(context, CacheDir.PAGES, 32L shl 20, 8L shl 20)
		val url = "https://tb.ttfiles.site/test/${UUID.randomUUID()}.webp?page=2"
		val image = ByteArrayOutputStream().apply {
			val bitmap = Bitmap.createBitmap(720, 5120, Bitmap.Config.ARGB_8888)
			bitmap.eraseColor(0xff23679a.toInt())
			@Suppress("DEPRECATION")
			check(bitmap.compress(Bitmap.CompressFormat.WEBP, 95, this))
			bitmap.recycle()
		}.toByteArray()
		if (direct) {
			withContext(Dispatchers.Main) {
				val web = WebView(context)
				try {
					val client = object : ImageDocumentClient(url) {
						override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
							return super.shouldInterceptRequest(view, request) ?: if (html) {
								WebResourceResponse("text/html", "utf-8", "<p>Check required</p>".byteInputStream())
							} else WebResourceResponse("image/webp", null, image.inputStream())
						}
					}
					assertEquals(!html, withTimeout(15000) { readImageDocument(web, url, cache, client) })
					assertEquals(!html, cache[url] != null)
				} finally {
					web.destroy()
				}
			}
			return@runBlocking
		}
		val ready = CompletableDeferred<Unit>()
		val downloads = AtomicInteger()
		val web = withContext(Dispatchers.Main) {
			WebView(context).apply {
				settings.javaScriptEnabled = true
				webViewClient = object : WebViewClient() {
					override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
						if (html && request.isForMainFrame) {
							return WebResourceResponse("text/html", "utf-8", "<img src='/inside.webp'>".byteInputStream())
						}
						if (request.url.encodedPath?.endsWith(".webp") == true) downloads.incrementAndGet()
						return WebResourceResponse("image/webp", null, image.inputStream())
					}
					override fun onPageFinished(view: WebView, url: String) { ready.complete(Unit) }
				}
				loadUrl(url)
			}
		}
		try {
			withTimeout(15000) { ready.await() }
			withContext(Dispatchers.Main) {
				assertFalse(ReaderImage.save(web, url.dropLast(1) + "3", cache))
				assertEquals(!html, ReaderImage.save(web, url, cache))
			}
			assertNull(cache[url.dropLast(1) + "3"])
			if (html) {
				assertNull(cache[url])
			} else {
				val result = BitmapFactory.decodeFile(requireNotNull(cache[url]).path)
				assertEquals(720, result.width)
				assertEquals(5120, result.height)
				assertEquals(1, downloads.get())
				result.recycle()
			}
		} finally {
			withContext(Dispatchers.Main) { web.destroy() }
		}
	}
}
