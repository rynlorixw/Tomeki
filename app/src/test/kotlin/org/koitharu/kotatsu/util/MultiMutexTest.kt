package org.koitharu.kotatsu.util

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.core.util.MultiMutex

class MultiMutexTest {

	@Test
	fun singleLock() = runTest {
		val mutex = MultiMutex<Int>()
		mutex.lock(1)
		mutex.lock(2)
		mutex.unlock(1)
		assert(mutex.size == 1)
		mutex.unlock(2)
		assert(mutex.isEmpty())
	}

	@Test
	fun doubleLock() = runTest {
		val mutex = MultiMutex<Int>()
		mutex.lock(1)
		// Queue the waiter deterministically before releasing the first owner.
		val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
			mutex.lock(1)
		}
		assert(!waiter.isCompleted)
		assertEquals(1, mutex.size)
		mutex.unlock(1)
		withTimeout(1000) { waiter.join() }
		try {
			assertNull(withTimeoutOrNull(1000) { mutex.lock(1) })
		} finally {
			mutex.unlock(1)
		}
		assertEquals(0, mutex.size)
	}

	@Test
	fun cancellation() = runTest {
		val mutex = MultiMutex<Int>()
		mutex.lock(1)
		val job = launch {
			try {
				mutex.lock(1)
			} finally {
				mutex.unlock(1)
			}
		}
		withTimeout(2000) {
			job.cancelAndJoin()
		}
	}
}
