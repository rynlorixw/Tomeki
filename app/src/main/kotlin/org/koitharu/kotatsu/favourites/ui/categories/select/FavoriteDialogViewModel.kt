package org.koitharu.kotatsu.favourites.ui.categories.select

import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import kotlinx.coroutines.launch
import androidx.room.withTransaction
import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.history.data.finishGallery
import androidx.collection.MutableLongObjectMap
import androidx.collection.MutableLongSet
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.util.ext.call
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
import org.koitharu.kotatsu.bookmarks.data.TITLE_MARKER_CHAPTER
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
	private val settings: AppSettings,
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

	private suspend fun markedIds() = manga.map { it.id }.chunked(500)
		.flatMap { db.getBookmarksDao().markedTitles(it, TITLE_MARKER_CHAPTER) }.toSet()

	val isBookmarked: StateFlow<Boolean?> = refreshTrigger.map {
		val marked = markedIds()
		when {
			marked.isEmpty() -> false
			manga.all { it.id in marked } -> true
			else -> null
		}
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, false)

	// A tap followed immediately by Done must still finish its local write.
	private val selection = ReadingStatusSelection(
		scope = ProcessLifecycleOwner.get().lifecycleScope,
		save = ::saveTrackingStatus,
		report = { errorEvent.call(it) },
	)
	val trackingStatus = selection.status

	init {
		launchJob {
			val first = manga.singleOrNull() ?: return@launchJob
			val entries = db.getScrobblingDao().findAll(first.id)
			selection.initialize(entries.firstNotNullOfOrNull { parseStatus(it.status) })
		}
	}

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
		ProcessLifecycleOwner.get().lifecycleScope.launch(Dispatchers.IO) {
			runCatchingCancellable {
				db.withTransaction {
					val dao = db.getBookmarksDao()
					val marked = markedIds()
					for (m in manga.distinctBy { it.id }) {
						if (!bookmarked) {
							dao.clearTitleMarker(m.id, TITLE_MARKER_CHAPTER)
						} else if (m.id !in marked) {
							if (!db.getMangaDao().contains(m.id)) db.getMangaDao().upsert(m.toEntity(), m.tags.toEntities())
							// The bookmarks screen selects by page ID across titles.
							var id: Long
							do { id = kotlin.random.Random.nextLong() } while (id == 0L || dao.find(id) != null)
							dao.insert(BookmarkEntity(m.id, id, TITLE_MARKER_CHAPTER, 0, 0,
								m.coverUrl.orEmpty(), System.currentTimeMillis(), 0f))
						}
					}
				}
				refreshTrigger.value = Any()
			}.onFailure { errorEvent.call(it) }
		}
	}

	private data class SavedRow(val id: Long, val local: ScrobblingEntity?, val history: HistoryEntity?)
	private var undoRows: List<Pair<SavedRow, SavedRow>> = emptyList()
	val canUndo = MutableStateFlow(false)
	private suspend fun snapshot(id: Long) = SavedRow(id,
		db.getScrobblingDao().findAll(id).firstOrNull { it.scrobbler == LOCAL_SCROBBLER_ID && it.id == 0 },
		db.getHistoryDao().findIncludingDeleted(id))

	fun undoStatus() {
		val rows = undoRows
		canUndo.value = false
		undoRows = emptyList()
		selection.reset()
		ProcessLifecycleOwner.get().lifecycleScope.launch(Dispatchers.IO) {
			runCatchingCancellable {
				db.withTransaction {
					for ((before, written) in rows) {
						val current = snapshot(before.id)
						if (current.local?.status == written.local?.status && current.local?.rating == written.local?.rating &&
							current.local?.chapter == written.local?.chapter && current.local?.targetId == written.local?.targetId &&
							current.local?.comment == written.local?.comment) {
							if (before.local != null) db.getScrobblingDao().upsert(before.local)
							else db.getScrobblingDao().deleteLocalStatusRow(before.id)
						}
						if (current.history == written.history && before.history != written.history) {
							if (before.history != null) db.getHistoryDao().upsert(before.history)
							else db.getHistoryDao().delete(before.id)
						}
					}
				}
			}.onFailure { errorEvent.call(it) }
		}
	}

	fun clearStatus() {
		canUndo.value = false
		selection.clear()
	}

	fun toggleTrackingStatus(status: ScrobblingStatus) {
		if (trackingStatus.value == status) return
		canUndo.value = false
		selection.toggle(status)
	}

	private suspend fun saveTrackingStatus(status: ScrobblingStatus?) {
		withContext(Dispatchers.IO) {
			val enabledScrobblers = scrobblers.filter { it.isEnabled }
			if (manga.size > 1 && enabledScrobblers.isEmpty()) {
				undoRows = db.withTransaction {
					manga.map { m ->
						val before = snapshot(m.id)
						if (!db.getMangaDao().contains(m.id)) db.getMangaDao().upsert(m.toEntity(), m.tags.toEntities())
						if (status == ScrobblingStatus.COMPLETED && settings.completeSingleGalleries) db.finishGallery(m)
						saveLocalStatus(m.id, status)
						before to snapshot(m.id)
					}
				}
				canUndo.value = true
				return@withContext
			}
			for (m in manga) {
				val existingAll = db.getScrobblingDao().findAll(m.id)
				val local = existingAll.firstOrNull { it.scrobbler == LOCAL_SCROBBLER_ID && it.id == 0 }
				if (existingAll.isEmpty() && status != null) {
					val dao = db.getMangaDao()
					if (!dao.contains(m.id)) dao.upsert(m.toEntity(), m.tags.toEntities())
				}
				if (status == ScrobblingStatus.COMPLETED && settings.completeSingleGalleries) db.finishGallery(m)
				var syncedRemote = false
				if (status != null) for (scrobbler in enabledScrobblers) {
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
				if (!syncedRemote || local != null) db.withTransaction { saveLocalStatus(m.id, status) }
			}
		}
	}

	private suspend fun saveLocalStatus(id: Long, status: ScrobblingStatus?) {
		val dao = db.getScrobblingDao()
		val value = status?.let(::statusToDbValue)
		if (dao.setLocalStatus(id, value) == 0 && value != null) {
			dao.upsert(ScrobblingEntity(LOCAL_SCROBBLER_ID, 0, id, id, value, 0, null, 0f))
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
		"rereading", "re_reading", "repeating", "rewatching" -> ScrobblingStatus.RE_READING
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
