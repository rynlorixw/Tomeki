package org.koitharu.kotatsu.core.parser.rust

import org.koitharu.kotatsu.core.model.galleryArtists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.koitharu.kotatsu.core.prefs.SourceSettings
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.MangaParserAuthProvider
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.config.MangaSourceConfig
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Favicon
import org.koitharu.kotatsu.parsers.model.Favicons
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaListFilterCapabilities
import org.koitharu.kotatsu.parsers.model.MangaListFilterOptions
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.RATING_UNKNOWN
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.model.SourceVariant
import org.koitharu.kotatsu.parsers.model.search.MangaSearchQuery
import org.koitharu.kotatsu.parsers.model.search.MangaSearchQueryCapabilities
import org.koitharu.kotatsu.parsers.util.longHashCode
import org.koitharu.kotatsu.parsers.util.toAbsoluteUrl
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

class RustMangaParser(
	override val source: ParserMangaSource,
	private val context: MangaLoaderContext,
) : MangaParser {

	private data class PageCursor(val lastOffset: Int, val lastPage: Int)

	private val pageMetaCache = ConcurrentHashMap<String, RustPage>()
	private val paginationCursors = ConcurrentHashMap<String, PageCursor>()

	private val fallbackVariant: SourceVariant by lazy {
		val host = source.baseUrl.toHttpUrlOrNull()?.host
			?: source.baseUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
		SourceVariant(
			id = source.name,
			lang = source.locale.ifEmpty { "all" },
			baseUrl = source.baseUrl,
			domain = host.ifEmpty { source.name },
			nsfw = source.contentType == ContentType.HENTAI,
			requiresWebview = source.requiresWebview,
			engine = source.engine,
			headers = source.headers,
		)
	}

	private val variants: List<SourceVariant>
		get() = source.variants.ifEmpty { listOf(fallbackVariant) }

	override val availableSortOrders: Set<SortOrder> = setOf(SortOrder.POPULARITY)

	override val searchQueryCapabilities: MangaSearchQueryCapabilities = MangaSearchQueryCapabilities()

	override val filterCapabilities: MangaListFilterCapabilities = MangaListFilterCapabilities(
		isSearchSupported = true,
	)

	override val config: MangaSourceConfig by lazy {
		context.getConfig(source)
	}

	override val authorizationProvider: MangaParserAuthProvider? = null

	private val configKeyLanguage: ConfigKey.Language? by lazy {
		val langs = source.availableLanguages
		if (langs.size <= 1) {
			null
		} else {
			val map = LinkedHashMap<String, String>(langs.size)
			for (lang in langs) {
				map[lang] = formatLanguageName(lang)
			}
			ConfigKey.Language(
				presetValues = map,
				defaultValue = langs.first(),
			)
		}
	}

	override val configKeyDomain: ConfigKey.Domain by lazy {
		val domains = source.availableDomains
		if (domains.isNotEmpty()) {
			ConfigKey.Domain(*domains.toTypedArray())
		} else {
			ConfigKey.Domain(fallbackVariant.domain)
		}
	}

	fun activeVariant(): SourceVariant {
		val all = variants
		if (all.size == 1) return all.first()

		val selectedLang = configKeyLanguage?.let { config[it] }
		val selectedDomain = config[configKeyDomain].ifEmpty { null }

		if (selectedLang != null && selectedDomain != null) {
			all.firstOrNull {
				it.lang.equals(selectedLang, ignoreCase = true) &&
					it.domain.equals(selectedDomain, ignoreCase = true)
			}?.let { return it }
		}
		if (selectedLang != null) {
			all.firstOrNull { it.lang.equals(selectedLang, ignoreCase = true) }?.let { return it }
		}
		if (selectedDomain != null) {
			all.firstOrNull { it.domain.equals(selectedDomain, ignoreCase = true) }?.let { return it }
		}
		return all.first()
	}

	override val domain: String
		get() = activeVariant().domain.ifEmpty { configKeyDomain.defaultValue }

	override fun onCreateConfig(keys: MutableCollection<ConfigKey<*>>) {
		configKeyLanguage?.let { keys.add(it) }
		keys.add(configKeyDomain)
	}

	override fun getRequestHeaders(): Headers {
		val variant = activeVariant()
		val builder = Headers.Builder()
		for ((k, v) in variant.headers) {
			runCatching { builder.set(k, v) }
		}
		if (builder["Referer"] == null && variant.baseUrl.isNotEmpty()) {
			runCatching { builder.set("Referer", variant.baseUrl.trimEnd('/') + "/") }
		}
		return builder.build()
	}

	private fun syncCookiesToRust(variant: SourceVariant, targetUrl: String) {
		val ua = (config as? SourceSettings)?.cloudFlareUserAgent ?: context.getDefaultUserAgent()
		val urls = buildList {
			if (variant.baseUrl.isNotEmpty()) add(variant.baseUrl)
			if (targetUrl.isNotEmpty()) add(targetUrl)
		}
		for (u in urls) {
			val httpUrl = u.toHttpUrlOrNull() ?: continue
			val cookies = context.cookieJar.loadForRequest(httpUrl)
			if (cookies.isNotEmpty()) {
				val header = cookies.joinToString("; ") { "${it.name}=${it.value}" }
				KurohaRustBridge.injectCookies(httpUrl.host, header, ua)
			}
		}
	}

	override suspend fun getList(query: MangaSearchQuery): List<Manga> {
		return getList(query.offset, query.order ?: SortOrder.POPULARITY, MangaListFilter.EMPTY)
	}

	override suspend fun getList(
		offset: Int,
		order: SortOrder,
		filter: MangaListFilter,
	): List<Manga> = withContext(Dispatchers.IO) {
		val variant = activeVariant()
		syncCookiesToRust(variant, variant.baseUrl)
		val headers = getRequestHeaders()
		val q = filter.query?.trim().orEmpty()
		val queryKey = buildString {
			append(variant.id).append('|')
			append(order.name).append('|')
			append(q).append('|')
			append(filter.tags.joinToString(",") { it.key }).append('|')
			append(filter.states.firstOrNull()?.name.orEmpty())
		}

		val page = if (offset <= 0) {
			paginationCursors.remove(queryKey)
			1
		} else {
			val prev = paginationCursors[queryKey]
			when {
				prev == null -> (offset / 20) + 1
				offset > prev.lastOffset -> prev.lastPage + 1
				offset == prev.lastOffset -> prev.lastPage
				else -> (offset / 20) + 1
			}
		}

		val items = if (q.isNotEmpty() || filter.hasNonSearchOptions()) {
			val filters = RustSearchFilters(
				genres = filter.tags.map { it.key },
				status = filter.states.firstOrNull()?.name?.lowercase(Locale.ROOT),
				sort = order.name.lowercase(Locale.ROOT),
			)
			KurohaRustBridge.search(source, variant.id, q, page, filters, headers, variant.baseUrl)
		} else {
			KurohaRustBridge.popular(source, variant.id, page, headers, variant.baseUrl)
		}

		if (items.isNotEmpty()) {
			paginationCursors[queryKey] = PageCursor(offset, page)
		}

		items.map { it.toAppManga(variant) }
	}

	internal suspend fun resolveSeriesLink(url: HttpUrl): Manga? = withContext(Dispatchers.IO) {
		val host = url.host.removePrefix("www.")
		val active = activeVariant()
		val variant = if (active.domain.removePrefix("www.") == host) {
			active
		} else {
			variants.singleOrNull { it.domain.removePrefix("www.") == host } ?: return@withContext null
		}
		val address = url.newBuilder().fragment(null).build().toString()
		syncCookiesToRust(variant, address)
		KurohaRustBridge.details(source, variant.id, address, getRequestHeaders(), address)
			.takeIf { it.title.isNotBlank() && it.url.isNotBlank() }
			?.toAppManga(variant)
	}

	override suspend fun getDetails(manga: Manga): Manga = withContext(Dispatchers.IO) {
		val variant = activeVariant()
		val mangaUrl = decodeUrl(manga.url)
		syncCookiesToRust(variant, mangaUrl)
		val headers = getRequestHeaders()
		val fallbackUrl = manga.publicUrl.ifEmpty { variant.baseUrl }
		val details = runCatching {
			KurohaRustBridge.details(source, variant.id, mangaUrl, headers, fallbackUrl)
		}.getOrElse {
			if (it is org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions ||
				it is kotlinx.coroutines.CancellationException) throw it
			null
		}
		val rawChapters = KurohaRustBridge.chapters(source, variant.id, mangaUrl, headers, fallbackUrl)
		val orderedChapters = normalizeChapterOrder(rawChapters)
		val mappedChapters = orderedChapters.mapIndexed { idx, ch ->
			val cleanUrl = decodeUrl(ch.url)
			MangaChapter(
				id = "${source.name}:ch:${ch.id.ifEmpty { cleanUrl }}".longHashCode(),
				title = ch.name.ifBlank { null },
				number = ch.number ?: (idx + 1).toFloat(),
				volume = 0,
				url = cleanUrl,
				scanlator = null,
				uploadDate = parseDate(ch.dateUpload),
				branch = null,
				source = source,
			)
		}
		val base = details?.toAppManga(variant) ?: manga
		// Some detail endpoints omit the format carried by the imported library or list.
		val tags = if (base.tags.any { it.title.lowercase(Locale.ROOT) in formatTags }) {
			base.tags
		} else {
			base.tags + manga.tags.filter { it.title.lowercase(Locale.ROOT) in formatTags }
		}
		base.copy(
			id = manga.id,
			tags = tags,
			contentRating = if (manga.contentRating == ContentRating.ADULT) ContentRating.ADULT else base.contentRating,
			url = manga.url,
			publicUrl = base.publicUrl.ifEmpty { manga.publicUrl },
			coverUrl = base.coverUrl ?: manga.coverUrl,
			largeCoverUrl = base.largeCoverUrl ?: base.coverUrl ?: manga.coverUrl,
			chapters = mappedChapters,
		)
	}

	override suspend fun getPages(chapter: MangaChapter): List<MangaPage> = withContext(Dispatchers.IO) {
		val variant = activeVariant()
		val chapterUrl = decodeUrl(chapter.url)
		syncCookiesToRust(variant, chapterUrl)
		val headers = getRequestHeaders()
		val rustPages = KurohaRustBridge.pages(source, variant.id, chapterUrl, headers, variant.baseUrl)
		rustPages.mapIndexed { idx, rp ->
			val decodedUrl = decodeUrl(rp.imageUrl)
			val normalizedPage = rp.copy(
				index = idx,
				imageUrl = decodedUrl,
				referer = rp.referer?.let(::decodeUrl) ?: variant.baseUrl.ifEmpty { null },
			)
			pageMetaCache[decodedUrl] = normalizedPage
			MangaPage(
				id = "${source.name}:pg:${chapter.id}:$idx:$decodedUrl".longHashCode(),
				url = decodedUrl,
				preview = null,
				source = source,
			)
		}
	}

	override suspend fun getPageUrl(page: MangaPage): String = decodeUrl(page.url)

	override suspend fun getFilterOptions(): MangaListFilterOptions = MangaListFilterOptions()

	override suspend fun getFavicons(): Favicons {
		val base = activeVariant().baseUrl.trimEnd('/')
		if (base.isEmpty()) return Favicons.EMPTY
		return Favicons(
			listOf(Favicon("$base/favicon.ico", 32, "icon")),
			referer = "$base/",
		)
	}

	override suspend fun getRelatedManga(seed: Manga): List<Manga> = emptyList()

	suspend fun fetchImageResponse(imageUrl: String, page: MangaPage? = null): Response =
		withContext(Dispatchers.IO) {
			val variant = activeVariant()
			val cleanUrl = decodeUrl(imageUrl)
			syncCookiesToRust(variant, cleanUrl)
			val cached = pageMetaCache[cleanUrl] ?: page?.url?.let { pageMetaCache[decodeUrl(it)] }
			val rustPage = cached?.copy(imageUrl = cleanUrl) ?: RustPage(
				index = 0,
				imageUrl = cleanUrl,
				referer = variant.baseUrl.ifEmpty { null },
				headers = variant.headers,
			)
			val bytes = KurohaRustBridge.fetchImage(source, variant.id, rustPage, getRequestHeaders())
			val mime = detectMimeType(bytes)
			val req = Request.Builder().url(cleanUrl).build()
			Response.Builder()
				.request(req)
				.protocol(Protocol.HTTP_1_1)
				.code(200)
				.message("OK")
				.header("Content-Type", mime)
				.body(bytes.toResponseBody(mime.toMediaType()))
				.build()
		}

	override fun intercept(chain: Interceptor.Chain): Response {
		val req = chain.request()
		val url = decodeUrl(req.url.toString())
		if (req.method.equals("GET", ignoreCase = true) && KurohaRustBridge.isLoaded) {
			val isExplicitNonImage = url.endsWith(".ico", ignoreCase = true) ||
				url.endsWith(".html", ignoreCase = true) ||
				url.endsWith(".json", ignoreCase = true)
			if (!isExplicitNonImage) {
				try {
					val variant = activeVariant()
					syncCookiesToRust(variant, url)
					val cached = pageMetaCache[url]
					val rustPage = cached?.copy(imageUrl = url) ?: RustPage(
						index = 0,
						imageUrl = url,
						referer = req.header("Referer") ?: variant.baseUrl.ifEmpty { null },
						headers = variant.headers,
					)
					val bytes = KurohaRustBridge.fetchImage(source, variant.id, rustPage, getRequestHeaders())
					val mime = detectMimeType(bytes)
					return Response.Builder()
						.request(req)
						.protocol(Protocol.HTTP_1_1)
						.code(200)
						.message("OK")
						.header("Content-Type", mime)
						.body(bytes.toResponseBody(mime.toMediaType()))
						.build()
				} catch (_: Throwable) {
					// Fall through to OkHttp chain for non-image auxiliary requests
				}
			}
		}
		return chain.proceed(req)
	}

	private fun RustManga.toAppManga(variant: SourceVariant): Manga {
		val rawUrl = decodeUrl(url)
		val publicUrl = when {
			rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
			rawUrl.isNotEmpty() && variant.domain.isNotEmpty() -> rawUrl.toAbsoluteUrl(variant.domain)
			else -> variant.baseUrl
		}
		val cleanCover = coverUrl?.takeIf { it.isNotBlank() }?.let { c ->
			val decoded = decodeUrl(c)
			when {
				decoded.startsWith("http://") || decoded.startsWith("https://") -> decoded
				decoded.startsWith("//") -> "https:$decoded"
				variant.domain.isNotEmpty() -> decoded.toAbsoluteUrl(variant.domain)
				else -> decoded
			}
		}
		val rating = if (variant.nsfw || source.contentType == ContentType.HENTAI) {
			ContentRating.ADULT
		} else {
			ContentRating.SAFE
		}
		return Manga(
			id = "${source.name}:${id.ifEmpty { rawUrl }}".longHashCode(),
			title = title.ifBlank { rawUrl.substringAfterLast('/') },
			altTitles = emptySet(),
			url = rawUrl,
			publicUrl = publicUrl,
			rating = RATING_UNKNOWN,
			contentRating = rating,
			coverUrl = cleanCover,
			largeCoverUrl = cleanCover,
			tags = genres.mapNotNull { g ->
				val trimmed = g.trim()
				if (trimmed.isEmpty()) null else MangaTag(trimmed, trimmed.lowercase(Locale.ROOT), source)
			}.toSet(),
			state = parseState(status),
			authors = if (variant.domain.equals("nhentai.net", ignoreCase = true)) {
				galleryArtists(author, title)
			} else {
				author.orEmpty().lineSequence().map(String::trim).filter(String::isNotEmpty).toSet()
			},
			description = description?.takeIf { it.isNotBlank() },
			chapters = null,
			source = source,
		)
	}

	companion object {
		private val formatTags = setOf("manga", "manhua", "manhwa", "adult manhwa", "doujinshi", "webtoon", "other")

		fun decodeUrl(url: String): String = url.trim().replace("&amp;", "&")

		private fun formatLanguageName(code: String): String {
			if (code.equals("all", ignoreCase = true) || code.isBlank()) return "All"
			val locale = Locale.forLanguageTag(code)
			val display = locale.getDisplayName(Locale.getDefault())
			return if (display.isNullOrBlank() || display.equals(code, ignoreCase = true)) {
				code.uppercase(Locale.ROOT)
			} else {
				display.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
			}
		}

		/**
		 * kuroha-sources scrapers typically return chapters newest-first (CMS/Mihon convention),
		 * whereas Kotatsu expects oldest-first (chapter 1 at index 0, latest last).
		 */
		private fun normalizeChapterOrder(chapters: List<RustChapter>): List<RustChapter> {
			if (chapters.size <= 1) return chapters
			val firstNum = chapters.firstOrNull { it.number != null }?.number
			val lastNum = chapters.lastOrNull { it.number != null }?.number
			if (firstNum != null && lastNum != null && firstNum != lastNum) {
				return if (firstNum > lastNum) chapters.asReversed() else chapters
			}
			// No distinct chapter numbers: CMS scrapers default to newest-first
			return chapters.asReversed()
		}

		private fun parseState(raw: String?): MangaState? {
			val s = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
			return when {
				s.contains("ongoing") || s.contains("publishing") -> MangaState.ONGOING
				s.contains("completed") || s.contains("finished") -> MangaState.FINISHED
				s.contains("hiatus") || s.contains("paused") -> MangaState.PAUSED
				s.contains("cancel") || s.contains("drop") || s.contains("abandon") -> MangaState.ABANDONED
				s.contains("upcoming") -> MangaState.UPCOMING
				else -> null
			}
		}

		private fun parseDate(raw: String?): Long {
			if (raw.isNullOrBlank()) return 0L
			val trimmed = raw.trim()
			trimmed.toLongOrNull()?.let { n ->
				return if (n > 10_000_000_000L) n else n * 1000L
			}
			val formats = arrayOf(
				"yyyy-MM-dd'T'HH:mm:ssXXX",
				"yyyy-MM-dd'T'HH:mm:ss'Z'",
				"yyyy-MM-dd'T'HH:mm:ss",
				"yyyy-MM-dd",
			)
			for (pattern in formats) {
				try {
					val sdf = SimpleDateFormat(pattern, Locale.US).apply {
						timeZone = TimeZone.getTimeZone("UTC")
					}
					sdf.parse(trimmed)?.time?.let { return it }
				} catch (_: Throwable) {
				}
			}
			return 0L
		}

		private fun detectMimeType(bytes: ByteArray): String = when {
			bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() ->
				"image/jpeg"
			bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() ->
				"image/png"
			bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() ->
				"image/webp"
			bytes.size >= 6 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() ->
				"image/gif"
			bytes.size >= 12 && bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() && bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte() ->
				"image/avif"
			else -> "image/jpeg"
		}
	}
}
