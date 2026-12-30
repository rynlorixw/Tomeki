package org.koitharu.kotatsu.browser.cloudflare

import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import okio.Buffer
import org.koitharu.kotatsu.browser.BrowserRules
import org.koitharu.kotatsu.core.util.ext.MimeType
import org.koitharu.kotatsu.local.data.LocalStorageCache
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import kotlin.coroutines.resume

/** The browser sometimes receives the actual page, not an HTML verification form. */
internal object ReaderImage {
	private const val MAX_SIDE = 16384
	private const val MAX_PIXELS = 8_000_000
	private const val MAX_ENCODED = 8 * 1024 * 1024

	fun matches(url: String): Boolean {
		val page = BrowserRules.page(url) ?: return false
		return page.isHttps && page.port == 443 && page.host == "tb.ttfiles.site" &&
			page.fragment == null && page.encodedPath.endsWith(".webp", ignoreCase = true)
	}

	// Only the decoded, standalone image at the exact requested URL. Never copy from an
	// HTML document, follow a redirect, or make a second request. Preserve native resolution.
	private fun script(url: String) = """
		(function(expected) {
			if (location.href !== expected || document.contentType !== 'image/webp' ||
				document.images.length !== 1) return null;
			const img = document.images[0];
			if (!img.complete || img.currentSrc !== expected) return null;
			const w = img.naturalWidth, h = img.naturalHeight;
			if (w < 64 || h < 64 || w > $MAX_SIDE || h > $MAX_SIDE || w*h > $MAX_PIXELS) return null;
			const c = document.createElement('canvas');
			c.width = w;
			c.height = h;
			try {
				c.getContext('2d').drawImage(img, 0, 0);
				const data = c.toDataURL('image/webp', 1);
				return data.startsWith('data:image/webp;base64,') && data.length <= $MAX_ENCODED
					? data.slice(data.indexOf(',') + 1) : null;
			} finally { c.width = c.height = 0; }
		})(${JsonPrimitive(url)})
	"""

	suspend fun save(view: WebView, url: String, cache: LocalStorageCache): Boolean = runCatchingCancellable {
		if (!matches(url) || view.url != url) return@runCatchingCancellable false
		val raw = withTimeoutOrNull(3500) {
			suspendCancellableCoroutine<String?> { cont ->
				view.evaluateJavascript(script(url)) { if (cont.isActive) cont.resume(it) }
			}
		}
		if (view.url != url || raw == null || raw.length !in 4..MAX_ENCODED ||
			!raw.startsWith('"') || !raw.endsWith('"')) return@runCatchingCancellable false
		withContext(Dispatchers.IO) {
			val bytes = Base64.decode(raw.substring(1, raw.lastIndex), Base64.DEFAULT)
			val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
			BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
			if (bounds.outMimeType != "image/webp" || bounds.outWidth !in 64..MAX_SIDE ||
				bounds.outHeight !in 64..MAX_SIDE || bounds.outWidth.toLong() * bounds.outHeight > MAX_PIXELS
			) return@withContext false
			cache.set(url, Buffer().write(bytes), MimeType("image/webp"))
			true
		}
	}.getOrDefault(false)
}
