package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleQueueTest {
	@Test
	fun changingPriorityInPlaceReordersWaitersWithoutInterruptingCurrentTitle() = runTest {
		val queue = TitleQueue()
		val active = queue.Ticket(0)
		active.awaitTurn()
		val order = mutableListOf<Int>()
		fun waitFor(number: Int, ticket: TitleQueue.Ticket) = launch(start = CoroutineStart.UNDISPATCHED) {
			ticket.awaitTurn()
			order.add(number)
			ticket.leave()
		}
		val second = waitFor(2, queue.Ticket(0))
		val promoted = queue.Ticket(0)
		val third = waitFor(3, promoted)
		promoted.changePriority(1)
		assertTrue(order.isEmpty())
		active.leave()
		second.join()
		third.join()
		assertEquals(listOf(3, 2), order)
	}

	@Test
	fun rateLimitedTitleYieldsUntilItsLongestCooldownEnds() = runTest {
		val queue = TitleQueue { testScheduler.currentTime }
		val first = queue.Ticket(1)
		val second = queue.Ticket(0)
		first.awaitTurn()
		val next = launch(start = CoroutineStart.UNDISPATCHED) { second.awaitTurn() }
		first.deferFor(30_000)
		val retry = launch(start = CoroutineStart.UNDISPATCHED) { first.awaitTurn() }
		first.deferFor(2_000)
		next.join()
		assertEquals(0L, testScheduler.currentTime)
		second.leave()
		retry.join()
		assertEquals(30_000L, testScheduler.currentTime)
		first.leave()
	}

	@Test
	fun eightTitlesTakeTurnsAndEachCanReadTwoPages() = runTest {
		val queue = TitleQueue()
		val order = mutableListOf<Int>()
		val tickets = List(8) { queue.Ticket(0) }
		val jobs = tickets.mapIndexed { index, ticket ->
			launch(start = CoroutineStart.UNDISPATCHED) {
				ticket.awaitTurn()
				ticket.awaitTurn()
				order.add(index)
			}
		}
		for (index in jobs.indices) {
			jobs[index].join()
			assertEquals((0..index).toList(), order)
			tickets[index].leave()
		}
	}

	@Test
	fun cancelledWaiterDoesNotBlockPriorityOrResume() = runTest {
		val queue = TitleQueue()
		val first = queue.Ticket(0)
		first.awaitTurn()
		val order = mutableListOf<Int>()
		fun waitFor(id: Int, ticket: TitleQueue.Ticket) = launch(start = CoroutineStart.UNDISPATCHED) {
			try {
				ticket.awaitTurn()
				order.add(id)
			} finally {
				ticket.leave()
			}
		}
		val cancelled = waitFor(2, queue.Ticket(0))
		val normal = waitFor(3, queue.Ticket(0))
		val priority = waitFor(4, queue.Ticket(1))
		cancelled.cancelAndJoin()
		assertTrue(order.isEmpty())
		first.leave()
		val resumed = waitFor(1, first)
		priority.join()
		normal.join()
		resumed.join()
		assertEquals(listOf(4, 1, 3), order)
	}

	@Test
	fun resumedTitleGoesNextWithoutInterruptingCurrentTransfer() = runTest {
		val queue = TitleQueue()
		val resumed = queue.Ticket(0)
		resumed.awaitTurn()
		resumed.leave()
		val active = queue.Ticket(0)
		active.awaitTurn()
		val waiting = queue.Ticket(0)
		val order = mutableListOf<Int>()
		val jobs = listOf(waiting, resumed).mapIndexed { i, ticket ->
			launch(start = CoroutineStart.UNDISPATCHED) {
				ticket.awaitTurn()
				order.add(i)
				ticket.leave()
			}
		}
		assertTrue(order.isEmpty())
		active.leave()
		jobs.forEach { it.join() }
		assertEquals(listOf(1, 0), order)
	}

	@Test
	fun countsCompletedBytesAndExpiresIdleSamples() {
		var time = 0L
		val rate = TransferRate { time }
		time = 2000L
		rate.record(1_000_000)
		rate.record(500_000)
		assertEquals(750_000L, rate.bytesPerSecond())
		time = 18_000L
		assertEquals(0L, rate.bytesPerSecond())
		rate.record(1_000_000)
		rate.reset()
		assertEquals(0L, rate.bytesPerSecond())
	}
}
