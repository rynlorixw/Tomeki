package org.koitharu.kotatsu.parsers.util.suspendlazy

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable

interface SuspendLazy<out T> {
	suspend fun get(): T
	fun peek(): T?
}

private class SuspendLazyImpl<T>(
	private val dispatcher: CoroutineDispatcher? = null,
	private val initializer: suspend () -> T,
) : SuspendLazy<T> {
	private val mutex = Mutex()

	@Volatile
	private var cached: Any? = UNINITIALIZED

	@Suppress("UNCHECKED_CAST")
	override suspend fun get(): T {
		val current = cached
		if (current !== UNINITIALIZED) return current as T
		return mutex.withLock {
			val second = cached
			if (second !== UNINITIALIZED) {
				second as T
			} else {
				val value = if (dispatcher != null) {
					withContext(dispatcher) { initializer() }
				} else {
					initializer()
				}
				cached = value
				value
			}
		}
	}

	@Suppress("UNCHECKED_CAST")
	override fun peek(): T? {
		val current = cached
		return if (current === UNINITIALIZED) null else current as T
	}

	private object UNINITIALIZED
}

fun <T> suspendLazy(
	dispatcher: CoroutineDispatcher? = null,
	initializer: suspend () -> T,
): SuspendLazy<T> = SuspendLazyImpl(dispatcher, initializer)

suspend fun <T> SuspendLazy<T>.getOrNull(): T? = runCatchingCancellable { get() }.getOrNull()

suspend fun <T> SuspendLazy<T>.getOrDefault(defaultValue: T): T =
	runCatchingCancellable { get() }.getOrDefault(defaultValue)
