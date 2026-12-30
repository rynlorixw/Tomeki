package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RequestSpacingTest {
	@Test fun simultaneousWorkersStartSeparately() = runTest {
		val spacing = RequestSpacing { testScheduler.currentTime }
		val starts = mutableListOf<Long>()
		List(3) {
			launch {
				spacing.acquire { delay(it); false }
				starts += testScheduler.currentTime
			}
		}.forEach { it.join() }
		assertEquals(listOf(0L, 1600L, 3200L), starts)
	}

	@Test fun cancelledWaitDoesNotReserveTimeAndVisiblePageGetsPriority() = runTest {
		val spacing = RequestSpacing { testScheduler.currentTime }
		spacing.acquire { error("First request should start immediately") }
		val waiting = launch { spacing.acquire { delay(it); false } }
		delay(100)
		waiting.cancelAndJoin()
		spacing.acquire { delay(it); false }
		assertEquals(1600L, testScheduler.currentTime)
		spacing.acquire { delay(50); true }
		assertEquals(1650L, testScheduler.currentTime)
		spacing.acquire { delay(it); false }
		assertEquals(3250L, testScheduler.currentTime)
	}
}
