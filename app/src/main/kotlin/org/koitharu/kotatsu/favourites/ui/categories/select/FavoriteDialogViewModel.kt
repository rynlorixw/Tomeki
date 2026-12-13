package org.koitharu.kotatsu.favourites.ui.categories.select

import androidx.collection.MutableLongObjectMap
import androidx.collection.MutableLongSet
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.google.android.material.checkbox.MaterialCheckBox
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.data.BookmarkEntity
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toEntities
import org.koitharu.kotatsu.core.db.entity.toEntity
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.model.ids
import org.koitharu.kotatsu.core.model.parcelable.ParcelableManga
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.require
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.ui.categories.select.model.MangaCategoryItem
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.scrobbling.common.domain.Scrobbler
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import javax.inject.Inject

private const val LOCAL_SCROBBLER_ID = 0

@HiltViewModel
class FavoriteDialogViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val favouritesRepository: FavouritesRepository,
	private val db: MangaDatabase,
	private val scrobblers: Set<@JvmSuppressWildcards Scrobbler>,
	settings: AppSettings,
) : BaseViewModel() {

	val manga = savedStateHandle.require<List<ParcelableManga>>(AppRouter.KEY_MANGA_LIST).map {
		it.manga
	}

	private val refreshTrigger = MutableStateFlow(Any())

	val content = combine(
		favouritesRepository.observeCategories(),
		refreshTrigger,
		settings.observeAsFlow(AppSettings.KEY_TRACKER_ENABLED) { isTrackerEnabled },
	) { categories, _, tracker ->
		mapList(categories, tracker)
	}.withErrorHandling()
		.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, listOf(LoadingState()))

	val isBookmarked: StateFlow<Boolean> = refreshTrigger.map {
		val first = manga.firstOrNull() ?: return@map false
		db.getBookmarksDao().findAll(first.id).isNotEmpty()
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, false)

	val trackingStatus: StateFlow<ScrobblingStatus?> = refreshTrigger.map {
		val first = manga.firstOrNull() ?: return@map null
		val entities = db.getScrobblingDao().findAll(first.id)
		entities.firstNotNullOfOrNull { parseStatus(it.status) }
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, null)

	val hasRemoteTracker: Boolean
		get() = scrobblers.any { it.isEnabled }

	fun setChecked(categoryId: Long, isChecked: Boolean) {
		launchJob(Dispatchers.Default) {
			if (isChecked) {
				favouritesRepository.addToCategory(categoryId, manga)
			} else {
				favouritesRepository.removeFromCategory(categoryId, manga.ids())
			}
			refreshTrigger.value = Any()
		}
	}

	fun setBookmarked(bookmarked: Boolean) {
		launchJob(Dispatchers.Default) {
			val now = System.currentTimeMillis()
			for (m in manga) {
				if (bookmarked) {
					db.getMangaDao().upsert(m.toEntity(), m.tags.toEntities())
					val existing = db.getBookmarksDao().findAll(m.id)
					if (existing.isEmpty()) {
						db.getBookmarksDao().insert(
							BookmarkEntity(
								mangaId = m.id,
								pageId = 0L,
								chapterId = 0L,
								page = 0,
								scroll = 0,
								imageUrl = m.coverUrl.orEmpty(),
								createdAt = now,
								percent = 0f,
							),
						)
					}
				} else {
					val existing = db.getBookmarksDao().findAll(m.id)
					for (b in existing) {
						db.getBookmarksDao().delete(b)
					}
				}
			}
			refreshTrigger.value = Any()
		}
	}

	fun setTrackingStatus(status: ScrobblingStatus?) {
		launchJob(Dispatchers.Default) {
			val enabledScrobblers = scrobblers.filter { it.isEnabled }
			for (m in manga) {
				db.getMangaDao().upsert(m.toEntity(), m.tags.toEntities())
				val existingAll = db.getScrobblingDao().findAll(m.id)
				var syncedRemote = false
				for (scrobbler in enabledScrobblers) {
					val existing = existingAll.firstOrNull { it.scrobbler == scrobbler.scrobblerService.id }
					if (existing != null) {
						runCatching {
							scrobbler.updateScrobblingInfo(
								mangaId = m.id,
								rating = existing.rating,
								status = status,
								comment = existing.comment,
							)
							syncedRemote = true
						}
					}
				}
				if (status == null) {
					db.getScrobblingDao().delete(LOCAL_SCROBBLER_ID, m.id)
				} else if (!syncedRemote) {
					db.getScrobblingDao().upsert(
						ScrobblingEntity(
							scrobbler = LOCAL_SCROBBLER_ID,
							id = 0,
							mangaId = m.id,
							targetId = m.id,
							status = statusToDbValue(status),
							chapter = 0,
							comment = null,
							rating = 0f,
						),
					)
				}
			}
			refreshTrigger.value = Any()
		}
	}

	private fun statusToDbValue(status: ScrobblingStatus): String = when (status) {
		ScrobblingStatus.READING -> "reading"
		ScrobblingStatus.PLANNED -> "plan_to_read"
		ScrobblingStatus.COMPLETED -> "completed"
		ScrobblingStatus.ON_HOLD -> "on_hold"
		ScrobblingStatus.RE_READING -> "rereading"
		ScrobblingStatus.DROPPED -> "dropped"
	}

	private fun parseStatus(raw: String?): ScrobblingStatus? = when (raw?.lowercase()) {
		"reading", "current", "watching" -> ScrobblingStatus.READING
		"plan_to_read", "planned", "planning" -> ScrobblingStatus.PLANNED
		"completed" -> ScrobblingStatus.COMPLETED
		"on_hold", "paused" -> ScrobblingStatus.ON_HOLD
		"rereading", "repeating", "rewatching" -> ScrobblingStatus.RE_READING
		"dropped" -> ScrobblingStatus.DROPPED
		else -> null
	}

	private suspend fun mapList(categories: List<FavouriteCategory>, tracker: Boolean): List<ListModel> {
		if (categories.isEmpty()) {
			return listOf(
				EmptyState(
					icon = 0,
					textPrimary = R.string.empty_favourite_categories,
					textSecondary = 0,
					actionStringRes = 0,
				),
			)
		}
		val cats = MutableLongObjectMap<MutableLongSet>(categories.size)
		categories.forEach { cats[it.id] = MutableLongSet(manga.size) }
		for (m in manga) {
			val ids = favouritesRepository.getCategoriesIds(m.id)
			ids.forEach { id -> cats[id]?.add(m.id) }
		}
		return categories.map { cat ->
			MangaCategoryItem(
				category = cat,
				checkedState = when (cats[cat.id]?.size ?: 0) {
					0 -> MaterialCheckBox.STATE_UNCHECKED
					manga.size -> MaterialCheckBox.STATE_CHECKED
					else -> MaterialCheckBox.STATE_INDETERMINATE
				},
				isTrackerEnabled = tracker,
			)
		}
	}
}
