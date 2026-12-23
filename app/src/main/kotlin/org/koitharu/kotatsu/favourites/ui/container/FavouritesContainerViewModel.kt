package org.koitharu.kotatsu.favourites.ui.container

import kotlinx.coroutines.flow.shareIn
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.ui.util.ReversibleAction
import org.koitharu.kotatsu.core.ui.util.ReversibleHandle
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import javax.inject.Inject

@HiltViewModel
class FavouritesContainerViewModel @Inject constructor(
	private val settings: AppSettings,
	private val favouritesRepository: FavouritesRepository,
) : BaseViewModel() {

	val onActionDone = MutableEventFlow<ReversibleAction>()

	private val categoriesStateFlow = favouritesRepository.observeCategoriesForLibrary()
		.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

	val selectedPage = MutableStateFlow(0)

	val categories = combine(
		categoriesStateFlow.filterNotNull(),
		observeAllFavouritesVisibility(),
		settings.observeAsFlow(AppSettings.KEY_TRACKING_TAB_VISIBLE) { isTrackingTabVisible },
		settings.observeAsFlow(AppSettings.KEY_LOCAL_TAB_VISIBLE) { isLocalTabVisible },
		settings.observeAsFlow(AppSettings.KEY_BOOKMARKS_TAB_VISIBLE) { isBookmarksTabVisible },
	) { list, showAll, showTracking, showLocal, showBookmarks ->
		list.toUi(showAll, showTracking, showLocal, showBookmarks)
	}.shareIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, replay = 1)

	private val currentCategory = combine(selectedPage, categories, categoriesStateFlow) { page, tabs, entries ->
		val id = tabs.getOrNull(page)?.id
		entries?.firstOrNull { it.id == id }
	}

	val shelfSummary = combine(
		settings.observeAsFlow(AppSettings.KEY_FAVORITES_ORDER) { allFavoritesSortOrder },
		settings.observeAsFlow(AppSettings.KEY_LIBRARY_GENRE_FILTERS) { libraryGenreFilters.size },
		settings.shelfSelection, currentCategory,
	) { order, genres, lens, category -> (category?.order ?: order).titleResId to genres + lens.count }

	val isEmpty = categories.map { it.isEmpty() }
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, false)

	private fun List<FavouriteCategory>.toUi(
		showAll: Boolean,
		showTracking: Boolean,
		showLocal: Boolean,
		showBookmarks: Boolean,
	): List<FavouriteTabModel> {
		val result = ArrayList<FavouriteTabModel>(size + 4)
		if (showAll) {
			result.add(FavouriteTabModel(NO_ID, null))
		}
		mapTo(result) { FavouriteTabModel(it.id, it.title) }
		if (showTracking) {
			result.add(FavouriteTabModel(ID_TRACKING, null))
		}
		if (showLocal) {
			result.add(FavouriteTabModel(ID_LOCAL, null))
		}
		if (showBookmarks) {
			result.add(FavouriteTabModel(ID_BOOKMARKS, null))
		}
		return result
	}

	companion object {
		const val ID_LOCAL = -2L
		const val ID_BOOKMARKS = -3L
		const val ID_TRACKING = -4L
	}

	fun hide(categoryId: Long) {
		launchJob(Dispatchers.Default) {
			if (categoryId == NO_ID) {
				settings.isAllFavouritesVisible = false
			} else {
				favouritesRepository.updateCategory(categoryId, isVisibleInLibrary = false)
				val reverse = ReversibleHandle {
					favouritesRepository.updateCategory(categoryId, isVisibleInLibrary = true)
				}
				onActionDone.call(ReversibleAction(R.string.category_hidden_done, reverse))
			}
		}
	}

	fun deleteCategory(categoryId: Long) {
		launchJob(Dispatchers.Default) {
			favouritesRepository.removeCategories(setOf(categoryId))
		}
	}

	private fun observeAllFavouritesVisibility() = settings.observeAsFlow(
		key = AppSettings.KEY_ALL_FAVOURITES_VISIBLE,
		valueProducer = { isAllFavouritesVisible },
	)
}
