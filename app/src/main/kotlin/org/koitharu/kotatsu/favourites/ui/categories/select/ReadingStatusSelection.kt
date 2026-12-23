package org.koitharu.kotatsu.favourites.ui.categories.select

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

// UI events and job continuations run on Main. Only the storage callbacks switch to IO.
internal class ReadingStatusSelection(
	private val scope: CoroutineScope,
	private val save: suspend (ScrobblingStatus?) -> Unit,
	private val report: (Throwable) -> Unit,
) {
	private val selected = MutableStateFlow<ScrobblingStatus?>(null)
	val status: StateFlow<ScrobblingStatus?> = selected
	private var committed: ScrobblingStatus? = null
	private var revision = 0L
	private var pending: Job? = null

	fun initialize(value: ScrobblingStatus?) {
		if (revision == 0L) {
			committed = value
			selected.value = value
		}
	}

	fun reset() {
		++revision
		committed = null
		selected.value = null
	}

	fun toggle(value: ScrobblingStatus) {
		if (value != selected.value) submit(value)
	}

	fun clear() = submit(null)

	private fun submit(next: ScrobblingStatus?) {
		selected.value = next
		val request = ++revision
		val previous = pending
		pending = scope.launch {
			previous?.join()
			if (request != revision) return@launch
			try {
				save(next)
				committed = next
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				if (request == revision) {
					selected.value = committed
					report(e)
				}
			}
		}
	}
}
