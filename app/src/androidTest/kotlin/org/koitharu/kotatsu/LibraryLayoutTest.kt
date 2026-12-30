package org.koitharu.kotatsu

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.download.ui.list.DownloadFilter
import org.koitharu.kotatsu.download.ui.list.DownloadsSummary
import org.koitharu.kotatsu.download.ui.list.ExpressiveSummaryCard
import org.koitharu.kotatsu.download.ui.list.FilterChipRow
import org.koitharu.kotatsu.favourites.ui.tools.Book
import org.koitharu.kotatsu.favourites.ui.tools.Choice
import org.koitharu.kotatsu.favourites.ui.tools.LibraryEntry
import org.koitharu.kotatsu.settings.SettingsActivity
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Render real rows in isolation. Only the synthetic Compose view is captured. */
@HiltAndroidTest
class LibraryLayoutTest {
	@get:Rule val rule = HiltAndroidRule(this)

	@Test fun lightAndDarkLargeText() {
		rule.inject()
		val longTitle = "A field guide to the quiet constellations beyond the edge of the known galaxy ".repeat(3)
		val manga = MangaEntity(42, longTitle, null, "", "", -1f, false, null, "", null, null, null, "TEST")
		ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
			for (dark in listOf(false, true)) {
				val ready = CountDownLatch(1)
				val bounds = mutableMapOf<Int, IntRange>()
				lateinit var panel: ComposeView
				scenario.onActivity { activity ->
					panel = ComposeView(activity)
					activity.findViewById<android.view.ViewGroup>(android.R.id.content).addView(panel)
					panel.setContent {
						val scale = if (dark) 1.4f else 1f
						CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
							MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
								Surface {
									Column(Modifier.fillMaxWidth().padding(12.dp)) {
										fun row(id: Int) = Modifier.fillMaxWidth().onGloballyPositioned {
											val y = it.positionInRoot().y.toInt()
											bounds[id] = y until y + it.size.height
											if (bounds.size == 4) ready.countDown()
										}
										Column(row(0)) { Choice("Re-reading", true) {} }
										Column(row(1)) { Book(LibraryEntry(manga, emptySet(), emptySet()), "Chapter 15") {} }
										Column(row(2)) { FilterChipRow(DownloadFilter.ALL, mapOf(DownloadFilter.ALL to 3)) {} }
										Column(row(3)) {
											ExpressiveSummaryCard(
												DownloadsSummary(pausedCount = 2, failedCount = 1, overallProgress = .4f),
												{}, {}, {}, {},
											)
										}
									}
								}
							}
						}
					}
				}
				assertTrue("Rows were not rendered", ready.await(12, TimeUnit.SECONDS))
				InstrumentationRegistry.getInstrumentation().waitForIdleSync()
				scenario.onActivity { activity ->
					val rows = (0..3).map { bounds.getValue(it) }
					assertTrue(rows.all { !it.isEmpty() && it.first >= 0 && it.last < panel.height })
					assertTrue(rows.zipWithNext().all { (a, b) -> a.last < b.first })
					val bitmap = panel.drawToBitmap()
					File(activity.cacheDir, if (dark) "dark-large.png" else "light.png").outputStream().use {
						assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
					}
					bitmap.recycle()
					(panel.parent as android.view.ViewGroup).removeView(panel)
				}
			}
		}
	}
}
