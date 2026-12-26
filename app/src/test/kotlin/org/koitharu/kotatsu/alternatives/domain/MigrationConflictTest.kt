package org.koitharu.kotatsu.alternatives.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.history.data.HistoryEntity

class MigrationConflictTest {
	private val original = HistoryEntity(
		mangaId = 1L,
		createdAt = 100L,
		updatedAt = 300L,
		chapterId = 4L,
		page = 5,
		scroll = 0.25f,
		percent = 0.5f,
		deletedAt = 0L,
		chaptersCount = 8,
	)
	private val destination = original.copy(mangaId = 2L, chapterId = 33L, page = 7, updatedAt = 200L)
	private val choice = MigrationConflict(original, destination, 4f, 3f)

	@Test
	fun onlyActiveHistoryMovesWhenNoDestinationIsSaved() {
		assertEquals(original, historyToMove(original, null))
		assertEquals(original, historyToMove(original, destination.copy(deletedAt = 500L)))
		assertNull(historyToMove(original.copy(deletedAt = 500L), null))
		assertNull(historyToMove(null, destination))
	}

	@Test
	fun batchOrDefaultActionPreservesBothPositionsRegardlessOfAge() {
		for (timestamp in listOf(200L, 300L, 400L)) {
			assertNull(historyToMove(original, destination.copy(updatedAt = timestamp)))
		}
	}

	@Test
	fun explicitOverrideOnlyAppliesToThePreviewedNewerSource() {
		assertEquals(original, historyToMove(original, destination, choice))
		assertNull(historyToMove(original, destination.copy(page = 9), choice))
		assertNull(historyToMove(original.copy(scroll = 0f), destination, choice))
		for (timestamp in listOf(300L, 400L)) {
			val current = destination.copy(updatedAt = timestamp)
			assertNull(historyToMove(original, current, choice.copy(destination = current)))
		}
	}
}
