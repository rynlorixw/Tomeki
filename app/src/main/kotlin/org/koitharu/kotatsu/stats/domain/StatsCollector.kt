package org.koitharu.kotatsu.stats.domain

import androidx.collection.LongSparseArray
import androidx.collection.set
import dagger.hilt.android.ViewModelLifecycle
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.RetainedLifecycleCoroutineScope
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.ui.ReaderState
import org.koitharu.kotatsu.stats.data.StatsEntity
import javax.inject.Inject

@ViewModelScoped
class StatsCollector @Inject constructor(
	private val db: MangaDatabase,
	private val settings: AppSettings,
	lifecycle: ViewModelLifecycle,
) {

	private val viewModelScope = RetainedLifecycleCoroutineScope(lifecycle)
	private val stats = LongSparseArray<Entry>(1)
	private val completedChapters = LongSparseArray<MutableSet<Long>>(1)

	@Synchronized
	fun onStateChanged(mangaId: Long, state: ReaderState, chapterComplete: Boolean) {
		if (!settings.isStatsEnabled) {
			return
		}
		val now = System.currentTimeMillis()
		val entry = stats[mangaId]
		val newlyCompleted = if (chapterComplete) {
			val chapters = completedChapters[mangaId] ?: HashSet<Long>().also { completedChapters[mangaId] = it }
			if (chapters.add(state.chapterId)) 1 else 0
		} else {
			0
		}
		if (entry == null) {
			val initial = StatsEntity(
				mangaId = mangaId,
				startedAt = now,
				duration = 0,
				pages = if (newlyCompleted == 0) 0 else 1,
				chapters = newlyCompleted,
			)
			stats[mangaId] = Entry(state, initial)
			if (newlyCompleted != 0) commit(initial)
			return
		}
		val pagesDelta = if (entry.state.page != state.page || entry.state.chapterId != state.chapterId) 1 else 0
		val updated = entry.stats.copy(
			duration = (now - entry.stats.startedAt).coerceAtLeast(0),
			pages = entry.stats.pages + pagesDelta,
			chapters = entry.stats.chapters + newlyCompleted,
		)
		stats[mangaId] = Entry(state, updated)
		commit(updated)
	}

	@Synchronized
	fun onPause(mangaId: Long) {
		stats.remove(mangaId)
	}

	private fun commit(entity: StatsEntity) {
		viewModelScope.launch(Dispatchers.Default) {
			runCatchingCancellable {
				db.getStatsDao().saveSessionProgress(entity)
			}.onFailure { e ->
				e.printStackTraceDebug()
			}
		}
	}

	private data class Entry(
		val state: ReaderState,
		val stats: StatsEntity,
	)
}
