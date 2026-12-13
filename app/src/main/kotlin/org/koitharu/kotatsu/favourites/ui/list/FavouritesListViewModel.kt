package org.koitharu.kotatsu.favourites.ui.list

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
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
import org.koitharu.kotatsu.list.ui.model.QuickFilter
import org.koitharu.kotatsu.list.ui.model.toErrorState
import org.koitharu.kotatsu.parsers.model.Manga
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.domain.model.LocalManga
import kotlinx.coroutines.flow.SharedFlow

private const val PAGE_SIZE = 32

@HiltViewModel
class FavouritesListViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val repository: FavouritesRepository,
	private val mangaListMapper: MangaListMapper,
	private val markAsReadUseCase: MarkAsReadUseCase,
	quickFilterFactory: FavoritesListQuickFilter.Factory,
	private val screenSearchQuery: ScreenSearchQuery,
	private val appSettings: AppSettings,
	mangaDataRepository: MangaDataRepository,
	@LocalStorageChanges localStorageChanges: SharedFlow<LocalManga?>,
) : MangaListViewModel(appSettings, mangaDataRepository, localStorageChanges, useFavoritesListMode = true), QuickFilterListener {

	val categoryId: Long = savedStateHandle[AppRouter.KEY_ID] ?: NO_ID
	private val quickFilter = quickFilterFactory.create(categoryId)
	private val refreshTrigger = MutableStateFlow(Any())
	private val limit = MutableStateFlow(PAGE_SIZE)
	private val isPaginationReady = AtomicBoolean(false)

	val appliedFilterOptions: StateFlow<Set<ListFilterOption>> = quickFilter.appliedOptions

	suspend fun getAvailableFilterOptions(): List<ListFilterOption> = quickFilter.availableOptions()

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

	override val content = combine(
		observeFavorites(),
		quickFilter.appliedOptions,
		observeListModeWithTriggers(),
		refreshTrigger,
	) { list, filters, mode, _ ->
		list.mapList(mode, filters)
	}.distinctUntilChanged().onEach {
		isPaginationReady.set(true)
	}.catch {
		emit(listOf(it.toErrorState(canRetry = false)))
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(5_000), listOf(LoadingState()))

	override fun onRefresh() {
		refreshTrigger.value = Any()
	}

	override fun onRetry() = Unit

	override fun setFilterOption(option: ListFilterOption, isApplied: Boolean) =
		quickFilter.setFilterOption(option, isApplied)

	override fun toggleFilterOption(option: ListFilterOption) {
		when {
			option is ListFilterOption.All -> quickFilter.clearFilter()
			(categoryId == ID_TRACKING || categoryId == NO_ID) && option is ListFilterOption.TrackingStatus -> {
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
		launchJob(Dispatchers.Default) {
			repository.setPinned(ids, categoryId, isPinned)
			onRefresh()
		}
	}

	fun removeFromFavourites(ids: Set<Long>) {
		if (ids.isEmpty()) {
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
		if (isPaginationReady.compareAndSet(true, false)) {
			limit.value += PAGE_SIZE
		}
	}

	private suspend fun List<Manga>.mapList(
		mode: ListMode,
		filters: Set<ListFilterOption>,
	): List<ListModel> {
		val headerChipBar = if (categoryId == ID_TRACKING || categoryId == NO_ID) {
			quickFilter.filterItem(filters)
		} else {
			null
		}
		if (isEmpty()) {
			// A text filter counts as a filter: the "no favourites yet" copy would otherwise suggest the
			// list is empty rather than that nothing matched.
			val hasFilters = filters.isNotEmpty() || screenSearchQuery.query(SearchSuggestionScope.FAVOURITES).value.isNotEmpty()
			return if (!hasFilters) {
				listOfNotNull(headerChipBar, getEmptyState(hasFilters = false))
			} else {
				listOfNotNull(headerChipBar, getEmptyState(hasFilters = true))
			}
		}
		val pinnedIds = repository.getPinnedIds(categoryId)
		val result = ArrayList<ListModel>(size + 1)
		headerChipBar?.let(result::add)
		mangaListMapper.toListModelList(result, this, mode, MangaListMapper.NO_FAVORITE, pinnedIds)
		return result
	}

	private val libraryFilters
		get() = combine(
			quickFilter.appliedOptions.combineWithSettings(),
			persistedGenreFilters,
			appSettings.observeLibraryVisibility(),
			ActiveParsers.observe(),
		) { filters, genres, visibility, _ ->
			filters + genres + ListFilterOption.Visibility(visibility)
		}

	fun hideTitles(ids: Set<Long>) {
		appSettings.hiddenLibraryTitles = appSettings.hiddenLibraryTitles + ids
	}

	private fun observeFavorites() = if (categoryId == NO_ID || categoryId == ID_TRACKING) {
		combine(
			sortOrder.filterNotNull(),
			libraryFilters,
			limit,
			screenSearchQuery.query(SearchSuggestionScope.FAVOURITES),
		) { order, filters, limit, searchQuery ->
			isPaginationReady.set(false)
			repository.observeAll(categoryId, order, filters, limit, searchQuery)
		}.flattenLatest()
	} else {
		combine(
			libraryFilters,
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
			textSecondary = R.string.text_empty_holder_secondary_filtered,
			actionStringRes = R.string.reset_filter,
		)
	} else {
		EmptyState(
			icon = R.drawable.ic_empty_favourites,
			textPrimary = R.string.text_empty_holder_primary,
			textSecondary = when (categoryId) {
				NO_ID -> R.string.you_have_not_favourites_yet
				ID_TRACKING -> R.string.scrobbling_empty_hint
				else -> R.string.favourites_category_empty
			},
			actionStringRes = 0,
		)
	}
}
