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
			add(ListFilterOption.All)
			add(ListFilterOption.TrackingStatus(ScrobblingStatus.READING))
			add(ListFilterOption.TrackingStatus(ScrobblingStatus.PLANNED))
			add(ListFilterOption.TrackingStatus(ScrobblingStatus.COMPLETED))
			add(ListFilterOption.TrackingStatus(ScrobblingStatus.ON_HOLD))
			if (categoryId == ID_TRACKING) {
				add(ListFilterOption.TrackingStatus(ScrobblingStatus.RE_READING))
			}
			add(ListFilterOption.TrackingStatus(ScrobblingStatus.DROPPED))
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
