package org.koitharu.kotatsu.main.ui.dashboard

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.parser.MangaLinkResolver
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.domain.observeLibraryVisibility
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.stats.data.StatsRepository
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import javax.inject.Inject

@HiltViewModel
class DashboardViewModel @Inject constructor(
	history: HistoryRepository,
	private val favourites: FavouritesRepository,
	stats: StatsRepository,
	private val settings: AppSettings,
	private val linkResolver: MangaLinkResolver,
) : ViewModel() {

	private val sharing = SharingStarted.WhileSubscribed(5_000)
	private val visibility = settings.observeLibraryVisibility()
	private val hideMature = settings.observeAsFlow(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled }

	val resume = hideMature.flatMapLatest { hide ->
		history.observeContinueReading(hideMature = hide, limit = 2)
	}.stateIn(viewModelScope, sharing, emptyList())

	val recentlyAdded = visibility.flatMapLatest {
		favourites.observeAll(ListSortOrder.NEWEST, setOf(ListFilterOption.Visibility(it)), limit = 12)
	}.combine(hideMature) { titles, hide ->
			titles.asSequence().filterNot { hide && it.isNsfw() }.take(5).toList()
		}.stateIn(viewModelScope, sharing, emptyList())

	val recentlyFinished = history.observeAllWithHistory(
		ListSortOrder.LAST_READ,
		setOf(ListFilterOption.Macro.COMPLETED),
		limit = 12,
	).combine(hideMature) { titles, hide ->
		titles.asSequence().filterNot { hide && it.manga.isNsfw() }.take(3).toList()
	}.stateIn(viewModelScope, sharing, emptyList())

	val activity = stats.observeWeeklyActivity().stateIn(viewModelScope, sharing, null)
	val goal = settings.observeAsFlow(AppSettings.KEY_WEEKLY_CHAPTER_GOAL) { weeklyChapterGoal }
		.stateIn(viewModelScope, sharing, settings.weeklyChapterGoal)

	internal suspend fun reviewLinks(links: List<Uri>): LinkReview = withContext(Dispatchers.IO) {
		val matches = LinkedHashMap<Long, Manga>()
		val unresolved = ArrayList<String>()
		for (link in links) {
			val manga = runCatchingCancellable { linkResolver.resolve(link) }.getOrNull()
			if (manga == null) {
				unresolved.add(link.toString())
			} else {
				matches.putIfAbsent(manga.id, manga)
			}
		}
		LinkReview(matches.values.toList(), favourites.getFavouriteIds(matches.keys), unresolved)
	}

	fun setGoal(chapters: Int) {
		settings.weeklyChapterGoal = chapters
	}
}


internal data class LinkReview(
	val titles: List<Manga>,
	val existingIds: Set<Long>,
	val unresolved: List<String>,
)
