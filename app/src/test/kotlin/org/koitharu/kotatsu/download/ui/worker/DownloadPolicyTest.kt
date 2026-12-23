package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class DownloadPolicyTest {
	@Test
	fun respectsServerDelaysAndPausesInsteadOfLooping() {
		fun limit(delay: Long) = org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions("https://sample.invalid", delay)
		assertEquals(30_000L, DownloadPolicy.retryDelay(limit(30_000), 0))
		assertNull(DownloadPolicy.retryDelay(limit(30_000), 2))
		assertNull(DownloadPolicy.retryDelay(limit(7_200_001), 0))
	}

	@Test
	fun timeoutRetriesAreBounded() {
		for (error in listOf(SocketTimeoutException(), IOException("ERR|Network/transport error: operation timed out"))) {
			assertEquals(listOf(1000L, 2000L, 4000L, null), (0..3).map { DownloadPolicy.retryDelay(error, it) })
		}
		assertNull(DownloadPolicy.retryDelay(IOException("disk full"), 2))
	}

	@Test
	fun limitsTransfersAcrossTitlesAndReleasesAfterFailure() = runTest {
		var active = 0
		var peak = 0
		var otherActive = 0
		runCatching { DownloadPolicy.transfer("one") { throw IOException() } }
		val jobs = List(8) {
			async {
				DownloadPolicy.transfer("one") {
					active++
					peak = maxOf(peak, active)
					delay(10)
					active--
				}
			}
		}
		val other = async { DownloadPolicy.transfer("two") { otherActive = active } }
		jobs.awaitAll()
		other.await()
		assertEquals(3, peak)
		assertEquals(3, otherActive)
	}
}
