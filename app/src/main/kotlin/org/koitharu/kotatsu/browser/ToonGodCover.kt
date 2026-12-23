package org.koitharu.kotatsu.browser

import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.WebView
import coil3.disk.DiskCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.koitharu.kotatsu.core.util.ext.mangaCoverDiskCacheKey
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import kotlin.coroutines.resume

/** Only use the current series artwork. Never fall back to a recommendation or a title search. */
internal object ToonGodCover {
    fun matches(page: String, series: String): Boolean {
        val url = BrowserRules.page(page) ?: return false
        val book = BrowserRules.page(series) ?: return false
        return url.host.removePrefix("www.") == "toongod.org" && BrowserRules.detailsCandidate(url) &&
            book.host.removePrefix("www.") == "toongod.org" && book.isHttps && book.port == 443 &&
            url.encodedPath.trimEnd('/') == book.encodedPath.trimEnd('/')
    }

    fun imageUrl(page: String, value: String): String? {
        val base = BrowserRules.page(page) ?: return null
        val url = base.resolve(value.trim()) ?: return null
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            !(url.host == "toongod.org" || url.host.endsWith(".toongod.org"))) return null
        val path = url.encodedPath.lowercase()
        if ("placeholder" in path || "lazyload" in path || "no-image" in path ||
            !path.endsWithAnyImageExtension()) return null
        return url.toString()
    }

    private fun String.endsWithAnyImageExtension() =
        endsWith(".jpg") || endsWith(".jpeg") || endsWith(".webp") || endsWith(".png") || endsWith(".avif")

    // A same-origin image already displayed by WebView can seed Coil without another
    // network request. Cross-origin images still work through their ordinary URL.
    private const val SCRIPT = """
        (function(thumbnail) {
            const img = document.querySelector('.summary_image img, .summary-image img, .manga-cover img');
            const meta = document.querySelector('meta[property="og:image"], meta[name="twitter:image"]');
            const rendered = img && img.complete && img.naturalWidth >= 64 && img.naturalHeight >= 80;
            const src = rendered ? img.currentSrc : '';
            const urls = [src, img?.getAttribute('data-src'), img?.getAttribute('data-lazy-src'),
                img?.getAttribute('data-original'), img?.getAttribute('src'), meta?.content];
            let jpeg = '';
            if (thumbnail && rendered && img.naturalHeight > img.naturalWidth) {
                try {
                    const canvas = document.createElement('canvas');
                    const scale = Math.min(1, 480 / img.naturalWidth, 720 / img.naturalHeight);
                    canvas.width = Math.round(img.naturalWidth * scale);
                    canvas.height = Math.round(img.naturalHeight * scale);
                    canvas.getContext('2d').drawImage(img, 0, 0, canvas.width, canvas.height);
                    jpeg = canvas.toDataURL('image/jpeg', 0.9).split(',')[1];
                } catch (_) {}
            }
            return [location.href, jpeg.length <= 524288 ? jpeg : '',
                ...urls.map(u => u && u.length <= 4096 ? u : '')];
        })
    """

    private suspend fun read(view: WebView, page: String, thumbnail: Boolean): JSONArray? {
        if (view.url != page) return null
        val raw = withTimeoutOrNull(500) {
            suspendCancellableCoroutine<String?> { continuation ->
                view.evaluateJavascript("$SCRIPT($thumbnail)") { continuation.resume(it) }
            }
        } ?: return null
        if (view.url != page || raw.length > 560000) return null
        return runCatching { JSONArray(raw) }.getOrNull()?.takeIf { matches(page, it.optString(0)) }
    }

    suspend fun find(view: WebView, page: String): String? {
        val values = read(view, page, false) ?: return null
        return (2 until values.length()).firstNotNullOfOrNull { imageUrl(page, values.optString(it)) }
    }

    suspend fun cache(view: WebView, page: String, id: Long, disk: DiskCache) {
        val key = mangaCoverDiskCacheKey(id)
        runCatchingCancellable {
            if (withContext(Dispatchers.IO) { disk.openSnapshot(key)?.use { true } == true }) return@runCatchingCancellable
            val result = read(view, page, true) ?: return@runCatchingCancellable
            if (imageUrl(page, result.optString(2)) == null) return@runCatchingCancellable
            val encoded = result.optString(1).takeIf { it.isNotBlank() } ?: return@runCatchingCancellable
            withContext(Dispatchers.IO) {
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outMimeType != "image/jpeg" || bounds.outWidth !in 64..480 ||
                    bounds.outHeight !in 80..720) return@withContext
                val editor = disk.openEditor(key) ?: return@withContext
                try {
                    disk.fileSystem.write(editor.data) { write(bytes) }
                    editor.commit()
                } catch (e: Exception) {
                    runCatching { editor.abort() }
                    throw e
                }
            }
        }
    }
}
