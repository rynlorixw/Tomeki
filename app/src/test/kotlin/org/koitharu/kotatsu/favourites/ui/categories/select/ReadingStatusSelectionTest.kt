package org.koitharu.kotatsu.favourites.ui.categories.select

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus.*

class ReadingStatusSelectionTest {
	@Test fun slowSaveAndLateReadDoNotOverrideLatestTap() = runTest {
		val gate = CompletableDeferred<Unit>()
		val writes = mutableListOf<ScrobblingStatus?>()
		val selection = ReadingStatusSelection(this, { gate.await(); writes.add(it) }, { throw it })
		selection.toggle(READING)
		assertEquals(READING, selection.status.value)
		yield()
		selection.toggle(PLANNED)
		selection.toggle(COMPLETED)
		selection.initialize(DROPPED)
		assertEquals(COMPLETED, selection.status.value)
		gate.complete(Unit)
		testScheduler.advanceUntilIdle()
		assertEquals(listOf(READING, COMPLETED), writes)
		val count = writes.size
		selection.toggle(COMPLETED)
		testScheduler.advanceUntilIdle()
		assertEquals(COMPLETED, selection.status.value)
		assertEquals(count, writes.size)
		selection.clear()
		assertNull(selection.status.value)
		testScheduler.advanceUntilIdle()
		assertNull(writes.last())
	}

	@Test fun failureRestoresSavedStatus() = runTest {
		var reported = false
		val selection = ReadingStatusSelection(this, { error("save failed") }, { reported = true })
		selection.initialize(PLANNED)
		selection.toggle(READING)
		testScheduler.advanceUntilIdle()
		assertEquals(PLANNED, selection.status.value)
		assertTrue(reported)
	}
}
