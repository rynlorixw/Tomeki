package org.koitharu.kotatsu.backups.ui.restore

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.backups.domain.BackupSection

class RestoreFeedbackRegressionTest {
	@Test
	fun everyResultWaitsForAnInAppConsumerWhenNotificationsAreDisabled() = runBlocking {
		val feedback = RestoreFeedback()
		for (status in RestoreStatus.entries) {
			val notice = RestoreNotice(status.name, "synthetic")
			feedback.publish(notice, { false }) { error("Unexpected notification") }
			assertEquals(notice, withTimeout(1000) { feedback.results.first() })
		}
	}

	@Test
	fun onlyCompleteSelectionIsSuccess() {
		val report = RestoreReport()
		report.expected = mapOf(BackupSection.CATEGORIES to 2, BackupSection.SETTINGS to 1)
		assertEquals(RestoreStatus.FAILURE, report.status)
		report.applied[BackupSection.CATEGORIES] = 2
		assertEquals(RestoreStatus.PARTIAL, report.status)
		report.cancelled = true
		assertEquals(RestoreStatus.CANCELLED, report.status)
		report.cancelled = false
		report.applied[BackupSection.SETTINGS] = 1
		assertEquals(RestoreStatus.SUCCESS, report.status)
		report.skipped = 1
		assertEquals(RestoreStatus.PARTIAL, report.status)
		report.skipped = 0
		report.error = IllegalStateException()
		assertEquals(RestoreStatus.PARTIAL, report.status)
	}
}
