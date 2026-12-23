package org.koitharu.kotatsu.browser

import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import org.koitharu.kotatsu.core.network.HostCooldown
import android.webkit.WebView
import android.webkit.WebViewClient

open class BrowserClient(
	private val callback: BrowserCallback,
) : WebViewClient() {

	/**
	 * https://stackoverflow.com/questions/57414530/illegalstateexception-reasonphrase-cant-be-empty-with-android-webview
	 */

	override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
		val url = BrowserRules.page(request.url.toString()) ?: return true
		if (request.isForMainFrame && HostCooldown.remaining(url.host) > 0L) {
			(callback as? BaseBrowserActivity)?.rateLimited(url.toString())
			return true
		}
		return false
	}

	override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
		super.onReceivedHttpError(view, request, response)
		if (!request.isForMainFrame || response.statusCode != 429) return
		val url = BrowserRules.page(request.url.toString()) ?: return
		val retry = response.responseHeaders?.entries?.firstOrNull { it.key.equals("Retry-After", true) }?.value
		HostCooldown.record(url.host, retry)
		(callback as? BaseBrowserActivity)?.rateLimited(url.toString())
	}

	override fun onPageFinished(webView: WebView, url: String) {
		super.onPageFinished(webView, url)
		callback.onLoadingStateChanged(isLoading = false)
	}

	override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
		super.onPageStarted(view, url, favicon)
		callback.onLoadingStateChanged(isLoading = true)
	}

	override fun onPageCommitVisible(view: WebView, url: String) {
		super.onPageCommitVisible(view, url)
		callback.onTitleChanged(view.title.orEmpty(), url)
	}

	override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
		super.doUpdateVisitedHistory(view, url, isReload)
		callback.onHistoryChanged()
	}
}
