package org.koitharu.kotatsu.download.ui.worker

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

internal object PageRecovery {
	fun isTransient(error: IOException): Boolean =
		error is SocketTimeoutException || error is SocketException ||
		(error is ProtocolException && error.message.orEmpty().startsWith("unexpected end of stream", true)) ||
		error.message == "Incomplete image response" || error.message.orEmpty().let {
			it.startsWith("ERR|Network/transport error") || it.contains("timed out", ignoreCase = true)
		}

	// Each round drains all ready pages before retrying. Only the last round may
	// ask for manual recovery of a transport failure, one prompt at a time.
	suspend fun run(size: Int, fetch: suspend (index: Int, attempt: Int, final: Boolean) -> Unit) {
		var pending = (0 until size).toList()
		for (attempt in 0..3) {
			if (pending.isEmpty()) return
			if (attempt > 0) delay(1_000L shl (attempt - 1))
			val last = attempt == 3
			val retry = BooleanArray(pending.size)
			val next = AtomicInteger()
			coroutineScope {
				// Keep retries below the initial concurrency when the host is struggling.
				val parallelism = when (attempt) {
					0 -> DownloadPolicy.MAX_TRANSFERS
					3 -> 1
					else -> 2
				}
				repeat(minOf(parallelism, pending.size)) {
					launch {
						while (true) {
							val slot = next.getAndIncrement()
							val index = pending.getOrNull(slot) ?: break
							try {
								fetch(index, attempt, last)
							} catch (e: IOException) {
								if (last || !isTransient(e)) throw e
								retry[slot] = true
							}
						}
					}
				}
			}
			pending = pending.filterIndexed { slot, _ -> retry[slot] }
		}
	}
}
