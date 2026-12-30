package org.koitharu.kotatsu.browser.cloudflare

import android.content.Context
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koitharu.kotatsu.core.network.HostCooldown
import org.koitharu.kotatsu.core.network.OfflineMode
import org.koitharu.kotatsu.core.network.proxy.ProxyProvider
import org.koitharu.kotatsu.local.data.LocalStorageCache
import org.koitharu.kotatsu.local.data.PageCache
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** One ordinary browser image load at a time. No scripts, redirects or subresources during navigation. */
@Singleton
class ReaderImageClient @Inject constructor(
	@ApplicationContext private val context: Context,
	private val proxy: ProxyProvider,
	@PageCache private val cache: LocalStorageCache,
) {
	private val lock = Mutex()

	suspend fun load(url: String): File? {
		if (!ReaderImage.matches(url)) return null
		return lock.withLock {
			OfflineMode.requireOnline()
			HostCooldown.checkUrl(url)
			val saved = runCatchingCancellable {
				withContext(Dispatchers.Main.immediate) {
					proxy.applyWebViewConfig()
					val web = WebView(context)
					try {
						withTimeoutOrNull(12_000) { readImageDocument(web, url, cache) }
					} finally {
						web.stopLoading()
						web.destroy()
					}
				}
			}.getOrNull()
			HostCooldown.checkUrl(url)
			if (saved == true) cache[url] else null
		}
	}
}

internal suspend fun readImageDocument(
	web: WebView,
	url: String,
	cache: LocalStorageCache,
	client: ImageDocumentClient = ImageDocumentClient(url),
): Boolean {
	if (!ReaderImage.matches(url)) return false
	OfflineMode.configure(web.settings)
	web.settings.allowFileAccess = false
	web.settings.allowContentAccess = false
	web.settings.javaScriptEnabled = false
	web.webViewClient = client
	web.loadUrl(url)
	if (!client.ready.await() || web.url != url) return false
	// Only the local canvas read needs JavaScript, after navigation has finished.
	web.settings.blockNetworkLoads = true
	web.settings.javaScriptEnabled = true
	return ReaderImage.save(web, url, cache)
}

internal open class ImageDocumentClient(private val url: String) : WebViewClient() {
	val ready = CompletableDeferred<Boolean>()

	override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
		if (request.isForMainFrame) ready.complete(false)
		return true
	}

	override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
		if (request.isForMainFrame && request.url.toString() == url) return null
		return WebResourceResponse("text/plain", "utf-8", null)
	}

	override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
		if (request.isForMainFrame) ready.complete(false)
	}

	override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
		if (!request.isForMainFrame) return
		if (response.statusCode == 429) {
			val retry = response.responseHeaders?.entries?.firstOrNull { it.key.equals("Retry-After", true) }
			HostCooldown.record(request.url.host.orEmpty(), retry?.value)
		}
		ready.complete(false)
	}

	override fun onPageFinished(view: WebView, finished: String) {
		ready.complete(finished == url)
	}
}
