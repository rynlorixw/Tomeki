package org.koitharu.kotatsu.core.parser.rust

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Headers
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.parsers.exception.NotFoundException
import org.koitharu.kotatsu.core.network.HostCooldown
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.io.IOException

object KurohaRustBridge {

	private val json = Json {
		ignoreUnknownKeys = true
		isLenient = true
		coerceInputValues = true
		encodeDefaults = true
	}

	@Volatile
	var isLoaded: Boolean = false
		private set

	@Volatile
	var loadError: String? = null
		private set

	init {
		try {
			System.loadLibrary("kuroha_sources")
			isLoaded = true
		} catch (e: UnsatisfiedLinkError) {
			isLoaded = false
			loadError = e.message ?: "Native library libkuroha_sources.so not found"
		}
	}

	private fun requireLoaded() {
		if (!isLoaded) {
			throw IOException("Tomeki Rust engine unavailable: ${loadError ?: "library not loaded"}")
		}
	}

	@JvmStatic
	private external fun nativeLoadSignedIndex(
		signedJson: String,
		publicKeyB64: String,
		timeoutSecs: Long,
	): String

	@JvmStatic
	private external fun nativeClearIndex()

	@JvmStatic
	private external fun nativeInjectCookies(
		host: String,
		cookieHeader: String,
		userAgent: String,
	)

	@JvmStatic
	private external fun nativePopular(sourceId: String, page: Int): String

	@JvmStatic
	private external fun nativeSearch(
		sourceId: String,
		query: String,
		page: Int,
		filtersJson: String,
	): String

	@JvmStatic
	private external fun nativeDetails(sourceId: String, url: String): String

	@JvmStatic
	private external fun nativeChapters(sourceId: String, url: String): String

	@JvmStatic
	private external fun nativePages(sourceId: String, url: String): String

	@JvmStatic
	@Throws(IOException::class)
	private external fun nativeFetchImage(sourceId: String, pageJson: String): ByteArray

	fun loadSignedIndex(
		signedJson: String,
		publicKeyB64: String,
		timeoutSecs: Long = 30L,
	): List<RustSourceSummary> {
		requireLoaded()
		val raw = nativeLoadSignedIndex(signedJson, publicKeyB64, timeoutSecs)
		return decodeEnvelope(raw, source = null, headers = Headers.EMPTY, fallbackUrl = "")
	}

	fun clearIndex() {
		if (isLoaded) {
			nativeClearIndex()
		}
	}

	fun injectCookies(host: String, cookieHeader: String, userAgent: String) {
		if (isLoaded && host.isNotBlank() && cookieHeader.isNotBlank()) {
			nativeInjectCookies(host, cookieHeader, userAgent)
		}
	}

	fun popular(
		source: MangaSource,
		sourceId: String,
		page: Int,
		headers: Headers,
		fallbackUrl: String = "",
	): List<RustManga> {
		org.koitharu.kotatsu.core.network.OfflineMode.requireOnline()
		requireLoaded()
		HostCooldown.checkUrl(fallbackUrl)
		val raw = nativePopular(sourceId, page.coerceAtLeast(1))
		return decodeEnvelope(raw, source, headers, fallbackUrl)
	}

	fun search(
		source: MangaSource,
		sourceId: String,
		query: String,
		page: Int,
		filters: RustSearchFilters,
		headers: Headers,
		fallbackUrl: String = "",
	): List<RustManga> {
		org.koitharu.kotatsu.core.network.OfflineMode.requireOnline()
		requireLoaded()
		val filtersJson = json.encodeToString(filters)
		HostCooldown.checkUrl(fallbackUrl)
		val raw = nativeSearch(sourceId, query, page.coerceAtLeast(1), filtersJson)
		return decodeEnvelope(raw, source, headers, fallbackUrl)
	}

	fun details(
		source: MangaSource,
		sourceId: String,
		url: String,
		headers: Headers,
		fallbackUrl: String = url,
	): RustManga {
		org.koitharu.kotatsu.core.network.OfflineMode.requireOnline()
		requireLoaded()
		HostCooldown.checkUrl(url)
		if (url != fallbackUrl) HostCooldown.checkUrl(fallbackUrl)
		val raw = nativeDetails(sourceId, url)
		return decodeEnvelope(raw, source, headers, fallbackUrl)
	}

	fun chapters(
		source: MangaSource,
		sourceId: String,
		url: String,
		headers: Headers,
		fallbackUrl: String = url,
	): List<RustChapter> {
		org.koitharu.kotatsu.core.network.OfflineMode.requireOnline()
		requireLoaded()
		HostCooldown.checkUrl(url)
		if (url != fallbackUrl) HostCooldown.checkUrl(fallbackUrl)
		val raw = nativeChapters(sourceId, url)
		return decodeEnvelope(raw, source, headers, fallbackUrl)
	}

	fun pages(
		source: MangaSource,
		sourceId: String,
		url: String,
		headers: Headers,
		fallbackUrl: String = url,
	): List<RustPage> {
		org.koitharu.kotatsu.core.network.OfflineMode.requireOnline()
		requireLoaded()
		HostCooldown.checkUrl(url)
		if (url != fallbackUrl) HostCooldown.checkUrl(fallbackUrl)
		val raw = nativePages(sourceId, url)
		return decodeEnvelope(raw, source, headers, fallbackUrl)
	}

	fun fetchImage(
		source: MangaSource,
		sourceId: String,
		page: RustPage,
		headers: Headers,
	): ByteArray {
		org.koitharu.kotatsu.core.network.OfflineMode.requireOnline()
		requireLoaded()
		HostCooldown.checkUrl(page.imageUrl)
		val pageJson = json.encodeToString(page)
		return try {
			nativeFetchImage(sourceId, pageJson)
		} catch (e: IOException) {
			val msg = e.message.orEmpty()
			if (msg.startsWith("CLOUDFLARE|")) {
				val parts = msg.split('|', limit = 3)
				val url = parts.getOrNull(1).orEmpty().ifEmpty { page.imageUrl }
				throw CloudFlareProtectedException(url, source, headers)
			}
			if (msg.startsWith("HTTP|")) {
				val parts = msg.split('|', limit = 4)
				val status = parts.getOrNull(1)?.toIntOrNull() ?: 500
				val url = parts.getOrNull(2).orEmpty().ifEmpty { page.imageUrl }
				if (status == 404 || status == 410) {
					throw NotFoundException("HTTP $status", url)
				}
				if (status == 429) {
					throw HostCooldown.nativeLimit(url, parts.getOrNull(3))
				}
			}
			throw e
		}
	}

	private inline fun <reified T> decodeEnvelope(
		raw: String,
		source: MangaSource?,
		headers: Headers,
		fallbackUrl: String,
	): T {
		val env = json.decodeFromString<RustEnvelope<T>>(raw)
		if (env.ok && env.data != null) {
			return env.data
		}
		val errMsg = env.error ?: "Unknown Rust engine error"
		val errUrl = env.url.orEmpty().ifEmpty { fallbackUrl }
		if (env.status == 429) throw HostCooldown.nativeLimit(errUrl, env.retryAfter)
		if (source != null && (env.cloudflare || env.category == "cloudflare_blocked")) {
			throw CloudFlareProtectedException(errUrl, source, headers)
		}
		if (env.status == 404 || env.status == 410) {
			throw NotFoundException(errMsg, errUrl)
		}
		throw IOException(errMsg)
	}
}

@Serializable
private data class RustEnvelope<T>(
	val ok: Boolean = false,
	val data: T? = null,
	val error: String? = null,
	val category: String? = null,
	val status: Int? = null,
	@SerialName("retry_after") val retryAfter: String? = null,
	val url: String? = null,
	val cloudflare: Boolean = false,
)

@Serializable
data class RustSourceSummary(
	val id: String,
	val name: String,
	val lang: String = "en",
	@SerialName("base_url") val baseUrl: String = "",
	val nsfw: Boolean = false,
	@SerialName("requires_webview") val requiresWebview: Boolean = false,
	val engine: String? = null,
	val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class RustManga(
	val id: String = "",
	val title: String = "",
	val url: String = "",
	@SerialName("cover_url") val coverUrl: String? = null,
	val author: String? = null,
	val description: String? = null,
	val genres: List<String> = emptyList(),
	val status: String? = null,
)

@Serializable
data class RustChapter(
	val id: String = "",
	val name: String = "",
	val url: String = "",
	val number: Float? = null,
	@SerialName("date_upload") val dateUpload: String? = null,
)

@Serializable
data class RustPage(
	val index: Int = 0,
	@SerialName("image_url") val imageUrl: String,
	val referer: String? = null,
	val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class RustSearchFilters(
	val genres: List<String> = emptyList(),
	val status: String? = null,
	val sort: String? = null,
)
