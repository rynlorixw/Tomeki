package org.koitharu.kotatsu.search.domain

import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.favourites.ui.tools.galleryKey
import org.koitharu.kotatsu.favourites.domain.observeLibraryVisibility
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.ensureActive
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import android.app.SearchManager
import android.content.Context
import android.provider.SearchRecentSuggestions
import dagger.Reusable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toEntity
import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.core.db.entity.toMangaTag
import org.koitharu.kotatsu.core.db.entity.toMangaTagsList
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel.Companion.ID_BOOKMARKS
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel.Companion.ID_LOCAL
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel.Companion.ID_TRACKING
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.favourites.data.toFavouriteCategory
import org.koitharu.kotatsu.favourites.data.toManga
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.model.MangaSource as mangaSourceOf
import org.koitharu.kotatsu.search.ui.suggestion.SearchSuggestionScope
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.util.levenshteinDistance
import org.koitharu.kotatsu.parsers.util.mapToSet
import org.koitharu.kotatsu.search.ui.MangaSuggestionsProvider
import javax.inject.Inject

@Reusable
/** How many of a screen's sources to consider when suggesting names to filter by. */
private const val SOURCE_SCAN_LIMIT = 64

class MangaSearchRepository @Inject constructor(
	private val db: MangaDatabase,
	private val sourcesRepository: MangaSourcesRepository,
	@ApplicationContext private val context: Context,
	private val recentSuggestions: SearchRecentSuggestions,
	private val settings: AppSettings,
	private val localMangaRepository: LocalMangaRepository,
) {

	/**
	 * Source and list names on the current screen that match what is being typed, offered so the user
	 * can filter by "MangaDex" or by one of their own lists without knowing the exact spelling.
	 */
	/**
	 * Sources present on the current screen whose name matches what is being typed, so the user can
	 * filter by source without knowing its exact spelling.
	 */
	suspend fun getScopedSources(
		query: String,
		scope: SearchSuggestionScope,
		limit: Int,
	): List<MangaSource> {
		if (scope == SearchSuggestionScope.ALL) {
			return emptyList()
		}
		val names = when (scope) {
			SearchSuggestionScope.HISTORY -> db.getHistoryDao().findPopularSources(SOURCE_SCAN_LIMIT)
			SearchSuggestionScope.FAVOURITES -> db.getFavouritesDao().findPopularSources(SOURCE_SCAN_LIMIT)
			SearchSuggestionScope.ALL -> emptyList()
		}
		return names.asSequence()
			.map { mangaSourceOf(it) }
			.filter { query.isEmpty() || it.getTitle(context).contains(query, ignoreCase = true) }
			.take(limit)
			.toList()
	}

	/**
	 * `true` when the typed text is the word for favourites itself, rather than the name of one list.
	 * Matched against the localised string so it works in whatever language the app is running in.
	 */
	fun matchesFavouritesKeyword(query: String): Boolean {
		if (query.length < 3) {
			return false
		}
		return context.getString(R.string.favourites).contains(query, ignoreCase = true)
	}

	suspend fun getAllCategories(): List<FavouriteCategory> = db.getFavouriteCategoriesDao()
		.findAll()
		.map { it.toFavouriteCategory() }

	/**
	 * Favourite lists whose name matches what is being typed. Offered on History too, so "show me what
	 * I read out of this list" works from either screen.
	 */
	suspend fun getScopedCategories(
		query: String,
		scope: SearchSuggestionScope,
		limit: Int,
	): List<FavouriteCategory> {
		if (scope == SearchSuggestionScope.ALL) {
			return emptyList()
		}
		return db.getFavouriteCategoriesDao().findAll()
			.asSequence()
			.map { it.toFavouriteCategory() }
			.filter { query.isEmpty() || it.title.contains(query, ignoreCase = true) }
			.take(limit)
			.toList()
	}

	/**
	 * Manga suggestions restricted to one screen's contents, matching title, source or list name.
	 * [SearchSuggestionScope.ALL] falls through to the library-wide lookup.
	 */
	suspend fun getMangaSuggestion(
		query: String,
		limit: Int,
		source: MangaSource?,
		scope: SearchSuggestionScope,
	): List<Manga> {
		if (scope == SearchSuggestionScope.ALL || query.isEmpty()) {
			return getMangaSuggestion(query, limit, source)
		}
		val pattern = "%$query%"
		val entities = when (scope) {
			SearchSuggestionScope.HISTORY -> db.getHistoryDao().filter(pattern, limit)
			SearchSuggestionScope.FAVOURITES -> db.getFavouritesDao().filter(pattern, limit)
			SearchSuggestionScope.ALL -> return getMangaSuggestion(query, limit, source)
		}
		return entities.asSequence()
			.filterNot { settings.isNsfwContentDisabled && it.manga.isNsfw }
			.map { it.toManga() }
			.sortedBy { it.title.levenshteinDistance(query) }
			.toList()
	}

	data class LibrarySearchSection(
		val id: Long, val title: String, val items: List<Manga>, val total: Int = items.size,
	)

	class LibraryIndex(val books: Map<Long, Manga>, val sections: Map<Long,List<Long>>) {
		internal val text = java.util.concurrent.ConcurrentHashMap<Long, LibraryText>()
		internal val galleries = java.util.concurrent.ConcurrentHashMap<Long, String>()
	}

	fun observeIndex() = combine(
		db.getMangaDao().observeSearchBooks(), settings.observeLibraryVisibility(),
		settings.observeAsFlow(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled },
	) { rows, visibility, matureBlocked ->
		val books = rows.asSequence().map { it.toManga() }
			.filterNot { visibility.isHidden(it) || matureBlocked && it.isNsfw() }
			.associateBy { it.id }
		val sections = db.getFavouritesDao().activeMemberships().sortedByDescending { it.createdAt }
			.groupBy({ it.categoryId }, { it.mangaId })
		LibraryIndex(books, sections)
	}

	private suspend fun rank(books: Collection<Manga>, query: String, index: LibraryIndex? = null): List<Manga> {
		if (query.isBlank()) return books.toList()
		val lookup = LibraryMatch(query)
		val labels = HashMap<String, String>()
		val buckets = List(6) { ArrayList<Manga>() }
		val near = ArrayList<Manga>()
		val job = currentCoroutineContext()
		for ((i, book) in books.withIndex()) {
			if (i % 64 == 0) job.ensureActive()
			if (lookup.usesGallery) {
				val gallery = index?.galleries?.get(book.id) ?: (
					galleryKey(book.publicUrl) ?: galleryKey(book.url, book.source.name).orEmpty()
				).also { index?.galleries?.put(book.id, it) }
				if (lookup.matchesGallery(gallery)) {
					buckets[0].add(book)
					continue
				}
			}
			val fields = index?.text?.get(book.id) ?: LibraryText(
				book.title, book.altTitles, book.authors.asSequence() + book.tags.asSequence().map { it.title } +
					labels.getOrPut(book.source.name) { book.source.getTitle(context) },
			).also { index?.text?.put(book.id, it) }
			val score = lookup.score(fields)
			if (score != null) buckets[score].add(book)
			else if (near.size < 12 && lookup.near(fields.title)) near.add(book)
		}
		return if (buckets.all { it.isEmpty() }) near else buckets.flatten()
	}

	private suspend fun loadBooks(list: List<Manga>): List<Manga> {
		if (list.isEmpty()) return emptyList()
		val loaded = list.map { it.id }.chunked(400).flatMap { db.getMangaDao().searchBooksById(it) }
			.associate { it.manga.id to it.toManga() }
		return list.mapNotNull { loaded[it.id] }
	}

	suspend fun suggestions(index: LibraryIndex, text: String): List<Manga> =
		loadBooks(rank(index.books.values, text, index).take(3))

	/** Batch visible rows once across categories, even if a title belongs to many. */
	suspend fun getLibrarySearchSections(
		query: String, selectedSectionIds: Set<Long>, index: LibraryIndex, perSectionLimit: Int,
		categories: List<FavouriteCategory>,
	): List<LibrarySearchSection> {
		val includeAll = selectedSectionIds.isEmpty()
		val sections = ArrayList<LibrarySearchSection>()
		if (!includeAll && selectedSectionIds.all { it < 0L }) return emptyList()
		val matches = if (query.isBlank()) null else rank(index.books.values, query, index)
		fun section(id: Long, name: String, ids: List<Long>) {
			val items = if (matches == null) ids.mapNotNull(index.books::get) else {
				val allowed = ids.toHashSet()
				matches.filter { it.id in allowed }
			}
			if (items.isNotEmpty()) sections.add(LibrarySearchSection(id, name, items.take(perSectionLimit), items.size))
		}
		for (cat in categories) {
			currentCoroutineContext().ensureActive()
			if (includeAll || cat.id in selectedSectionIds) section(cat.id, cat.title, index.sections[cat.id].orEmpty())
		}
		if (0L in selectedSectionIds) {
			section(0L, context.getString(R.string.all_favourites), categories.flatMap { index.sections[it.id].orEmpty() }.distinct())
		}
		val visible = loadBooks(sections.flatMap { it.items }.distinctBy { it.id }).associateBy { it.id }
		return sections.map { section -> section.copy(items = section.items.mapNotNull { visible[it.id] }) }
	}

	/** Optional slower collections must never hold up the first Library results. */
	suspend fun additionalSearchSections(
		query: String, selected: Set<Long>, limit: Int,
		publish: suspend (LibrarySearchSection) -> Unit,
	) {
		val visibility = settings.libraryVisibility
		val matureBlocked = settings.isNsfwContentDisabled
		suspend fun section(id: Long, label: Int, enabled: Boolean, read: suspend () -> List<Manga>) {
			if (!enabled || (selected.isNotEmpty() && id !in selected)) return
			val name = context.getString(label)
			val result = runCatchingCancellable {
				val items = rank(read().filterNot { visibility.isHidden(it) || matureBlocked && it.isNsfw() }, query)
				val page = items.take(limit)
				LibrarySearchSection(id, name, if (id == ID_TRACKING) loadBooks(page) else page, items.size)
			}.getOrElse {
				LibrarySearchSection(id, context.getString(R.string.tmk_shelf_section_error, name), emptyList())
			}
			if (result.items.isNotEmpty() || result.title != name) publish(result)
		}
		section(ID_TRACKING, R.string.tracking, settings.isTrackingTabVisible) {
			db.getMangaDao().observeTrackedSearchBooks().first().map { it.toManga() }
		}
		section(ID_LOCAL, R.string.on_device, settings.isLocalTabVisible) {
			localMangaRepository.getList(0, null, null)
		}
		section(ID_BOOKMARKS, R.string.bookmarks, settings.isBookmarksTabVisible) {
			db.getBookmarksDao().observe().first().keys.map { it.toManga() }
		}
	}

	suspend fun getMangaSuggestion(query: String, limit: Int, source: MangaSource?): List<Manga> = when {
		query.isEmpty() -> db.getSuggestionDao().getTopManga(limit)
		source != null -> db.getMangaDao().searchByTitle("%$query%", source.name, limit)
		else -> db.getMangaDao().searchByTitle("%$query%", limit)
	}.let {
		if (settings.isNsfwContentDisabled) it.filterNot { x -> x.manga.isNsfw } else it
	}.map {
		it.toManga()
	}.filterNot(settings.libraryVisibility::isHidden).sortedBy { x ->
		x.title.levenshteinDistance(query)
	}

	suspend fun getQuerySuggestion(
		query: String,
		limit: Int,
	): List<String> = withContext(Dispatchers.IO) {
		context.contentResolver.query(
			MangaSuggestionsProvider.QUERY_URI,
			arrayOf(SearchManager.SUGGEST_COLUMN_QUERY),
			"${SearchManager.SUGGEST_COLUMN_QUERY} LIKE ?",
			arrayOf("%$query%"),
			"date DESC",
		)?.use { cursor ->
			val count = minOf(cursor.count, limit)
			if (count == 0) {
				return@withContext emptyList()
			}
			val result = ArrayList<String>(count)
			if (cursor.moveToFirst()) {
				val index = cursor.getColumnIndexOrThrow(SearchManager.SUGGEST_COLUMN_QUERY)
				do {
					result += cursor.getString(index)
				} while (currentCoroutineContext().isActive && cursor.moveToNext())
			}
			result
		}.orEmpty()
	}

	suspend fun getQueryHintSuggestion(
		query: String,
		limit: Int,
	): List<String> {
		if (query.isEmpty()) {
			return emptyList()
		}
		val titles = db.getSuggestionDao().getTitles("$query%")
		if (titles.isEmpty()) {
			return emptyList()
		}
		return titles.shuffled().take(limit)
	}

	suspend fun getAuthorsSuggestion(
		query: String,
		limit: Int,
	): List<String> {
		if (query.isEmpty()) {
			return emptyList()
		}
		return db.getMangaDao().findAuthors("$query%", limit)
	}

	suspend fun getTagsSuggestion(query: String, limit: Int, source: MangaSource?): List<MangaTag> {
		return when {
			query.isNotEmpty() && source != null -> db.getTagsDao()
				.findTags(source.name, "%$query%", limit)

			query.isNotEmpty() -> db.getTagsDao().findTags("%$query%", limit)
			source != null -> db.getTagsDao().findPopularTags(source.name, limit)
			else -> db.getTagsDao().findPopularTags(limit)
		}.toMangaTagsList()
	}

	suspend fun getTagsSuggestion(tags: Set<MangaTag>): List<MangaTag> {
		val ids = tags.mapToSet { it.toEntity().id }
		return if (ids.size == 1) {
			db.getTagsDao().findRelatedTags(ids.first())
		} else {
			db.getTagsDao().findRelatedTags(ids)
		}.mapNotNull { x ->
			if (x.id in ids) null else x.toMangaTag()
		}
	}

	suspend fun getRareTags(source: MangaSource, limit: Int): List<MangaTag> {
		return db.getTagsDao().findRareTags(source.name, limit).toMangaTagsList()
	}

	suspend fun getTopTags(source: MangaSource, limit: Int): List<MangaTag> {
		return db.getTagsDao().findPopularTags(source.name, limit).toMangaTagsList()
	}

	suspend fun getSourcesSuggestion(limit: Int): List<MangaSource> = sourcesRepository.getTopSources(limit)

	fun getSourcesSuggestion(query: String, limit: Int): List<MangaSource> {
		if (query.length < 3) {
			return emptyList()
		}
		val skipNsfw = settings.isNsfwContentDisabled
		val sources = sourcesRepository.allMangaSources
			.filter { x ->
				(x.contentType != ContentType.HENTAI || !skipNsfw) && x.title.contains(query, ignoreCase = true)
			}
		return if (limit == 0) {
			sources
		} else {
			sources.take(limit)
		}
	}

	fun saveSearchQuery(query: String) {
		recentSuggestions.saveRecentQuery(query, null)
	}

	suspend fun clearSearchHistory(): Unit = withContext(Dispatchers.IO) {
		recentSuggestions.clearHistory()
	}

	suspend fun deleteSearchQuery(query: String) = withContext(Dispatchers.IO) {
		context.contentResolver.delete(
			MangaSuggestionsProvider.URI,
			"display1 = ?",
			arrayOf(query),
		)
	}

	suspend fun getSearchHistoryCount(): Int = withContext(Dispatchers.IO) {
		context.contentResolver.query(
			MangaSuggestionsProvider.QUERY_URI,
			arrayOf(SearchManager.SUGGEST_COLUMN_QUERY),
			null,
			arrayOfNulls(1),
			null,
		)?.use { cursor -> cursor.count } ?: 0
	}

    suspend fun getAuthors(source: MangaSource, limit: Int): List<String> {
        return db.getMangaDao().findAuthorsBySource(source.name, limit)
    }
}
