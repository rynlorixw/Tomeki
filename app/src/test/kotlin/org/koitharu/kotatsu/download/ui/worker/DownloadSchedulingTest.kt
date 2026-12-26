package org.koitharu.kotatsu.download.ui.worker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.prefs.TriStateOption
import java.io.File

class DownloadSchedulingTest {
	private val task = DownloadTask(
		mangaId = 24L,
		isPaused = false,
		isSilent = true,
		chaptersIds = longArrayOf(3, 4),
		destination = File("sample"),
		format = null,
		allowMeteredNetwork = true,
	)

	@Test
	fun retryUsesCurrentNetworkRulesAndPreservesChapterSelection() {
		val paused = task.copy(isPaused = true)
		val retry = paused.rescheduled(TriStateOption.DISABLED, paused = false)
		assertEquals(task.copy(allowMeteredNetwork = false), retry)
		assertEquals(task, retry.rescheduled(TriStateOption.ENABLED, paused = false))
	}

	@Test
	fun priorityRespectsLivePauseAndResumeEvenWhenInputIsStale() {
		val promoted = task.rescheduled(TriStateOption.ASK, paused = true, priority = DownloadTask.PRIORITY_HIGH)
		assertTrue(promoted.isPaused)
		assertFalse(promoted.allowMeteredNetwork)
		assertEquals(DownloadTask.PRIORITY_HIGH, promoted.priority)
		assertTrue(promoted.rescheduled(TriStateOption.DISABLED, paused = null).isPaused)
		assertFalse(promoted.rescheduled(TriStateOption.DISABLED, paused = false).isPaused)
	}

	@Test
	fun onlyExplicitAllowGrantsBackgroundMeteredAccess() {
		assertFalse(TriStateOption.ASK.allowsUnattendedDownload())
		assertFalse(TriStateOption.DISABLED.allowsUnattendedDownload())
		assertTrue(TriStateOption.ENABLED.allowsUnattendedDownload())
	}
}
