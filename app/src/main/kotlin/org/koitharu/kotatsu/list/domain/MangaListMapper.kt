package org.koitharu.kotatsu.list.domain

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.ColorRes
import androidx.annotation.IntDef
import dagger.Reusable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.ui.model.MangaOverride
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.ui.model.MangaCompactListModel
import org.koitharu.kotatsu.list.ui.model.MangaDetailedListModel
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.tracker.domain.TrackingRepository
import org.koitharu.kotatsu.tracker.domain.model.TrackingLogItem
import org.koitharu.kotatsu.tracker.ui.feed.model.FeedItem
import javax.inject.Inject

@Reusable
class MangaListMapper @Inject constructor(
	@ApplicationContext context: Context,
	private val settings: AppSettings,
	private val trackingRepository: TrackingRepository,
	private val historyRepository: HistoryRepository,
	private val favouritesRepository: FavouritesRepository,
	private val localMangaIndex: LocalMangaIndex,
	private val dataRepository: MangaDataRepository,
) {


	suspend fun toListModelList(
		manga: Collection<Manga>,
		mode: ListMode,
		@Flags flags: Int = DEFAULTS,
	): List<MangaListModel> = ArrayList<MangaListModel>(manga.size).apply {
		toListModelList(
			destination = this,
			manga = manga,
			mode = mode,
			flags = flags,
		)
	}

	suspend fun toListModelList(
		destination: MutableCollection<in MangaListModel>,
		manga: Collection<Manga>,
		mode: ListMode,
		@Flags flags: Int = DEFAULTS,
		pinnedIds: Set<Long> = emptySet(),
	) {
		if (manga.isEmpty()) return
		val options = getOptions(flags)
		val ids = manga.map { it.id }
		val needCounter = options.isBadgeEnabled(COUNTER) && settings.isTrackerEnabled
		val needProgress = mode != ListMode.LIST && options.isBadgeEnabled(PROGRESS)
		val needFavorite = mode != ListMode.LIST && options.isBadgeEnabled(FAVORITE)
		val needSaved = mode != ListMode.LIST && options.isBadgeEnabled(SAVED)
		val progressMode = settings.progressIndicatorMode

		coroutineScope {
			val overridesDeferred = async { dataRepository.getOverrides() }
			val countersDeferred = if (needCounter) async { trackingRepository.getNewChaptersCounts(ids) } else null
			val progressDeferred = if (needProgress) async { historyRepository.getProgressMap(ids, progressMode) } else null
			val favouritesDeferred = if (needFavorite) async { favouritesRepository.getFavouriteIds(ids) } else null
			val savedDeferred = if (needSaved) async { localMangaIndex.getSavedIds(ids) } else null

			val overrides = overridesDeferred.await()
			val counters = countersDeferred?.await().orEmpty()
			val progressMap = progressDeferred?.await().orEmpty()
			val favouriteIds = favouritesDeferred?.await().orEmpty()
			val savedIds = savedDeferred?.await().orEmpty()

			manga.mapTo(destination) { item ->
				val id = item.id
				val override = overrides[id]
				val counter = counters[id] ?: 0
				val isPinned = id in pinnedIds
				when (mode) {
					ListMode.LIST -> MangaCompactListModel(
						manga = item,
						override = override,
						subtitle = item.tags.joinToString(", ") { it.title },
						counter = counter,
					)

					ListMode.DETAILED_LIST -> MangaDetailedListModel(
						subtitle = item.altTitles.firstOrNull(),
						manga = item,
						override = override,
						counter = counter,
						progress = progressMap[id],
						isFavorite = id in favouriteIds,
						isSaved = id in savedIds,
						tags = mapTags(item.tags),
						isPinned = isPinned,
					)

					ListMode.GRID -> MangaGridModel(
						manga = item,
						override = override,
						counter = counter,
						progress = progressMap[id],
						isFavorite = id in favouriteIds,
						isSaved = id in savedIds,
						isTitleHidden = false,
						isPinned = isPinned,
					)

					ListMode.COVER_ONLY -> MangaGridModel(
						manga = item,
						override = override,
						counter = counter,
						progress = progressMap[id],
						isFavorite = id in favouriteIds,
						isSaved = id in savedIds,
						isTitleHidden = true,
						isPinned = isPinned,
					)
				}
			}
		}
	}

	suspend fun toListModel(
		manga: Manga,
		mode: ListMode,
		@Flags flags: Int = DEFAULTS,
	): MangaListModel = toListModelImpl(
		manga = manga,
		mode = mode,
		options = getOptions(flags),
		override = dataRepository.getOverride(manga.id),
	)

	suspend fun toFeedItem(logItem: TrackingLogItem) = FeedItem(
		id = logItem.id,
		override = dataRepository.getOverride(logItem.manga.id),
		count = logItem.chapters.size,
		manga = logItem.manga,
		isNew = logItem.isNew,
	)

	fun mapTags(tags: Collection<MangaTag>) = tags.map {
		ChipsView.ChipModel(
			tint = getTagTint(it),
			title = it.title,
			data = it,
		)
	}

	private suspend fun toCompactListModel(
		manga: Manga,
		@Options options: Int,
		override: MangaOverride?,
	) = MangaCompactListModel(
		manga = manga,
		override = override,
		subtitle = manga.tags.joinToString(", ") { it.title },
		counter = getCounter(manga.id, options),
	)

	private suspend fun toDetailedListModel(
		manga: Manga,
		@Options options: Int,
		override: MangaOverride?,
		isPinned: Boolean = false,
	) = MangaDetailedListModel(
		subtitle = manga.altTitles.firstOrNull(),
		manga = manga,
		override = override,
		counter = getCounter(manga.id, options),
		progress = getProgress(manga.id, options),
		isFavorite = isFavorite(manga.id, options),
		isSaved = isSaved(manga.id, options),
		tags = mapTags(manga.tags),
		isPinned = isPinned,
	)

	private suspend fun toGridModel(
		manga: Manga,
		@Options options: Int,
		override: MangaOverride?,
		isPinned: Boolean = false,
		isTitleHidden: Boolean = false,
	) = MangaGridModel(
		manga = manga,
		override = override,
		counter = getCounter(manga.id, options),
		progress = getProgress(manga.id, options),
		isFavorite = isFavorite(manga.id, options),
		isSaved = isSaved(manga.id, options),
		isTitleHidden = isTitleHidden,
		isPinned = isPinned,
	)

	private suspend fun toListModelImpl(
		manga: Manga,
		mode: ListMode,
		@Options options: Int,
		override: MangaOverride?,
		isPinned: Boolean = false,
	): MangaListModel = when (mode) {
		ListMode.LIST -> toCompactListModel(manga, options, override)
		ListMode.DETAILED_LIST -> toDetailedListModel(manga, options, override, isPinned)
		ListMode.GRID -> toGridModel(manga, options, override, isPinned, isTitleHidden = false)
		ListMode.COVER_ONLY -> toGridModel(manga, options, override, isPinned, isTitleHidden = true)
	}

	private suspend fun getCounter(mangaId: Long, @Options options: Int): Int {
		return if (options.isBadgeEnabled(COUNTER) && settings.isTrackerEnabled) {
			trackingRepository.getNewChaptersCount(mangaId)
		} else {
			0
		}
	}

	private suspend fun getProgress(mangaId: Long, @Options options: Int): ReadingProgress? {
		return if (options.isBadgeEnabled(PROGRESS)) {
			historyRepository.getProgress(mangaId, settings.progressIndicatorMode)
		} else {
			null
		}
	}

	private suspend fun isFavorite(mangaId: Long, @Options options: Int): Boolean {
		return options.isBadgeEnabled(FAVORITE) && favouritesRepository.isFavorite(mangaId)
	}

	private suspend fun isSaved(mangaId: Long, @Options options: Int): Boolean {
		return options.isBadgeEnabled(SAVED) && mangaId in localMangaIndex
	}

	@ColorRes
	private fun getTagTint(tag: MangaTag): Int {
		return 0
	}


	private fun Int.isBadgeEnabled(@Options badge: Int) = this and badge == badge

	@Options
	@SuppressLint("WrongConstant")
	private fun getOptions(@Flags flags: Int): Int {
		var options = settings.getMangaListBadges() or PROGRESS or COUNTER
		options = options and flags.inv()
		return options
	}

	@IntDef(DEFAULTS, NO_SAVED, NO_PROGRESS, NO_FAVORITE, SHELF_BADGES, NO_BADGES, flag = true)
	@Retention(AnnotationRetention.SOURCE)
	annotation class Flags

	@IntDef(NONE, SAVED, FAVORITE, PROGRESS, COUNTER)
	@Retention(AnnotationRetention.SOURCE)
	private annotation class Options

	companion object {

		private const val NONE = 0
		private const val SAVED = 1
		private const val PROGRESS = 2
		private const val FAVORITE = 4
		private const val COUNTER = 8

		const val DEFAULTS = NONE
		const val NO_SAVED = SAVED
		const val NO_PROGRESS = PROGRESS
		const val NO_FAVORITE = FAVORITE
        // Chapter state is projected by the library DAO. Only the download badge needs a lookup.
        const val SHELF_BADGES = FAVORITE or PROGRESS or COUNTER

		/** For a list of what is not in the library: no badge could apply, so none of them gets looked up. */
		const val NO_BADGES = SAVED or PROGRESS or FAVORITE or COUNTER
	}
}
