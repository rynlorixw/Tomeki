package org.koitharu.kotatsu.download.ui.worker

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.parser.ParserMangaRepository
import org.koitharu.kotatsu.parsers.model.MangaSource
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadSlowdownDispatcher @Inject constructor(
	private val mangaRepositoryFactory: MangaRepository.Factory,
) {
	private val pacing = ConcurrentHashMap<String, RequestSpacing>()

	suspend fun delay(source: MangaSource, wait: suspend (Long) -> Boolean = { kotlinx.coroutines.delay(it); false }) {
		val repo = mangaRepositoryFactory.create(source) as? ParserMangaRepository ?: return
		if (repo.isSlowdownEnabled()) {
			pacing.computeIfAbsent(source.name) { RequestSpacing(SystemClock::elapsedRealtime) }.acquire(wait)
		}
	}
}

internal class RequestSpacing(private val clock: () -> Long) {
	private var lastStart: Long? = null

	// Recheck after waking. Other workers can wake together or a visible page can take priority.
	suspend fun acquire(wait: suspend (Long) -> Boolean) {
		var visible = false
		while (true) {
			val remaining = synchronized(this) {
				val now = clock()
				val left = lastStart?.let { 1_600L - (now - it) } ?: 0L
				if (visible || left <= 0) {
					lastStart = now
					return
				}
				left
			}
			visible = wait(remaining)
		}
	}
}
