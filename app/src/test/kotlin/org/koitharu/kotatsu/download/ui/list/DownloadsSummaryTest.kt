package org.koitharu.kotatsu.download.ui.list

import androidx.work.WorkInfo.State
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

class DownloadsSummaryTest {
	private val verifying = DownloadItemModel(
		id = UUID(0L, 0L),
		workState = State.RUNNING,
		isIndeterminate = false,
		isPaused = false,
		manga = null,
		error = null,
		max = 10,
		progress = 10,
		eta = -1L,
		isStuck = false,
		bytesPerSecond = 0L,
		timestamp = Instant.EPOCH,
		chaptersDownloaded = 0,
		isExpanded = false,
		chapters = MutableStateFlow(null),
		isVerifying = true,
	)

	@Test
	fun combinedRateExcludesQueuedAndPausedTransfers() {
		val job = verifying.copy(isVerifying = false, bytesPerSecond = 200_000L)
		val summary = listOf(job, job.copy(bytesPerSecond = 300_000L),
			job.copy(workState = State.ENQUEUED, retryAtMillis = 47_000L),
			job.copy(isPaused = true)).downloadSummary()
		assertEquals(500_000L, summary.bytesPerSecond)
		assertEquals(1, summary.queuedCount)
		assertEquals(1, summary.pausedCount)
	}

	@Test
	fun verificationCountsAsActiveWithoutOfferingPauseOrClaimingCompletion() {
		val summary = listOf(verifying).downloadSummary()
		assertTrue(DownloadFilter.ACTIVE.matches(verifying))
		assertFalse(DownloadFilter.COMPLETED.matches(verifying))
		assertEquals(1, summary.activeCount)
		assertEquals(0, summary.completedCount)
		assertTrue(summary.hasIndeterminate)
		assertFalse(summary.canPause)
	}

	@Test
	fun onlySuccessfulDownloadsAreCompletedAndCancelledRemainsInAll() {
		val finished = verifying.copy(isVerifying = false, workState = State.SUCCEEDED)
		val cancelled = finished.copy(workState = State.CANCELLED)
		val jobs = listOf(
			verifying,
			finished,
			cancelled,
			finished.copy(workState = State.FAILED),
			finished.copy(workState = State.RUNNING, isPaused = true),
			finished.copy(workState = State.ENQUEUED),
			finished.copy(workState = State.BLOCKED),
		)
		assertEquals(listOf(finished), jobs.filter(DownloadFilter.COMPLETED::matches))
		assertTrue(DownloadFilter.ALL.matches(cancelled))
		val summary = jobs.downloadSummary()
		assertEquals(1, summary.completedCount)
		assertEquals(1, summary.failedCount)
		assertEquals(1, summary.pausedCount)
		assertEquals(2, summary.queuedCount)
		assertEquals(3, jobs.count(DownloadFilter.ACTIVE::matches))
	}
}
