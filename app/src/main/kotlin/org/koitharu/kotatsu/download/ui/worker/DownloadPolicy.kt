package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

internal object DownloadPolicy {
	const val MAX_TRANSFERS = 3
	private val slots = ConcurrentHashMap<String, Semaphore>()

	// All workers share a source limit. Backoff and manual pauses happen outside this block.
	suspend fun <T> transfer(source: String, block: suspend () -> T): T =
		slots.computeIfAbsent(source) { Semaphore(MAX_TRANSFERS) }.withPermit { block() }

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
