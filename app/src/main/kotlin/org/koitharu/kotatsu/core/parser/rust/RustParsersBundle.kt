package org.koitharu.kotatsu.core.parser.rust

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.ParsersApi
import org.koitharu.kotatsu.parsers.ParsersBundle
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.SourceVariant
import java.util.Locale

object EmptyParsersBundle : ParsersBundle {
	override val apiVersion: Int = ParsersApi.VERSION
	override val version: Long = 0L
	override val revision: String = "none"
	override val sources: List<ParserMangaSource> = emptyList()

	override fun findSource(name: String): ParserMangaSource? = null

	override fun newParser(source: ParserMangaSource, context: MangaLoaderContext): MangaParser {
		return RustMangaParser(source, context)
	}

	override suspend fun resolveLink(context: MangaLoaderContext, url: HttpUrl): Manga? = null
}

class RustParsersBundle(
	summaries: List<RustSourceSummary>,
	override val version: Long = System.currentTimeMillis() / 1000L,
	override val revision: String = "kuroha-sources",
) : ParsersBundle {

	override val apiVersion: Int = ParsersApi.VERSION

	override val sources: List<ParserMangaSource>
	private val byName: Map<String, ParserMangaSource>

	init {
		val grouped = LinkedHashMap<String, MutableList<RustSourceSummary>>()
		for (summary in summaries) {
			val key = brandKey(summary.name.ifBlank { summary.id })
			grouped.getOrPut(key) { ArrayList() }.add(summary)
		}

		val builtSources = ArrayList<ParserMangaSource>(grouped.size)
		val lookup = HashMap<String, ParserMangaSource>(summaries.size * 2)
		val usedBrandNames = HashSet<String>(grouped.size)

		for ((_, group) in grouped) {
			val variants = group.map { s ->
				val lang = normalizeLocale(s.lang).ifEmpty { "all" }
				val domain = extractDomain(s.baseUrl).ifEmpty { s.id }
				SourceVariant(
					id = s.id,
					lang = lang,
					baseUrl = s.baseUrl,
					domain = domain,
					nsfw = s.nsfw,
					requiresWebview = s.requiresWebview,
					engine = s.engine,
					headers = s.headers,
				)
			}.sortedWith(
				compareBy<SourceVariant>(
					{ langPriority(it.lang) },
					{ it.lang },
					{ it.domain },
					{ it.id },
				),
			)

			val defaultVariant = variants.first()
			val displayTitle = pickCanonicalTitle(group)

			val brandName = if (variants.size == 1) {
				defaultVariant.id
			} else {
				var candidate = "brand_${slugify(displayTitle)}"
				if (!usedBrandNames.add(candidate)) {
					var suffix = 2
					while (!usedBrandNames.add("${candidate}_$suffix")) {
						suffix++
					}
					candidate = "${candidate}_$suffix"
				}
				candidate
			}
			usedBrandNames.add(brandName)

			val distinctRealLangs = variants
				.map { it.lang }
				.filter { it.isNotEmpty() && it != "all" }
				.distinct()
			val sourceLocale = if (distinctRealLangs.size == 1) distinctRealLangs.first() else ""

			val brandSource = ParserMangaSource(
				name = brandName,
				title = displayTitle,
				locale = sourceLocale,
				contentType = if (defaultVariant.nsfw) ContentType.HENTAI else ContentType.MANGA,
				isBroken = false,
				baseUrl = defaultVariant.baseUrl,
				requiresWebview = defaultVariant.requiresWebview,
				engine = defaultVariant.engine,
				headers = defaultVariant.headers,
				variants = variants,
			)

			builtSources.add(brandSource)
			lookup[brandSource.name] = brandSource
			for (v in variants) {
				lookup.putIfAbsent(v.id, brandSource)
			}
		}

		sources = builtSources
		byName = lookup
	}

	override fun findSource(name: String): ParserMangaSource? = byName[name]

	override fun newParser(source: ParserMangaSource, context: MangaLoaderContext): MangaParser {
		val resolved = byName[source.name] ?: source
		return RustMangaParser(resolved, context)
	}

	override suspend fun resolveLink(context: MangaLoaderContext, url: HttpUrl): Manga? {
		if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
		val host = url.host.removePrefix("www.")
		val source = sources.singleOrNull { parser ->
			parser.variants.any { it.domain.removePrefix("www.") == host }
		} ?: return null
		return RustMangaParser(source, context).resolveSeriesLink(url)
	}

	companion object {
		private fun brandKey(name: String): String = name.trim().lowercase(Locale.ROOT)

		private fun pickCanonicalTitle(group: List<RustSourceSummary>): String {
			val enOrAll = group.firstOrNull {
				val l = normalizeLocale(it.lang)
				l == "en" || l.isEmpty()
			}
			return (enOrAll ?: group.first()).name.trim().ifEmpty { group.first().id }
		}

		private fun slugify(name: String): String {
			val cleaned = name.lowercase(Locale.ROOT)
				.replace(Regex("[^a-z0-9]+"), "_")
				.trim('_')
			return cleaned.ifEmpty { "source" }
		}

		private fun langPriority(lang: String): Int = when (lang) {
			"en" -> 0
			"all" -> 1
			else -> 2
		}

		private fun extractDomain(baseUrl: String): String {
			val trimmed = baseUrl.trim()
			if (trimmed.isEmpty()) return ""
			return trimmed.toHttpUrlOrNull()?.host
				?: trimmed.removePrefix("https://").removePrefix("http://").substringBefore('/')
		}

		private fun normalizeLocale(raw: String): String {
			val trimmed = raw.trim().lowercase(Locale.ROOT)
			return when {
				trimmed.isEmpty() || trimmed == "all" || trimmed == "multi" -> ""
				trimmed.contains('-') -> trimmed.substringBefore('-')
				trimmed.contains('_') -> trimmed.substringBefore('_')
				else -> trimmed
			}
		}
	}
}
