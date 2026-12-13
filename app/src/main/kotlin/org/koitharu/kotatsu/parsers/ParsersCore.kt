package org.koitharu.kotatsu.parsers

import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.koitharu.kotatsu.parsers.bitmap.Bitmap
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.config.MangaSourceConfig
import org.koitharu.kotatsu.parsers.model.Favicons
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaListFilterCapabilities
import org.koitharu.kotatsu.parsers.model.MangaListFilterOptions
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.model.search.MangaSearchQuery
import org.koitharu.kotatsu.parsers.model.search.MangaSearchQueryCapabilities
import org.koitharu.kotatsu.parsers.webview.InterceptedRequest
import org.koitharu.kotatsu.parsers.webview.InterceptionConfig
import java.util.Locale

@RequiresOptIn(level = RequiresOptIn.Level.WARNING)
@Retention(AnnotationRetention.BINARY)
annotation class InternalParsersApi

@RequiresOptIn(level = RequiresOptIn.Level.WARNING)
@Retention(AnnotationRetention.BINARY)
annotation class DirectParsersAccess

object ParsersApi {
	const val VERSION: Int = 1
}

object ErrorMessages {
	const val FILTER_MULTIPLE_STATES_NOT_SUPPORTED = "Multiple states filter is not supported by this source"
	const val FILTER_MULTIPLE_GENRES_NOT_SUPPORTED = "Multiple genres filter is not supported by this source"
	const val FILTER_MULTIPLE_CONTENT_RATING_NOT_SUPPORTED = "Multiple content ratings filter is not supported by this source"
	const val FILTER_MULTIPLE_CONTENT_TYPES_NOT_SUPPORTED = "Multiple content types filter is not supported by this source"
	const val FILTER_MULTIPLE_DEMOGRAPHICS_NOT_SUPPORTED = "Multiple demographics filter is not supported by this source"
	const val FILTER_BOTH_LOCALE_GENRES_NOT_SUPPORTED = "Filtering by both locale and genres is not supported"
	const val FILTER_BOTH_STATES_GENRES_NOT_SUPPORTED = "Filtering by both states and genres is not supported"
	const val SEARCH_NOT_SUPPORTED = "Search is not supported by this source"
}

interface ParsersBundle {
	val apiVersion: Int
	val version: Long
	val revision: String
	val sources: List<ParserMangaSource>
	fun findSource(name: String): ParserMangaSource?
	fun newParser(source: ParserMangaSource, context: MangaLoaderContext): MangaParser
	suspend fun resolveLink(context: MangaLoaderContext, url: HttpUrl): Manga?
}

interface MangaParserAuthProvider {
	val authUrl: String
	suspend fun isAuthorized(): Boolean
	suspend fun getUsername(): String
}

interface MangaParser : Interceptor {
	val source: ParserMangaSource
	val availableSortOrders: Set<SortOrder>
	val searchQueryCapabilities: MangaSearchQueryCapabilities
	val filterCapabilities: MangaListFilterCapabilities
	val config: MangaSourceConfig
	val authorizationProvider: MangaParserAuthProvider?
	val configKeyDomain: ConfigKey.Domain
	val domain: String

	suspend fun getList(query: MangaSearchQuery): List<Manga>
	suspend fun getList(offset: Int, order: SortOrder, filter: MangaListFilter): List<Manga>
	suspend fun getDetails(manga: Manga): Manga
	suspend fun getPages(chapter: MangaChapter): List<MangaPage>
	suspend fun getPageUrl(page: MangaPage): String
	suspend fun getFilterOptions(): MangaListFilterOptions
	suspend fun getFavicons(): Favicons
	fun onCreateConfig(keys: MutableCollection<ConfigKey<*>>)
	suspend fun getRelatedManga(seed: Manga): List<Manga>
	fun getRequestHeaders(): Headers
}

abstract class MangaLoaderContext {
	abstract val httpClient: OkHttpClient
	abstract val cookieJar: CookieJar
	abstract val parsers: ParsersBundle

	fun newParserInstance(source: ParserMangaSource): MangaParser {
		return parsers.newParser(source, this)
	}

	suspend fun resolveLink(url: HttpUrl): Manga? = parsers.resolveLink(this, url)

	suspend fun resolveLink(url: String): Manga? {
		val httpUrl = url.toHttpUrlOrNull() ?: return null
		return resolveLink(httpUrl)
	}

	open fun encodeBase64(data: ByteArray): String = java.util.Base64.getEncoder().encodeToString(data)

	open fun decodeBase64(data: String): ByteArray = java.util.Base64.getDecoder().decode(data)

	open fun getPreferredLocales(): List<Locale> = listOf(Locale.getDefault())

	@Deprecated("Provide a base url")
	abstract suspend fun evaluateJs(script: String): String?

	abstract suspend fun evaluateJs(baseUrl: String, script: String, timeout: Long = 10000L): String?

	open fun requestBrowserAction(parser: MangaParser, url: String): Nothing {
		throw UnsupportedOperationException("Browser action requested for $url")
	}

	open fun requestCloudflareVerification(parser: MangaParser, url: String): Nothing {
		requestBrowserAction(parser, url)
	}

	abstract fun getConfig(source: MangaSource): MangaSourceConfig

	abstract fun getDefaultUserAgent(): String

	abstract fun redrawImageResponse(response: Response, redraw: (image: Bitmap) -> Bitmap): Response

	abstract fun createBitmap(width: Int, height: Int): Bitmap

	open suspend fun interceptWebViewRequests(
		url: String,
		interceptorScript: String,
		timeout: Long = 30000L,
	): List<InterceptedRequest> = emptyList()

	open suspend fun interceptWebViewRequests(
		url: String,
		config: InterceptionConfig,
	): List<InterceptedRequest> = emptyList()

	open suspend fun captureWebViewUrls(
		url: String,
		urlPattern: Regex,
		timeout: Long = 30000L,
	): List<String> = emptyList()
}
