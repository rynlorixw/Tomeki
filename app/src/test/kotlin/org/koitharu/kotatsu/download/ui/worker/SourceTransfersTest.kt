package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions

class SourceTransfersTest {
	@Test fun onlyIndividualGalleriesCanSkipChapterSelection() {
		assertTrue(DownloadPolicy.isSingleGallery("https://nhentai.net/g/123/"))
		assertTrue(DownloadPolicy.isSingleGallery("https://nhentai.net/g/123?ref=test"))
		assertFalse(DownloadPolicy.isSingleGallery("https://nhentai.net/g/123/2/"))
		assertFalse(DownloadPolicy.isSingleGallery("https://other.invalid/g/123/"))
		assertFalse(DownloadPolicy.isSingleGallery("https://nhentai.net/search"))
	}

	@Test fun oneRequestThenGradualRecovery() = runTest {
		var now = 1L
		val gate = SourceTransfers { now }
		val rejected = runCatching { gate.transfer<Unit> { throw TooManyRequestExceptions("site", 47_000L) } }
		assertTrue(rejected.exceptionOrNull() is TooManyRequestExceptions)
		now += 23_000
		val passive = runCatching { gate.transfer { error("request during cooldown") } }.exceptionOrNull()
		assertEquals(24_000L, (passive as TooManyRequestExceptions).retryAfter)
		assertTrue(passive.url.isEmpty())
		assertEquals(1, SourceTransfers().transfer { 1 })
		now += 24_000
		suspend fun peak(count: Int): Int {
			var active = 0
			var peak = 0
			List(count) {
				async { gate.transfer { peak = maxOf(++active, peak); delay(10); active-- } }
			}.awaitAll()
			return peak
		}
		assertEquals(1, peak(3))
		assertEquals(2, peak(6))
		assertEquals(3, peak(6))
	}

	@Test fun cancellationReturnsCapacityAndQueuedCallsSeeTheLimit() = runTest {
		val gate = SourceTransfers { 0L }
		val hold = CompletableDeferred<Unit>()
		val jobs = List(3) { async(start = CoroutineStart.UNDISPATCHED) { gate.transfer { hold.await() } } }
		val rejection = async(start = CoroutineStart.UNDISPATCHED) {
			runCatching { gate.transfer<Unit> { throw TooManyRequestExceptions("site", 23_000L) } }
		}
		assertFalse(rejection.isCompleted)
		jobs.first().cancelAndJoin()
		assertTrue(rejection.await().isFailure)
		hold.complete(Unit)
		jobs.drop(1).awaitAll()
		assertEquals(23_000L, gate.remaining())
	}

	@Test fun lateResponseCannotShortenCooldown() = runTest {
		val gate = SourceTransfers { 0L }
		val hold = CompletableDeferred<Unit>()
		val late = async(start = CoroutineStart.UNDISPATCHED) {
			runCatching { gate.transfer<Unit> { hold.await(); throw TooManyRequestExceptions("site", 1_000L) } }
		}
		runCatching { gate.transfer<Unit> { throw TooManyRequestExceptions("site", 47_000L) } }
		hold.complete(Unit)
		assertTrue(late.await().isFailure)
		assertEquals(47_000L, gate.remaining())
	}
}
