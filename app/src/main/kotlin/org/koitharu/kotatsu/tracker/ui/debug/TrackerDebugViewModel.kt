package org.koitharu.kotatsu.tracker.ui.debug

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.core.db.entity.toMangaTags
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.toInstantOrNull
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.tracker.data.TrackEntity
import org.koitharu.kotatsu.tracker.domain.CheckReports
import org.koitharu.kotatsu.tracker.domain.CheckSummary
import org.koitharu.kotatsu.tracker.domain.shouldRetryIssue
import org.koitharu.kotatsu.tracker.work.TrackWorker
import javax.inject.Inject

internal data class SourceIssues(
	val source: MangaSource,
	val titles: List<TrackDebugItem>,
	val lastSuccess: Long,
	val retryAfter: Long,
	val needsVerification: Boolean,
)

internal data class CheckScreenState(
	val summary: CheckSummary?,
	val issues: List<SourceIssues>,
	val titles: List<TrackDebugItem>,
	val running: Boolean,
	val enabled: Boolean,
)

internal fun checkReason(error: String?): Int = when {
	error == null -> R.string.tmk_checks_pending
	error == "UncertainBaseline" -> R.string.tmk_checks_uncertain
	error.startsWith("SocketTimeout") || error.contains("TimeoutException") -> R.string.tmk_checks_timeout
	else -> R.string.tmk_checks_temporary
}

@HiltViewModel
class TrackerDebugViewModel @Inject constructor(
	db: MangaDatabase,
	private val scheduler: TrackWorker.Scheduler,
	private val reports: CheckReports,
	private val challenges: CaptchaHandler,
	private val settings: AppSettings,
) : BaseViewModel() {

	private val refresh = MutableStateFlow(0L)
	internal val content = combine(
		db.getTracksDao().observeAll(),
		reports.summary,
		scheduler.observeIsRunning(),
		settings.observeAsFlow(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled },
		refresh,
	) { rows, summary, running, hideAdult, _ ->
		val visibility = settings.libraryVisibility
		val titles = rows.mapNotNull { row ->
			val manga = row.manga.toManga(row.tags.toMangaTags(), null)
			if (visibility.isHidden(manga) || hideAdult && manga.isNsfw()) return@mapNotNull null
			val track = row.track
			TrackDebugItem(manga, track.lastChapterId, track.newChapters, track.lastCheckTime.toInstantOrNull(),
				track.lastChapterDate.toInstantOrNull(), track.lastResult, track.lastError)
		}
		val issues = titles.filter { item ->
			shouldRetryIssue(item.lastResult == TrackEntity.RESULT_FAILED, item.lastCheckTime?.toEpochMilli() ?: 0,
				reports.deferredAt(item.manga.id))
		}.groupBy { it.manga.source.name }.map { (name, pending) ->
			val source = pending.first().manga.source
			SourceIssues(source, pending, reports.lastSuccess(name), reports.retryAfter(name),
				challenges.isBackgroundPaused(source))
		}
		CheckScreenState(summary, issues, titles, running, settings.isTrackerEnabled)
	}.withErrorHandling().stateIn(viewModelScope + Dispatchers.IO, SharingStarted.WhileSubscribed(5000), null)

	fun refresh() = refresh.update { it + 1 }

	internal fun retry(group: SourceIssues) {
		if (group.needsVerification || group.retryAfter > System.currentTimeMillis() || content.value?.running != false) return
		scheduler.retrySource(group.source.name)
	}
}
