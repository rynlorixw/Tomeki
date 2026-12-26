package org.koitharu.kotatsu.tracker.work

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity

class TrackerDownloadsTest {
	private val selected = FavouriteCategoryEntity(
		categoryId = 1, createdAt = 0, sortKey = 0, title = "Sample", order = "",
		track = true, downloadNewChapters = true, isVisibleInLibrary = true, deletedAt = 0,
	)
	private val categories = listOf(
		selected,
		selected.copy(categoryId = 2, downloadNewChapters = false),
		selected.copy(categoryId = 3, deletedAt = 1),
	)

	@Test
	fun selectionAppliesOnlyToMatchingActiveMemberships() {
		assertTrue(shouldAutoDownload(categories, true, { listOf(2L, 1L) }) { false })
		assertFalse(shouldAutoDownload(categories, true, { listOf(2L, 3L) }) { true })
		assertFalse(shouldAutoDownload(categories, true, { emptyList() }) { true })
		assertFalse(shouldAutoDownload(categories, false, { listOf(1L) }) { true })
	}

	@Test
	fun noSelectionRespectsLegacyRuleAndDefaultsToOff() {
		assertFalse(shouldAutoDownload(categories.drop(1), true, { listOf(3L) }) { false })
		assertTrue(shouldAutoDownload(emptyList(), true, { emptyList() }) { true })
	}
}
