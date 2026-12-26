package org.koitharu.kotatsu.favourites.domain

import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel.Companion.ID_TRACKING
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.MangaListQuickFilter
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

internal val shelfStatusTabs = listOf(
	ListFilterOption.All,
	ListFilterOption.TrackingStatus(ScrobblingStatus.READING),
	ListFilterOption.TrackingStatus(ScrobblingStatus.PLANNED),
	ListFilterOption.TrackingStatus(ScrobblingStatus.COMPLETED),
	ListFilterOption.TrackingStatus(ScrobblingStatus.ON_HOLD),
	ListFilterOption.TrackingStatus(ScrobblingStatus.RE_READING),
	ListFilterOption.TrackingStatus(ScrobblingStatus.DROPPED),
	ListFilterOption.Downloaded,
)

class FavoritesListQuickFilter @AssistedInject constructor(
	@Assisted private val categoryId: Long,
	private val settings: AppSettings,
	private val repository: FavouritesRepository,
	networkState: NetworkState,
) : MangaListQuickFilter(settings) {

	override val isAlwaysShown: Boolean
		get() = categoryId == ID_TRACKING || categoryId == NO_ID

	override fun isOptionChecked(
		option: ListFilterOption,
		selectedOptions: Set<ListFilterOption>,
	): Boolean = if (option is ListFilterOption.All) {
		selectedOptions.isEmpty()
	} else {
		super.isOptionChecked(option, selectedOptions)
	}

	override suspend fun getAvailableFilterOptions(): List<ListFilterOption> = buildList {
		if (categoryId == ID_TRACKING || categoryId == NO_ID) {
			addAll(shelfStatusTabs)
			return@buildList
		}
		add(ListFilterOption.All)
		add(ListFilterOption.Macro.UNREAD)
		add(ListFilterOption.Downloaded)
		if (settings.isTrackerEnabled) {
			add(ListFilterOption.Macro.NEW_CHAPTERS)
		}
		add(ListFilterOption.Macro.ONGOING)
		add(ListFilterOption.Macro.COMPLETED)
	}

	@AssistedFactory
	interface Factory {

		fun create(categoryId: Long): FavoritesListQuickFilter
	}
}
