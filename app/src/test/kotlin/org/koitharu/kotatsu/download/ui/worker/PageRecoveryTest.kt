package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class PageRecoveryTest {
	@Test
	fun completesOtherPagesBeforeRetryingOnlyMissingPages() = runTest {
		val saved = mutableListOf<Int>()
		val calls = IntArray(69)
		PageRecovery.run(69) { index, attempt, _ ->
			calls[index]++
			if (index == 15 && attempt < 2) throw IOException("ERR|Network/transport error: operation timed out")
			if (index == 8 && attempt == 0) throw SocketTimeoutException()
			delay(5)
			saved.add(index)
		}
		assertEquals((0..68).toList(), saved.sorted())
		assertEquals(listOf(8, 15), saved.takeLast(2))
		assertEquals(3, calls[15])
		assertEquals(2, calls[8])
		assertEquals(72, calls.sum())
	}

	@Test
	fun persistentTimeoutIsNeverSilentlyAccepted() = runTest {
		val attempts = mutableListOf<Int>()
		val result = runCatching {
			PageRecovery.run(1) { _, attempt, last ->
				attempts.add(attempt)
				assertEquals(attempt == 3, last)
				throw SocketTimeoutException()
			}
		}
		assertTrue(result.exceptionOrNull() is SocketTimeoutException)
		assertEquals(listOf(0, 1, 2, 3), attempts)
	}

	@Test
	fun ignoresStorageAndHttpErrors() {
		assertFalse(PageRecovery.isTransient(IOException("No space left on device")))
		assertFalse(PageRecovery.isTransient(IOException("HTTP|429|retry later")))
	}
}
