package org.koitharu.kotatsu.tracker.domain

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

internal enum class CheckOutcome { CHECKED, FAILED, PAUSED }

internal data class CheckSummary(
	val checked: Int = 0,
	val failed: Int = 0,
	val paused: Int = 0,
	val chapters: Int = 0,
	val finished: Long = 0L,
) {
	val total get() = checked + failed + paused

	fun add(outcome: CheckOutcome, newChapters: Int) = when (outcome) {
		CheckOutcome.CHECKED -> copy(checked = checked + 1, chapters = chapters + newChapters)
		CheckOutcome.FAILED -> copy(failed = failed + 1)
		CheckOutcome.PAUSED -> copy(paused = paused + 1)
	}
}

internal fun unreadAfterCheck(previous: Int, valid: Boolean, found: Int, available: Int): Int =
	if (valid) (previous.toLong() + found).coerceIn(0L, available.toLong()).toInt() else previous

internal fun needsBaselineReview(valid: Boolean, hasAnchor: Boolean, empty: Boolean) =
	!valid && (hasAnchor || empty)

internal fun shouldRetryIssue(failed: Boolean, lastCheck: Long, deferredAt: Long): Boolean =
	failed || deferredAt > lastCheck

/** Only counts, local IDs and timestamps. No titles, request URLs or exception messages. */
@Singleton
class CheckReports @Inject constructor(@ApplicationContext context: Context) {
	private val prefs by lazy { context.getSharedPreferences("chapter_check_reports", Context.MODE_PRIVATE) }
	private val changes = MutableStateFlow(0L)
	internal val summary = changes.map {
		val finished = prefs.getLong("finished", 0L)
		if (finished == 0L) null else CheckSummary(
			prefs.getInt("checked", 0), prefs.getInt("failed", 0), prefs.getInt("paused", 0),
			prefs.getInt("chapters", 0), finished,
		)
	}.flowOn(Dispatchers.IO)

	internal fun lastSuccess(source: String) = prefs.getLong("success/$source", 0L)
	internal fun retryAfter(source: String) = prefs.getLong("retry/$source", 0L)
	internal fun deferredAt(id: Long) = prefs.getLong("deferred/$id", 0L)

	internal suspend fun finish(
		counts: CheckSummary,
		deferred: Map<Long, Long>,
		success: Map<String, Long>,
		deadlines: Map<String, Long>,
	) = withContext(Dispatchers.IO) {
		val now = System.currentTimeMillis()
		prefs.edit {
			putInt("checked", counts.checked)
			putInt("failed", counts.failed)
			putInt("paused", counts.paused)
			putInt("chapters", counts.chapters)
			putLong("finished", now)
			for ((id, time) in deferred) {
				if (time > 0L) putLong("deferred/$id", time) else remove("deferred/$id")
			}
			for ((source, time) in success) putLong("success/$source", time)
			for ((source, time) in deadlines) putLong("retry/$source", time)
		}
		changes.update { it + 1 }
	}
}
