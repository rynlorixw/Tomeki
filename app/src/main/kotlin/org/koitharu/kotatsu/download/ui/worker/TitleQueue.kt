package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** One ticket per worker, shared by its page coroutines. Never preempt the active title. */
internal class TitleQueue(private val clock: () -> Long = { System.nanoTime() / 1_000_000L }) {
	private val sequence = java.util.concurrent.atomic.AtomicLong()
	private val line = MutableStateFlow<List<Ticket>>(emptyList())

	inner class Ticket(priority: Int) {
		@Volatile
		var priority = priority
			private set

		@Synchronized fun changePriority(value: Int) {
			priority = value
			line.update { current ->
				if (this !in current) current else current.take(1) + current.drop(1).sortedWith(waitingOrder)
			}
		}

		// A resumed ticket keeps its original position among equal-priority waiters.
		private val order = sequence.getAndIncrement()

		private var resumeAt: Long? = null

		// All page jobs share the same ticket. A late response must not shorten a longer wait.
		@Synchronized fun deferFor(millis: Long) {
			val deadline = clock() + millis
			resumeAt = maxOf(resumeAt ?: deadline, deadline)
			leave()
		}

		@Synchronized private fun enqueueOrWait(): Long {
			val remaining = resumeAt?.minus(clock()) ?: 0L
			if (remaining > 0) return remaining
			resumeAt = null
			line.update { current ->
				if (this in current) current
				else current.take(1) + (current.drop(1) + this)
					.sortedWith(waitingOrder)
			}
			return 0L
		}

		suspend fun awaitTurn() {
			while (true) {
				val wait = enqueueOrWait()
				if (wait > 0) {
					kotlinx.coroutines.delay(wait)
					continue
				}
				val queue = line.first { it.firstOrNull() === this || this !in it }
				if (queue.firstOrNull() === this) return
			}
		}

		fun leave() {
			line.update { it - this }
		}

		private val waitingOrder = compareByDescending<Ticket> { it.priority }.thenBy { it.order }
	}
}

/** Rolling payload rate. Native image responses arrive in whole-page bursts. */
internal class TransferRate(private val now: () -> Long) {
	private val samples = ArrayDeque<Pair<Long, Long>>()
	private var start = now()
	private var pageBytes = 0L
	private var received = 0L

	@Synchronized
	fun reset() {
		start = now()
		samples.clear()
		pageBytes = 0L
		received = 0L
	}

	@Synchronized
	fun record(bytes: Long) {
		if (bytes <= 0) return
		val time = now()
		val previous = samples.lastOrNull()
		if (previous != null && time - previous.first < 250L) {
			samples.removeLast()
			samples.addLast(previous.first to (previous.second + bytes))
		} else samples.addLast(time to bytes)
		while (samples.first().first < time - 15_000L) samples.removeFirst()
	}

	@Synchronized
	fun completedPage(bytes: Long) {
		if (bytes <= 0) return
		pageBytes += bytes
		received++
	}

	@Synchronized
	fun remainingMillis(pages: Int): Long? {
		val rate = bytesPerSecond()
		if (received == 0L || pages <= 0 || rate <= 0L) return null
		return (pageBytes.toDouble() / received * pages * 1000 / rate).toLong().coerceAtLeast(1000L)
	}

	@Synchronized
	fun bytesPerSecond(): Long {
		val end = now()
		val from = maxOf(start, end - 15_000L)
		while (samples.isNotEmpty() && samples.first().first < from) samples.removeFirst()
		return samples.sumOf { it.second } * 1000L / (end - from).coerceAtLeast(1000L)
	}
}

internal fun formatRate(bytesPerSecond: Long): String = when {
	bytesPerSecond < 1000L -> "$bytesPerSecond B/s"
	bytesPerSecond < 1_000_000L -> String.format(java.util.Locale.getDefault(), "%.1f kB/s", bytesPerSecond / 1000.0)
	else -> String.format(java.util.Locale.getDefault(), "%.2f MB/s", bytesPerSecond / 1_000_000.0)
}
