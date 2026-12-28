package org.koitharu.kotatsu.favourites.ui.list

import org.koitharu.kotatsu.core.ui.util.ReversibleHandle
import org.koitharu.kotatsu.favourites.domain.ShelfSelection
import org.koitharu.kotatsu.favourites.ui.tools.galleryKey
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.core.parser.bundle.ActiveParsers
import org.koitharu.kotatsu.favourites.domain.observeLibraryVisibility
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.flattenLatest
import org.koitharu.kotatsu.favourites.domain.FavoritesListQuickFilter
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel.Companion.ID_TRACKING
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import org.koitharu.kotatsu.history.domain.MarkAsReadUseCase
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.MangaListMapper
import org.koitharu.kotatsu.list.domain.QuickFilterListener
import org.koitharu.kotatsu.list.ui.MangaListViewModel
import org.koitharu.kotatsu.search.domain.ScreenSearchQuery
import org.koitharu.kotatsu.search.ui.suggestion.SearchSuggestionScope
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.favourites.domain.shelfStatusTabs
import org.koitharu.kotatsu.list.ui.model.toErrorState
import org.koitharu.kotatsu.parsers.model.Manga
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.domain.model.LocalManga
import kotlinx.coroutines.flow.SharedFlow

private const val PAGE_SIZE = 32

// Tracking is a combined view, not a stored category that can be edited.
internal fun canEditShelfMembership(categoryId: Long): Boolean = categoryId != ID_TRACKING

// Each query returns a prefix (including pinned titles). Grow it geometrically
// so traversing a big library doesn't remap every previous row every 32 books.
internal fun nextShelfLimit(loaded: Int): Int =
    (loaded.toLong() + loaded.coerceIn(PAGE_SIZE, 512)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

@HiltViewModel
class FavouritesListViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val repository: FavouritesRepository,
	private val mangaListMapper: MangaListMapper,
	private val db: org.koitharu.kotatsu.core.db.MangaDatabase,
	private val markAsReadUseCase: MarkAsReadUseCase,
	quickFilterFactory: FavoritesListQuickFilter.Factory,
	private val screenSearchQuery: ScreenSearchQuery,
	private val appSettings: AppSettings,
	mangaDataRepository: MangaDataRepository,
	@LocalStorageChanges localStorageChanges: SharedFlow<LocalManga?>,
) : MangaListViewModel(appSettings, mangaDataRepository, localStorageChanges, useFavoritesListMode = true), QuickFilterListener {

	val categoryId: Long = savedStateHandle[AppRouter.KEY_ID] ?: NO_ID
	internal val canEditMembership = canEditShelfMembership(categoryId)
	private val quickFilter = quickFilterFactory.create(categoryId)
	private val refreshTrigger = MutableStateFlow(Any())
	internal val statusTabs = if (categoryId == NO_ID || categoryId == ID_TRACKING) shelfStatusTabs else emptyList()

	val appliedFilterOptions: StateFlow<Set<ListFilterOption>> = quickFilter.appliedOptions

	init {
		if (statusTabs.isNotEmpty()) {
			statusTabs.getOrNull(savedStateHandle.get<Int>("statusTab") ?: 0)
				?.takeUnless { it == ListFilterOption.All }?.let { quickFilter.setFilterOption(it, true) }
			appliedFilterOptions.onEach { savedStateHandle["statusTab"] = statusPage(it) }.launchIn(viewModelScope)
		}
	}

	internal fun statusPage(filters: Set<ListFilterOption>) = statusTabs.indexOfFirst { it in filters }.coerceAtLeast(0)

	suspend fun getAvailableFilterOptions(): List<ListFilterOption> = quickFilter.availableOptions()

	suspend fun statusCounts() = withContext(Dispatchers.Default) {
		repository.statusCounts(categoryId == ID_TRACKING, libraryFilters(appliedFilterOptions).first(),
			screenSearchQuery.query(SearchSuggestionScope.FAVOURITES).value)
	}

	var favoritesListMode: ListMode
		get() = appSettings.favoritesListMode
		set(value) {
			appSettings.favoritesListMode = value
		}

	var gridSize: Int
		get() = appSettings.gridSize
		set(value) {
			appSettings.gridSize = value
		}

	var isTitleOverCover: Boolean
		get() = appSettings.isTitleOverCover
		set(value) {
			appSettings.isTitleOverCover = value
		}

	var isGridSpacingIncreased: Boolean
		get() = appSettings.isGridSpacingIncreased
		set(value) {
			appSettings.isGridSpacingIncreased = value
		}

	val sortOrder: StateFlow<ListSortOrder?> = if (categoryId == NO_ID || categoryId == ID_TRACKING) {
		appSettings.observeAsFlow(AppSettings.KEY_FAVORITES_ORDER) {
			allFavoritesSortOrder
		}
	} else {
		repository.observeCategory(categoryId)
			.withErrorHandling()
			.map { it?.order }
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5_000), null)

	private val persistedGenreFilters = appSettings.observeAsFlow(AppSettings.KEY_LIBRARY_GENRE_FILTERS) {
		libraryGenreFilters.mapTo(HashSet()) { ListFilterOption.TagTitle(it) }
	}.stateIn(
		viewModelScope + Dispatchers.Default,
		SharingStarted.WhileSubscribed(5_000),
		appSettings.libraryGenreFilters.mapTo(HashSet()) { ListFilterOption.TagTitle(it) },
	)

	// Only composed pages collect Room. Keep each tab's prefix and scroll range independent.
	private inner class ShelfPage(
		options: Flow<Set<ListFilterOption>>,
		val limit: MutableStateFlow<Int>,
	) {
		val isPaginationReady = AtomicBoolean(false)

		// Group once per list change. Chapter updates do not change gallery membership.
		private val baseRows = combine(
			observeFavorites(options, limit), options, observeListModeWithTriggers(), refreshTrigger,
		) { list, filters, _, _ -> list.mapList(filters) }.distinctUntilChanged()

		private val orderedRows = combine(
			baseRows, appSettings.shelfSelection.map { it.group }.distinctUntilChanged(),
		) { cells, groupGalleries ->
			if (!groupGalleries) return@combine cells
			val groups = linkedMapOf<String, MutableList<ListModel>>()
			cells.forEachIndexed { i, cell ->
				val m = (cell as? MangaGridModel)?.manga
				val group = if (m != null && (galleryKey(m.publicUrl) ?: galleryKey(m.url, m.source.name)) != null) {
					m.source.name + "/" + m.title.trim().lowercase().substringBefore(" · ch. ").trim()
				} else "row:$i"
				groups.getOrPut(group) { mutableListOf() }.add(cell)
			}
			groups.values.flatten()
		}

		// Retain unchanged cell instances across prefix growth as well as badge updates.
		// This state belongs to the single upstream collector created by stateIn.
		private var previousCells: List<ListModel> = emptyList()

		val content = orderedRows.map { cells ->
			val ids = cells.mapNotNull { (it as? MangaGridModel)?.id }
			if (ids.isEmpty()) {
				previousCells = emptyList()
				return@map flowOf(cells)
			}
			val chunks = ids.chunked(500).map { page ->
				db.getFavouritesDao().observeShelf(page).distinctUntilChanged().map { rows -> rows.associateBy { it.mangaId } }
			}
			// The page index is stable for this exact prefix. Never reuse a row across a sort/filter change.
			var rendered: List<ListModel> = emptyList()
			combine(
				combine(chunks) { it.toList() },
				appSettings.observeAsFlow(AppSettings.KEY_SHELF) { libraryLayout }.distinctUntilChanged(),
			) { pages, layout ->
				var bookIndex = 0
				cells.mapIndexed { position, cell ->
					if (cell !is MangaGridModel) return@mapIndexed cell
					val chapter = pages[bookIndex++ / 500][cell.id]
					val prior = rendered.getOrNull(position) as? MangaGridModel
					if (prior != null && prior.layout == layout && prior.shelf == chapter) prior
					else {
						val next = cell.copy(shelf = chapter, layout = layout, isSaved = chapter?.downloaded ?: cell.isSaved)
						val previous = previousCells.getOrNull(position)
						if (previous is MangaGridModel && previous.id == next.id && previous == next) previous else next
					}
				}.also { rendered = it }
			}
		}.flattenLatest().distinctUntilChanged().onEach {
			previousCells = it
			isPaginationReady.set(true)
		}.onCompletion { previousCells = emptyList() }.catch {
			emit(listOf(it.toErrorState(canRetry = false)))
		}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(1_000, 0), listOf(LoadingState()))
	}

	private val pages = statusTabs.ifEmpty { listOf(ListFilterOption.All) }.mapIndexed { index, tab ->
		val options = when {
			statusTabs.isEmpty() -> appliedFilterOptions
			tab == ListFilterOption.All -> flowOf(emptySet<ListFilterOption>())
			else -> flowOf(setOf(tab))
		}
		val key = if (index == 0) "shelfLimit" else "shelfLimit:$index"
		ShelfPage(options, savedStateHandle.getMutableStateFlow(key, PAGE_SIZE))
	}

	internal fun pageContent(index: Int) = pages[index].content

	override val content = if (statusTabs.isEmpty()) pageContent(0) else appliedFilterOptions
		.map { pageContent(statusPage(it)) }.flattenLatest()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(), listOf(LoadingState()))

	override fun onRefresh() {
		refreshTrigger.value = Any()
	}

	override fun onRetry() = Unit

	override fun setFilterOption(option: ListFilterOption, isApplied: Boolean) =
		quickFilter.setFilterOption(option, isApplied)

	override fun toggleFilterOption(option: ListFilterOption) {
		when {
			option is ListFilterOption.All -> quickFilter.clearFilter()
			(categoryId == ID_TRACKING || categoryId == NO_ID) && (option is ListFilterOption.TrackingStatus || option == ListFilterOption.Downloaded) -> {
				if (option in quickFilter.appliedOptions.value) {
					quickFilter.clearFilter()
				} else {
					quickFilter.clearFilter()
					quickFilter.setFilterOption(option, true)
				}
			}

			else -> quickFilter.toggleFilterOption(option)
		}
	}

	override fun clearFilter() {
		screenSearchQuery.clear(SearchSuggestionScope.FAVOURITES)
		appSettings.shelfSelection.value = ShelfSelection()
		appSettings.libraryGenreFilters = emptySet()
		quickFilter.clearFilter()
	}

	fun markAsRead(items: Set<Manga>) {
		launchLoadingJob(Dispatchers.Default) {
			markAsReadUseCase(items)
			onRefresh()
		}
	}

	fun setPinned(ids: Set<Long>, isPinned: Boolean) {
		if (!canEditMembership || ids.isEmpty()) return
		launchJob(Dispatchers.Default) {
			repository.setPinned(ids, categoryId, isPinned)
			onRefresh()
		}
	}

	fun removeFromFavourites(ids: Set<Long>) {
		if (!canEditMembership || ids.isEmpty()) {
			return
		}
		launchJob(Dispatchers.Default) {
			val handle = if (categoryId == NO_ID) {
				repository.removeFromFavourites(ids)
			} else {
				repository.removeFromCategory(categoryId, ids)
			}
			onActionDone.call(ReversibleAction(R.string.removed_from_favourites, handle))
		}
	}

	fun setSortOrder(order: ListSortOrder) {
		if (categoryId == NO_ID || categoryId == ID_TRACKING) {
			appSettings.allFavoritesSortOrder = order
			return
		}
		launchJob {
			repository.setCategoryOrder(categoryId, order)
		}
	}

	fun createCategory(title: String) {
		val trimmed = title.trim()
		if (trimmed.isEmpty()) return
		launchJob(Dispatchers.Default) {
			repository.createCategory(
				title = trimmed,
				sortOrder = ListSortOrder.NEWEST,
				isTrackerEnabled = true,
				isVisibleOnShelf = true,
			)
		}
	}

	fun requestMoreItems() {
		val page = pages[statusPage(appliedFilterOptions.value)]
		if (page.isPaginationReady.compareAndSet(true, false)) {
			page.limit.value = nextShelfLimit(page.limit.value)
		}
	}

	private suspend fun List<Manga>.mapList(
		filters: Set<ListFilterOption>,
	): List<ListModel> {
		if (isEmpty()) {
			// A text filter counts as a filter: the "no favourites yet" copy would otherwise suggest the
			// list is empty rather than that nothing matched.
			val hasFilters = filters.isNotEmpty() || appSettings.libraryGenreFilters.isNotEmpty() ||
				appSettings.shelfSelection.value.count > 0 || screenSearchQuery.query(SearchSuggestionScope.FAVOURITES).value.isNotEmpty()
			val visibility = appSettings.libraryVisibility
			val empty = if (!hasFilters && (visibility.hiddenTypes.isNotEmpty() || visibility.hiddenTitles.isNotEmpty())) {
				EmptyState(
					icon = R.drawable.ic_empty_favourites,
					textPrimary = R.string.nothing_found,
					textSecondary = R.string.tmk_shelf_visibility_hint,
					actionStringRes = if (visibility.hiddenTypes.isEmpty()) R.string.tomeki_hidden_titles else R.string.tmk_review_visibility,
				)
			} else getEmptyState(hasFilters)
			return listOf(empty)
		}
		val pinnedIds = repository.getPinnedIds(categoryId)
		val result = ArrayList<ListModel>(size)
		mangaListMapper.toListModelList(result, this, ListMode.GRID, MangaListMapper.NO_BADGES, pinnedIds)
        return result
	}

	private fun libraryFilters(options: Flow<Set<ListFilterOption>>) = combine(
			options.combineWithSettings(),
			persistedGenreFilters,
			appSettings.observeLibraryVisibility(),
			ActiveParsers.observe(),
			appSettings.shelfSelection,
		) { filters, genres, visibility, _, lens ->
			filters + genres + ListFilterOption.Visibility(lens.applyTo(visibility), shelfRules = lens.rules) +
				listOfNotNull(lens.source?.let { ListFilterOption.Source(it) })
		}

	fun hideTitles(ids: Set<Long>) {
		val added = ids - appSettings.hiddenLibraryTitles
		appSettings.hiddenLibraryTitles = appSettings.hiddenLibraryTitles + added
		onActionDone.call(ReversibleAction(R.string.hidden_from_shelf, ReversibleHandle {
			appSettings.hiddenLibraryTitles = appSettings.hiddenLibraryTitles - added
		}))
	}

	private fun observeFavorites(options: Flow<Set<ListFilterOption>>, limit: StateFlow<Int>) = if (categoryId == NO_ID || categoryId == ID_TRACKING) {
		combine(
			sortOrder.filterNotNull(),
			libraryFilters(options),
			limit,
			screenSearchQuery.query(SearchSuggestionScope.FAVOURITES),
		) { order, filters, limit, searchQuery ->
			repository.observeAll(categoryId, order, filters, limit, searchQuery)
		}.flattenLatest()
	} else {
		combine(
			libraryFilters(options),
			limit,
			screenSearchQuery.query(SearchSuggestionScope.FAVOURITES),
		) { filters, limit, searchQuery ->
			repository.observeAll(categoryId, filters, limit, searchQuery)
		}.flattenLatest()
	}

	private fun getEmptyState(hasFilters: Boolean) = if (hasFilters) {
		EmptyState(
			icon = R.drawable.ic_empty_favourites,
			textPrimary = R.string.nothing_found,
			textSecondary = R.string.no_matches_filter,
			actionStringRes = R.string.reset_filter,
		)
	} else {
		EmptyState(
			icon = R.drawable.ic_empty_favourites,
			textPrimary = R.string.empty_shelf_title,
			textSecondary = when (categoryId) {
				NO_ID -> R.string.empty_shelf_body
				ID_TRACKING -> R.string.scrobbling_empty_hint
				else -> R.string.favourites_category_empty
			},
			actionStringRes = R.string.find_title,
		)
	}
}
