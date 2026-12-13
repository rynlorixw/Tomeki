package org.koitharu.kotatsu.favourites.ui.categories

import androidx.collection.LongSet
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.requireValue
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.domain.model.Cover
import org.koitharu.kotatsu.favourites.ui.categories.adapter.AllCategoriesListModel
import org.koitharu.kotatsu.favourites.ui.categories.adapter.CategoryListModel
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import javax.inject.Inject

@HiltViewModel
class FavouritesCategoriesViewModel @Inject constructor(
	private val repository: FavouritesRepository,
	private val settings: AppSettings,
) : BaseViewModel() {

	private var commitJob: Job? = null
	private val isActionsEnabled = MutableStateFlow(true)

	private val specialVisibility = combine(
		settings.observeAsFlow(AppSettings.KEY_ALL_FAVOURITES_VISIBLE) { isAllFavouritesVisible },
		settings.observeAsFlow(AppSettings.KEY_TRACKING_TAB_VISIBLE) { isTrackingTabVisible },
		settings.observeAsFlow(AppSettings.KEY_LOCAL_TAB_VISIBLE) { isLocalTabVisible },
		settings.observeAsFlow(AppSettings.KEY_BOOKMARKS_TAB_VISIBLE) { isBookmarksTabVisible },
	) { showAll, showTracking, showLocal, showBookmarks ->
		SpecialTabVisibility(showAll, showTracking, showLocal, showBookmarks)
	}

	val content = combine(
		repository.observeCategoriesWithCovers(),
		observeAllCategories(),
		specialVisibility,
		isActionsEnabled,
	) { cats, all, visibility, hasActions ->
		cats.toUiList(all, visibility, hasActions)
	}.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, listOf(LoadingState()))

	fun deleteCategories(ids: Set<Long>) {
		launchJob(Dispatchers.Default) {
			val customIds = ids.filter { it > 0L }
			if (customIds.isNotEmpty()) {
				repository.removeCategories(customIds)
			}
			for (id in ids) {
				if (id <= 0L) {
					setSpecialCategoryVisible(id, false)
				}
			}
		}
	}

	fun toggleSpecialCategoryVisible(id: Long) {
		when (id) {
			FavouritesContainerViewModel.ID_TRACKING -> settings.isTrackingTabVisible = !settings.isTrackingTabVisible
			FavouritesContainerViewModel.ID_LOCAL -> settings.isLocalTabVisible = !settings.isLocalTabVisible
			FavouritesContainerViewModel.ID_BOOKMARKS -> settings.isBookmarksTabVisible = !settings.isBookmarksTabVisible
			else -> settings.isAllFavouritesVisible = !settings.isAllFavouritesVisible
		}
	}

	fun setSpecialCategoryVisible(id: Long, isVisible: Boolean) {
		when (id) {
			FavouritesContainerViewModel.ID_TRACKING -> settings.isTrackingTabVisible = isVisible
			FavouritesContainerViewModel.ID_LOCAL -> settings.isLocalTabVisible = isVisible
			FavouritesContainerViewModel.ID_BOOKMARKS -> settings.isBookmarksTabVisible = isVisible
			else -> settings.isAllFavouritesVisible = isVisible
		}
	}

	fun getLibrarySortChips(): Set<String> = settings.librarySortChips

	fun setLibrarySortChips(chips: Set<String>) {
		settings.librarySortChips = chips
	}

	fun isEmpty(): Boolean = content.value.none { it is CategoryListModel }

	fun saveOrder(snapshot: List<ListModel>) {
		val prevJob = commitJob
		commitJob = launchJob {
			prevJob?.cancelAndJoin()
			val ids = snapshot.mapNotNullTo(ArrayList(snapshot.size)) {
				(it as? CategoryListModel)?.category?.id
			}
			if (ids.isNotEmpty()) {
				repository.reorderCategories(ids)
			}
		}
	}

	fun setIsVisible(ids: Set<Long>, isVisible: Boolean) {
		launchJob(Dispatchers.Default) {
			for (id in ids) {
				if (id > 0L) {
					repository.updateCategory(id, isVisible)
				} else {
					setSpecialCategoryVisible(id, isVisible)
				}
			}
		}
	}

	fun setActionsEnabled(value: Boolean) {
		isActionsEnabled.value = value
	}

	fun getSpecialCategories(ids: LongSet): List<AllCategoriesListModel> {
		val items = content.requireValue()
		return items.mapNotNull { item ->
			(item as? AllCategoriesListModel)?.takeIf { it.id in ids }
		}
	}

	fun getCategories(ids: LongSet): ArrayList<FavouriteCategory> {
		val items = content.requireValue()
		return items.mapNotNullTo(ArrayList(ids.size)) { item ->
			(item as? CategoryListModel)?.category?.takeIf { it.id in ids }
		}
	}

	private fun Map<FavouriteCategory, List<Cover>>.toUiList(
		allFavorites: Pair<Int, List<Cover>>,
		visibility: SpecialTabVisibility,
		hasActions: Boolean,
	): List<ListModel> {
		val result = ArrayList<ListModel>(size + 4)
		result.add(
			AllCategoriesListModel(
				id = 0L,
				titleResId = R.string.all_favourites,
				mangaCount = allFavorites.first,
				covers = allFavorites.second,
				isVisible = visibility.showAll,
				isActionsEnabled = hasActions,
			),
		)
		mapTo(result) { (category, covers) ->
			CategoryListModel(
				mangaCount = covers.size,
				covers = covers.take(3),
				category = category,
				isActionsEnabled = hasActions,
				isTrackerEnabled = settings.isTrackerEnabled && AppSettings.TRACK_FAVOURITES in settings.trackSources,
			)
		}
		result.add(
			AllCategoriesListModel(
				id = FavouritesContainerViewModel.ID_TRACKING,
				titleResId = R.string.tracking,
				mangaCount = 0,
				covers = emptyList(),
				isVisible = visibility.showTracking,
				isActionsEnabled = hasActions,
			),
		)
		result.add(
			AllCategoriesListModel(
				id = FavouritesContainerViewModel.ID_LOCAL,
				titleResId = R.string.on_device,
				mangaCount = 0,
				covers = emptyList(),
				isVisible = visibility.showLocal,
				isActionsEnabled = hasActions,
			),
		)
		result.add(
			AllCategoriesListModel(
				id = FavouritesContainerViewModel.ID_BOOKMARKS,
				titleResId = R.string.bookmarks,
				mangaCount = 0,
				covers = emptyList(),
				isVisible = visibility.showBookmarks,
				isActionsEnabled = hasActions,
			),
		)
		return result
	}

	private data class SpecialTabVisibility(
		val showAll: Boolean,
		val showTracking: Boolean,
		val showLocal: Boolean,
		val showBookmarks: Boolean,
	)

	private fun observeAllCategories(): Flow<Pair<Int, List<Cover>>> {
		return settings.observeAsFlow(AppSettings.KEY_FAVORITES_ORDER) {
			allFavoritesSortOrder
		}.mapLatest { order ->
			repository.getAllFavoritesCovers(order, limit = 3)
		}.combine(repository.observeMangaCount()) { covers, count ->
			count to covers
		}
	}
}
