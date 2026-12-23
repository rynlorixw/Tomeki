package org.koitharu.kotatsu.backups.data

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.koitharu.kotatsu.backups.ui.restore.RestoreFeedback
import org.koitharu.kotatsu.backups.ui.restore.RestoreNotice
import org.koitharu.kotatsu.backups.ui.restore.RestoreResultDialog
import org.koitharu.kotatsu.settings.SettingsActivity

@HiltAndroidTest
class RestoreNoticeRegressionTest {
	@get:Rule val rule = HiltAndroidRule(this)

	@Test
	fun notificationOffShowsPendingReportWhenSettingsResumes() {
		rule.inject()
		ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
			scenario.moveToState(Lifecycle.State.CREATED)
			val notice = RestoreNotice("Test restore", "Synthetic categories")
			RestoreFeedback.app.publish(notice, { false }) { error("Notifications disabled") }
			scenario.moveToState(Lifecycle.State.RESUMED)
			InstrumentationRegistry.getInstrumentation().waitForIdleSync()
			scenario.onActivity { activity ->
				val dialog = activity.supportFragmentManager.fragments.filterIsInstance<RestoreResultDialog>().single()
				assertTrue(dialog.requireDialog().isShowing)
				assertEquals(notice.message, dialog.requireArguments().getString("message"))
			}
		}
	}
}
