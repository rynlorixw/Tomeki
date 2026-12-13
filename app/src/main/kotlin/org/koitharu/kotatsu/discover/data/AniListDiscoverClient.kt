package org.koitharu.kotatsu.discover.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.core.model.UnknownMangaSource
import org.koitharu.kotatsu.core.network.BaseHttpClient
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.util.await
import org.koitharu.kotatsu.parsers.util.parseJson
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches Explore charts, genres, new releases, and recommendations directly from AniList's
 * public GraphQL API (strictly manga/manhwa/manhua/one-shot, never novels or adult entries).
 */
@Singleton
class AniListDiscoverClient @Inject constructor(
	@BaseHttpClient private val okHttp: OkHttpClient,
) {

	private val pageCache = ConcurrentHashMap<String, CachedList>()

	fun invalidate() {
		pageCache.clear()
	}

	suspend fun fetchMediaPages(
		sort: String,
		type: ContentType? = null,
		genres: List<String> = emptyList(),
		count: Int = 100,
		force: Boolean = false,
	): List<Manga> {
		val target = count.coerceAtLeast(1)
		if (target <= MAX_PER_PAGE) {
			return fetchMedia(
				sort = sort,
				type = type,
				genres = genres,
				perPage = target,
				page = 1,
				force = force,
			)
		}
		val pageCount = (target + MAX_PER_PAGE - 1) / MAX_PER_PAGE
		val pages = coroutineScope {
			(1..pageCount).map { pageNum ->
				async {
					fetchMedia(
						sort = sort,
						type = type,
						genres = genres,
						perPage = MAX_PER_PAGE,
						page = pageNum,
						force = force,
					)
				}
			}.awaitAll()
		}
		return pages.flatten()
			.distinctBy { it.id }
			.take(target)
	}

	suspend fun fetchMedia(
		sort: String,
		type: ContentType? = null,
		genres: List<String> = emptyList(),
		perPage: Int = 30,
		page: Int = 1,
		force: Boolean = false,
	): List<Manga> {
		val clampedPerPage = perPage.coerceIn(1, MAX_PER_PAGE)
		val key = "$sort|${type?.name}|${genres.joinToString(",")}|$page|$clampedPerPage"
		if (!force) {
			pageCache[key]?.takeIf { it.isFresh() }?.let { return it.items }
		}
		val variables = JSONObject().apply {
			put("page", page)
			put("perPage", clampedPerPage)
			put("sort", JSONArray().put(sort))
			when (type) {
				ContentType.MANGA -> put("country", "JP")
				ContentType.MANHWA -> put("country", "KR")
				ContentType.MANHUA -> put("country", "CN")
				ContentType.ONE_SHOT -> put("format", "ONE_SHOT")
				else -> Unit
			}
			if (genres.isNotEmpty()) {
				put("genres", JSONArray(genres))
			}
		}
		val payload = JSONObject().apply {
			put("query", PAGE_QUERY)
			put("variables", variables)
		}
		val list = executeQuery(payload) { root ->
			val media = root.optJSONObject("data")
				?.optJSONObject("Page")
				?.optJSONArray("media")
				?: return@executeQuery emptyList()
			buildList(media.length()) {
				for (i in 0 until media.length()) {
					media.optJSONObject(i)?.toManga()?.let(::add)
				}
			}
		}
		if (list.isNotEmpty()) {
			pageCache[key] = CachedList(list, System.currentTimeMillis())
		}
		return list
	}

	suspend fun fetchRecommendations(
		title: String,
		perPage: Int = 18,
		force: Boolean = false,
	): List<Manga> {
		val key = "rec|${title.lowercase()}|$perPage"
		if (!force) {
			pageCache[key]?.takeIf { it.isFresh() }?.let { return it.items }
		}
		val variables = JSONObject().apply {
			put("search", title)
			put("perPage", perPage)
		}
		val payload = JSONObject().apply {
			put("query", RECOMMENDATIONS_QUERY)
			put("variables", variables)
		}
		val list = executeQuery(payload) { root ->
			val nodes = root.optJSONObject("data")
				?.optJSONObject("Media")
				?.optJSONObject("recommendations")
				?.optJSONArray("nodes")
				?: return@executeQuery emptyList()
			buildList(nodes.length()) {
				for (i in 0 until nodes.length()) {
					val rec = nodes.optJSONObject(i)?.optJSONObject("mediaRecommendation") ?: continue
					if (rec.optBoolean("isAdult", false)) continue
					if (rec.optString("format") == "NOVEL") continue
					rec.toManga()?.let(::add)
				}
			}
		}
		if (list.isNotEmpty()) {
			pageCache[key] = CachedList(list, System.currentTimeMillis())
		}
		return list
	}

	private suspend fun executeQuery(
		payload: JSONObject,
		parse: (JSONObject) -> List<Manga>,
	): List<Manga> = runCatchingCancellable {
		val request = Request.Builder()
			.url(ENDPOINT)
			.post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
			.header("Accept", "application/json")
			.build()
		val json = okHttp.newCall(request).await().parseJson()
		parse(json)
	}.onFailure {
		it.printStackTraceDebug()
	}.getOrDefault(emptyList())

	private fun JSONObject.toManga(): Manga? {
		val anilistId = optLong("id", 0L)
		if (anilistId == 0L) return null
		val titleObj = optJSONObject("title")
		val english = titleObj?.optString("english")?.takeIf { it.isNotBlank() && it != "null" }
		val romaji = titleObj?.optString("romaji")?.takeIf { it.isNotBlank() && it != "null" }
		val native = titleObj?.optString("native")?.takeIf { it.isNotBlank() && it != "null" }
		val primaryTitle = english ?: romaji ?: native ?: return null

		val altTitles = LinkedHashSet<String>()
		if (romaji != null && romaji != primaryTitle) altTitles.add(romaji)
		if (native != null && native != primaryTitle) altTitles.add(native)
		val synonyms = optJSONArray("synonyms")
		if (synonyms != null) {
			for (i in 0 until synonyms.length()) {
				val s = synonyms.optString(i).takeIf { it.isNotBlank() && it != "null" } ?: continue
				if (s != primaryTitle) altTitles.add(s)
			}
		}

		val coverObj = optJSONObject("coverImage")
		val coverUrl = coverObj?.optString("extraLarge")?.takeIf { it.isNotBlank() && it != "null" }
			?: coverObj?.optString("large")?.takeIf { it.isNotBlank() && it != "null" }
			?: coverObj?.optString("medium")?.takeIf { it.isNotBlank() && it != "null" }

		val genresArr = optJSONArray("genres")
		val tags = LinkedHashSet<MangaTag>()
		if (genresArr != null) {
			for (i in 0 until genresArr.length()) {
				val g = genresArr.optString(i).takeIf { it.isNotBlank() } ?: continue
				tags.add(MangaTag(title = g, key = g, source = UnknownMangaSource))
			}
		}

		val score = optInt("averageScore", -1)
		val rating = if (score in 1..100) score / 100f else -1f
		val state = when (optString("status")) {
			"RELEASING" -> MangaState.ONGOING
			"FINISHED" -> MangaState.FINISHED
			"HIATUS" -> MangaState.PAUSED
			"CANCELLED" -> MangaState.ABANDONED
			"NOT_YET_RELEASED" -> MangaState.UPCOMING
			else -> null
		}
		val siteUrl = optString("siteUrl").takeIf { it.isNotBlank() } ?: "https://anilist.co/manga/$anilistId"
		val description = optString("description").takeIf { it.isNotBlank() && it != "null" }
			?.replace(HTML_TAG_REGEX, "")

		return Manga(
			id = ANILIST_ID_OFFSET + anilistId,
			title = primaryTitle,
			altTitles = altTitles,
			url = "/manga/$anilistId",
			publicUrl = siteUrl,
			rating = rating,
			contentRating = ContentRating.SAFE,
			coverUrl = coverUrl,
			tags = tags,
			state = state,
			authors = emptySet(),
			largeCoverUrl = coverUrl,
			description = description,
			source = UnknownMangaSource,
		)
	}

	private class CachedList(val items: List<Manga>, val takenAt: Long) {
		fun isFresh() = System.currentTimeMillis() - takenAt < CACHE_TTL_MS
	}

	companion object {
		private const val ENDPOINT = "https://graphql.anilist.co"
		private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
		private const val CACHE_TTL_MS = 15 * 60_000L
		private const val MAX_PER_PAGE = 50
		private const val ANILIST_ID_OFFSET = 9_100_000_000L
		private val HTML_TAG_REGEX = Regex("<[^>]+>")

		val STANDARD_GENRES = listOf(
			"Action",
			"Adventure",
			"Comedy",
			"Drama",
			"Fantasy",
			"Horror",
			"Mystery",
			"Psychological",
			"Romance",
			"Sci-Fi",
			"Slice of Life",
			"Sports",
			"Supernatural",
			"Thriller",
		)

		private const val MEDIA_FIELDS = """
			id
			format
			status
			isAdult
			averageScore
			siteUrl
			description(asHtml: false)
			genres
			synonyms
			title { romaji english native }
			coverImage { extraLarge large medium }
		"""

		private const val PAGE_QUERY = """
			query (${'$'}page: Int, ${'$'}perPage: Int, ${'$'}sort: [MediaSort], ${'$'}country: CountryCode, ${'$'}format: MediaFormat, ${'$'}genres: [String]) {
				Page(page: ${'$'}page, perPage: ${'$'}perPage) {
					media(
						type: MANGA,
						isAdult: false,
						format_not: NOVEL,
						sort: ${'$'}sort,
						countryOfOrigin: ${'$'}country,
						format: ${'$'}format,
						genre_in: ${'$'}genres
					) {
						$MEDIA_FIELDS
					}
				}
			}
		"""

		private const val RECOMMENDATIONS_QUERY = """
			query (${'$'}search: String, ${'$'}perPage: Int) {
				Media(search: ${'$'}search, type: MANGA, isAdult: false, format_not: NOVEL) {
					recommendations(sort: RATING_DESC, perPage: ${'$'}perPage) {
						nodes {
							mediaRecommendation {
								$MEDIA_FIELDS
							}
						}
					}
				}
			}
		"""
	}
}
