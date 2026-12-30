package org.koitharu.kotatsu.reader.domain

import java.io.File
import java.net.SocketTimeoutException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTransfersTest {
	private val image = File("synthetic.jpg")

	@Test fun timedOutPreloadReleasesReadersToOneSharedAttempt() = runTest {
		val transfers = PageTransfers { testScheduler.currentTime }
		launch(start = CoroutineStart.UNDISPATCHED) {
			val error = runCatching {
				transfers.fetch("a", speculative = true) { delay(100); throw SocketTimeoutException() }
			}.exceptionOrNull()
			assertTrue(error is SocketTimeoutException)
		}
		var attempts = 0
		val readers = List(3) {
			async { transfers.fetch("a") { attempts++; delay(10); image } }
		}
		readers.forEach { assertEquals(image, it.await()) }
		assertEquals(1, attempts)
	}

	@Test fun activeSlowTransferSurvivesAndIsShared() = runTest {
		val transfers = PageTransfers { testScheduler.currentTime }
		val owner = async(start = CoroutineStart.UNDISPATCHED) {
			transfers.fetch("a", speculative = true) { pulse ->
				repeat(4) {
					delay(3_000L)
					pulse()
				}
				image
			}
		}
		val second = async { transfers.fetch("a") { error("Duplicate request") } }
		assertEquals(image, transfers.fetch("a") { error("Duplicate request") })
		assertEquals(image, second.await())
		assertEquals(image, owner.await())
	}

	@Test fun stalledTransferClosesBeforeOneReplacementStarts() = runTest {
		val transfers = PageTransfers { testScheduler.currentTime }
		var closed = false
		launch(start = CoroutineStart.UNDISPATCHED) {
			transfers.fetch("a", speculative = true) {
				try {
					awaitCancellation()
				} finally {
					withContext(NonCancellable) { delay(100L) }
					closed = true
				}
			}
		}
		var calls = 0
		val readers = List(3) {
			async {
				transfers.fetch("a") {
					assertTrue(closed)
					calls++
					delay(10L)
					image
				}
			}
		}
		readers.forEach { assertEquals(image, it.await()) }
		assertEquals(1, calls)
	}

	@Test fun cancellingAWaiterDoesNotCancelOwnerAndKeysAreReleased() = runTest {
		val transfers = PageTransfers { testScheduler.currentTime }
		val finish = CompletableDeferred<Unit>()
		val owner = async(start = CoroutineStart.UNDISPATCHED) {
			transfers.fetch("a") { finish.await(); image }
		}
		val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
			transfers.fetch("a") { error("Duplicate request") }
		}
		waiter.cancelAndJoin()
		assertTrue(owner.isActive)
		assertEquals(image, transfers.fetch("b") { image })
		finish.complete(Unit)
		assertEquals(image, owner.await())
		val next = File("new.jpg")
		assertEquals(next, transfers.fetch("a") { next })
	}
}
