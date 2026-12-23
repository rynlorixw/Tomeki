package org.koitharu.kotatsu.discover.domain

import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.core.util.ext.toLocale
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.discover.data.AniListDiscoverClient
import org.koitharu.kotatsu.discover.data.DiscoverCache
import org.koitharu.kotatsu.discover.data.DiscoverDismissals
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.suggestions.domain.TagsBlacklist
import javax.inject.Inject

data class DiscoverFilter(val type: ContentType? = null, val genre: String? = null)

/** A list as far as it has got. [isFinal] false means more data is still arriving. */
data class DiscoverSection(val manga: List<Manga>, val isFinal: Boolean)

/**
 * Fetches Explore charts, genres, new releases, and recommendations cleanly from AniList
 * (never hammering installed sources to populate Explore). When the user taps a manga,
 * [resolveMangaInRandomSource] races installed sources with pins first concurrently and opens the
 * first source that has the manga.
 */
class DiscoverRepository @Inject constructor(
	private val settings: AppSettings,
	private val anilist: AniListDiscoverClient,
	private val sourcesRepository: MangaSourcesRepository,
	private val repositoryFactory: MangaRepository.Factory,
	private val history: HistoryRepository,
	private val cache: DiscoverCache,
	private val profiles: ReaderProfiles,
	private val dismissals: DiscoverDismissals,
) {

	private val blacklist: TagsBlacklist
		get() = TagsBlacklist(settings.suggestionsTagsBlacklist, TAG_MATCH_THRESHOLD)

	/** Explore is backed by AniList directly, so it works even with zero installed sources. */
	suspend fun hasSources(): Boolean = true

	suspend fun getAvailableTypes(): List<ContentType> = DISPLAY_TYPES

	suspend fun getGenres(): List<String> {
		val own = runCatchingCancellable { profiles.get().taste }.getOrDefault(emptyMap())
		val ownGenres = own.entries
			.sortedByDescending { it.value }
			.mapNotNull { entry ->
				AniListDiscoverClient.STANDARD_GENRES.firstOrNull {
					it.equals(entry.key, ignoreCase = true)
				}
			}
		return (ownGenres + AniListDiscoverClient.STANDARD_GENRES).distinct()
	}

	fun observeCategories(): Flow<List<ReaderCategory>> = flow {
		val own = runCatchingCancellable { profiles.get().categories }.getOrDefault(emptyList())
		if (own.isNotEmpty()) {
			emit(own)
		} else {
			emit(DEFAULT_CATEGORIES)
		}
	}.distinctUntilChanged()

	fun observeProfile(): Flow<ReaderProfile?> = flow {
		emit(runCatchingCancellable { profiles.get() }.getOrNull())
	}

	fun invalidate() {
		anilist.invalidate()
		profiles.invalidate()
	}

	fun observeCategory(category: ReaderCategory, type: ContentType?, force: Boolean): Flow<DiscoverSection> = flow {
		val mappedGenres = category.tags.mapNotNull { tag ->
			AniListDiscoverClient.STANDARD_GENRES.firstOrNull { it.equals(tag, ignoreCase = true) }
				?: DiscoverRanking.genreTitle(tag).takeIf { it.isNotBlank() }
		}.distinct().take(2)
		val items = anilist.fetchMedia(
			sort = "POPULARITY_DESC",
			type = type,
			genres = mappedGenres,
			perPage = ROW_SIZE,
			force = force,
		).applyReaderFilters()
		emit(DiscoverSection(items, isFinal = true))
	}

	fun observeLike(seed: Manga, force: Boolean): Flow<DiscoverSection> = flow {
		val items = anilist.fetchRecommendations(
			title = seed.title,
			perPage = ROW_SIZE,
			force = force,
		).applyReaderFilters()
		emit(DiscoverSection(items, isFinal = true))
	}

	suspend fun getLikeSeeds(): List<Manga> {
		return runCatchingCancellable {
			history.getList(offset = 0, limit = LIKE_SEEDS_LIMIT)
				.filterNot { it.isNsfw() }
				.take(MAX_LIKE_SEEDS)
		}.getOrDefault(emptyList())
	}

	fun observeTop(window: DiscoverWindow, filter: DiscoverFilter, force: Boolean): Flow<DiscoverSection> = flow {
		val sort = when (window) {
			DiscoverWindow.DAY -> "TRENDING_DESC"
			DiscoverWindow.WEEK -> "POPULARITY_DESC"
			DiscoverWindow.MONTH -> "SCORE_DESC"
		}
		val genres = listOfNotNull(filter.genre)
		val items = anilist.fetchMediaPages(
			sort = sort,
			type = filter.type,
			genres = genres,
			count = TOP_SIZE,
			force = force,
		).applyReaderFilters(excludeKnown = false)
		emit(DiscoverSection(items, isFinal = true))
	}

	fun observeNewFinds(filter: DiscoverFilter, force: Boolean): Flow<DiscoverSection> = flow {
		val genres = listOfNotNull(filter.genre)
		val items = anilist.fetchMedia(
			sort = "START_DATE_DESC",
			type = filter.type,
			genres = genres,
			perPage = ROW_SIZE,
			force = force,
		).applyReaderFilters()
		emit(DiscoverSection(items, isFinal = true))
	}

	suspend fun getForYou(filter: DiscoverFilter): List<Manga> {
		if (filter.genre != null) {
			return anilist.fetchMedia(
				sort = "TRENDING_DESC",
				type = filter.type,
				genres = listOf(filter.genre),
				perPage = ROW_SIZE,
			).applyReaderFilters()
		}
		val own = runCatchingCancellable { profiles.get().taste }.getOrDefault(emptyMap())
		val topGenres = own.entries
			.sortedByDescending { it.value }
			.mapNotNull { entry ->
				AniListDiscoverClient.STANDARD_GENRES.firstOrNull {
					it.equals(entry.key, ignoreCase = true)
				}
			}
			.distinct()
			.take(FOR_YOU_GENRES)
		if (topGenres.size <= 1) {
			return anilist.fetchMedia(
				sort = "TRENDING_DESC",
				type = filter.type,
				genres = topGenres,
				perPage = ROW_SIZE,
			).applyReaderFilters()
		}
		val lists = coroutineScope {
			topGenres.map { genre ->
				async {
					anilist.fetchMedia(
						sort = "TRENDING_DESC",
						type = filter.type,
						genres = listOf(genre),
						perPage = FOR_YOU_PER_GENRE,
					)
				}
			}.awaitAll()
		}
		return DiscoverRanking.interleave(lists)
			.distinctBy { DiscoverRanking.titleKey(it.title) }
			.applyReaderFilters()
	}

	/**
	 * Races up to [RESOLVE_CONCURRENCY] enabled sources (pinned first) in parallel to find
	 * [manga] by title/altTitles, returning the very first match immediately. Returns null if
	 * no sources are installed or none matched within the timeout.
	 */
	suspend fun resolveMangaInRandomSource(manga: Manga): Manga? {
		val enabled = sourcesRepository.getEnabledSources()
			.filterNot { it.isLocal }
			.let { list -> if (settings.isNsfwContentDisabled) list.filterNot { it.isNsfw() } else list }
		if (enabled.isEmpty()) return null

		val pinned = sourcesRepository.getPinnedSources().mapTo(hashSetOf()) { it.name }
		val candidates = enabled.sortedByDescending {
			val locale = (it as? ParserMangaSource)?.locale?.toLocale()
			(if (it.name in pinned) 2 else 0) + (if (locale?.language == java.util.Locale.getDefault().language) 1 else 0)
		}.take(RESOLVE_CONCURRENCY)
		val queries = (listOf(manga.title) + manga.altTitles)
			.map { it.trim() }
			.filter { it.isNotBlank() }
			.distinct()
			.take(2)
		val normalizedTargets = queries.map(::normalizeTitle).toSet()

		return coroutineScope {
			val winner = Channel<Manga>(Channel.CONFLATED)
			val jobs = candidates.map { source ->
				launch {
					if (pinned.isNotEmpty() && source.name !in pinned) kotlinx.coroutines.delay(220)
					val repo = runCatchingCancellable { repositoryFactory.create(source) }.getOrNull() ?: return@launch
					for (q in queries) {
						val results = runCatchingCancellable {
							withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
								repo.getList(0, order = null, filter = MangaListFilter(query = q))
							}
						}.onFailure { it.printStackTraceDebug() }.getOrNull().orEmpty()
						if (results.isEmpty()) continue
						val best = pickBestMatch(results, normalizedTargets)
						if (best != null) {
							winner.trySend(best)
							return@launch
						}
					}
				}
			}
			val doneSignal = launch {
				jobs.forEach { it.join() }
				winner.close()
			}
			val matched = winner.receiveCatching().getOrNull()
			doneSignal.cancel()
			coroutineContext.cancelChildren()
			matched
		}
	}

	private fun pickBestMatch(results: List<Manga>, targets: Set<String>): Manga? {
		// 1. Exact normalized title match
		results.firstOrNull { candidate ->
			normalizeTitle(candidate.title) in targets ||
				candidate.altTitles.any { normalizeTitle(it) in targets }
		}?.let { return it }
		return null
	}

	private fun normalizeTitle(raw: String): String = raw
		.lowercase()
		.replace(NON_ALNUM_REGEX, "")

	private suspend fun List<Manga>.applyReaderFilters(excludeKnown: Boolean = true): List<Manga> {
		val bl = blacklist
		val dismissed = dismissals.get()
		val known = if (excludeKnown) {
			runCatchingCancellable { profiles.get().knownTitles }.getOrDefault(emptySet())
		} else {
			emptySet()
		}
		return filter { manga ->
			!manga.isNsfw() &&
				manga !in bl &&
				!dismissed.matches(manga) &&
				(!excludeKnown || !DiscoverRanking.isKnown(manga, known))
		}
	}

	companion object {
		private const val TAG_MATCH_THRESHOLD = 0.8f
		private const val ROW_SIZE = 30
		private const val TOP_SIZE = 100
		private const val FOR_YOU_GENRES = 3
		private const val FOR_YOU_PER_GENRE = 20
		private const val LIKE_SEEDS_LIMIT = 8
		private const val MAX_LIKE_SEEDS = 3
		private const val RESOLVE_CONCURRENCY = 8
		private const val RESOLVE_TIMEOUT_MS = 4_500L
		private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{N}]")

		private val DISPLAY_TYPES = listOf(
			ContentType.MANGA,
			ContentType.MANHWA,
			ContentType.MANHUA,
			ContentType.ONE_SHOT,
		)

		private val DEFAULT_CATEGORIES = listOf(
			ReaderCategory(listOf("Action")),
			ReaderCategory(listOf("Fantasy")),
			ReaderCategory(listOf("Romance")),
		)
	}
}
