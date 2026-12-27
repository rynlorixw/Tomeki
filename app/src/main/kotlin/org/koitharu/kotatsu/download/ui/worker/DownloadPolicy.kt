package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

internal object DownloadPolicy {
	const val MAX_TRANSFERS = 3
	private val galleryUrl = Regex("""https://nhentai[.]net/g/[0-9]+/?(?:[?#].*)?""", RegexOption.IGNORE_CASE)
	fun isSingleGallery(url: String) = galleryUrl.matches(url)

	private val slots = ConcurrentHashMap<String, SourceTransfers>()

	private fun gate(source: String) = slots.computeIfAbsent(source) { SourceTransfers() }

	fun remaining(source: String) = slots[source]?.remaining() ?: 0L

	suspend fun <T> transfer(source: String, block: suspend () -> T): T = gate(source).transfer(block)

	fun retryDelay(error: IOException, retries: Int): Long? {
		if (error is TooManyRequestExceptions) {
			return error.getRetryDelay().coerceAtLeast(1_000L).takeIf { retries < 2 && it <= 7_200_000L }
		}
		// The JNI bridge reports a generic IOException with the transport cause in its message.
		if (error is SocketTimeoutException || error.message.orEmpty().contains("timed out", ignoreCase = true)) {
			return if (retries < 3) 1_000L shl retries else null
		}
		return if (retries < 2) 2_000L else null
	}
}

// The queue owns delays. This gate never sleeps holding a connection or a permit.
// After a 429, release a single probe first. Successful transfers gradually restore throughput.
internal class SourceTransfers(private val clock: () -> Long = { System.nanoTime() / 1_000_000L }) {
	private data class State(
		val active: Int = 0,
		val limit: Int = DownloadPolicy.MAX_TRANSFERS,
		val successes: Int = 0,
		val deadline: Long? = null,
		val generation: Long = 0,
	)

	private val state = MutableStateFlow(State())
	fun remaining(): Long = state.value.deadline?.let { (it - clock()).coerceAtLeast(0) } ?: 0L

	private suspend fun enter(): Long {
		while (true) {
			val current = state.value
			val wait = remaining()
			if (wait > 0) throw TooManyRequestExceptions("", wait)
			if (current.active >= current.limit) {
				state.first { it != current }
			} else if (state.compareAndSet(current, current.copy(active = current.active + 1))) {
				return current.generation
			}
		}
	}

	suspend fun <T> transfer(block: suspend () -> T): T {
		val generation = enter()
		var delay = 0L
		var success = false
		try {
			return block().also { success = true }
		} catch (e: TooManyRequestExceptions) {
			delay = e.getRetryDelay().coerceAtLeast(1_000L)
			throw e
		} finally {
			while (true) {
				val current = state.value
				val released = current.copy(active = current.active - 1)
				val next = when {
					delay > 0 -> {
						val deadline = clock() + delay.coerceAtMost(Long.MAX_VALUE / 2)
						released.copy(limit = 1, successes = 0, generation = current.generation + 1,
							deadline = maxOf(current.deadline ?: deadline, deadline))
					}
					!success || generation != current.generation || current.limit >= DownloadPolicy.MAX_TRANSFERS -> released
					current.successes + 1 >= current.limit * 3 -> released.copy(limit = current.limit + 1, successes = 0, deadline = null)
					else -> released.copy(successes = current.successes + 1, deadline = null)
				}
				if (state.compareAndSet(current, next)) break
			}
		}
	}
}
