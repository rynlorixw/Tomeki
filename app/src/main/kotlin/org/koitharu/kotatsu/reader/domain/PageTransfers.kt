package org.koitharu.kotatsu.reader.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/** Share the file, never an open stream. Each speculative caller owns a dedicated child job. */
internal class PageTransfers(private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000 }) {
	private class Transfer(val speculativeOwner: Job?, now: Long) {
		val result = CompletableDeferred<File?>()
		@Volatile var lastByte = now
	}

	private val active = ConcurrentHashMap<String, Transfer>()

	suspend fun fetch(
		url: String,
		speculative: Boolean = false,
		load: suspend (onBytes: () -> Unit) -> File,
	): File {
		val context = currentCoroutineContext()
		val mine = Transfer(if (speculative) context.job else null, clockMillis())
		while (true) {
			context.ensureActive()
			val current = active.putIfAbsent(url, mine) ?: break
			// A visible page inherits a useful preload, even if the transfer takes several
			// seconds. Only take over a stalled details job, after its stream has closed.
			if (!speculative && current.speculativeOwner != null) {
				while (!current.result.isCompleted) {
					val remaining = STALL_MS - (clockMillis() - current.lastByte)
					if (remaining <= 0) {
						current.speculativeOwner.cancel()
						break
					}
					withTimeoutOrNull(remaining) { current.result.join() }
				}
			}
			current.result.await()?.let { return it }
		}
		try {
			val file = load { mine.lastByte = clockMillis() }
			mine.result.complete(file)
			return file
		} catch (e: Throwable) {
			// Allow one normal reader attempt after a timed-out preload. Share server errors.
			if (e !is CancellationException && !(speculative && e is SocketTimeoutException)) {
				mine.result.completeExceptionally(e)
			}
			throw e
		} finally {
			active.remove(url, mine)
			// Cancellation (e.g. leaving Details) releases waiters to elect one new owner.
			if (!mine.result.isCompleted) mine.result.complete(null)
		}
	}

	private companion object {
		const val STALL_MS = 5_000L
	}
}
