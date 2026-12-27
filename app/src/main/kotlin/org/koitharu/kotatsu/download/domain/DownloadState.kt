package org.koitharu.kotatsu.download.domain

import androidx.work.Data
import org.koitharu.kotatsu.list.domain.ReadingProgress.Companion.PROGRESS_NONE
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.Manga
import java.time.Instant

data class DownloadState(
	val manga: Manga,
	val isIndeterminate: Boolean,
	val isPaused: Boolean = false,
	val isStopped: Boolean = false,
	val error: Throwable? = null,
	val errorMessage: String? = null,
	val totalChapters: Int = 0,
	val currentChapter: Int = 0,
	val totalPages: Int = 0,
	val currentPage: Int = 0,
	val eta: Long = -1L,
	val isStuck: Boolean = false,
	val isQueued: Boolean = false,
	val bytesPerSecond: Long = 0L,
	val localManga: LocalManga? = null,
	val downloadedChapters: Int = 0,
	val timestamp: Long = System.currentTimeMillis(),
	val priority: Int = 0,
	val isVerifying: Boolean = false,
	val restoredPages: Int = 0,
	val retryAtMillis: Long = 0L,
) {

	val max: Int = totalChapters * totalPages

	val progress: Int = if (max > 0) totalPages * currentChapter + currentPage + 1 else 0

	val percent: Float = if (max > 0) progress.toFloat() / max else PROGRESS_NONE

	val isFinalState: Boolean
		get() = localManga != null || (error != null && !isPaused)

	val isParticularProgress: Boolean
		get() = localManga == null && error == null && !isPaused && !isStopped && max > 0 && !isIndeterminate

	internal fun alreadySaved(local: LocalManga, count: Int) =
		copy(totalChapters = count, downloadedChapters = count).completed(local)

	internal fun completed(local: LocalManga) = copy(
		localManga = local,
		error = null,
		errorMessage = null,
		isPaused = false,
		isQueued = false,
		retryAtMillis = 0L,
		isStopped = false,
		isStuck = false,
		isIndeterminate = false,
		isVerifying = false,
		bytesPerSecond = 0L,
		eta = -1L,
		currentChapter = (totalChapters - 1).coerceAtLeast(0),
		currentPage = (totalPages - 1).coerceAtLeast(0),
	)

	fun toWorkData() = Data.Builder()
		.putLong(DATA_MANGA_ID, manga.id)
		.putInt(DATA_MAX, max)
		.putInt(DATA_PROGRESS, progress)
		.putLong(DATA_ETA, eta)
		.putBoolean(DATA_STUCK, isStuck)
		.putBoolean(DATA_QUEUED, isQueued)
		.putLong(DATA_SPEED, bytesPerSecond)
		.putLong("retry_at", retryAtMillis)
		.putBoolean("verifying", isVerifying)
		.putInt("restored_pages", restoredPages)
		.putInt("chapter_pages", totalPages)
		.putInt("saved_pages", (currentPage + 1).coerceIn(0, totalPages))
		.putLong(DATA_TIMESTAMP, timestamp)
		.putString(DATA_ERROR, errorMessage)
		.putInt(DATA_CHAPTERS, downloadedChapters)
		.putBoolean(DATA_INDETERMINATE, isIndeterminate)
		.putBoolean(DATA_PAUSED, isPaused)
		.putInt(DATA_PRIORITY, priority)
		.build()

	companion object {

		private const val DATA_MANGA_ID = "manga_id"
		private const val DATA_MAX = "max"
		private const val DATA_PROGRESS = "progress"
		private const val DATA_CHAPTERS = "chapter_cnt"
		private const val DATA_ETA = "eta"
		private const val DATA_QUEUED = "queued"
		private const val DATA_SPEED = "bytes_per_second"
		private const val DATA_STUCK = "stuck"
		const val DATA_TIMESTAMP = "timestamp"
		private const val DATA_ERROR = "error"
		private const val DATA_INDETERMINATE = "indeterminate"
		private const val DATA_PAUSED = "paused"
		private const val DATA_PRIORITY = "priority"

		fun getMangaId(data: Data): Long = data.getLong(DATA_MANGA_ID, 0L)

		fun isIndeterminate(data: Data): Boolean = data.getBoolean(DATA_INDETERMINATE, false)

		fun isPaused(data: Data): Boolean = data.getBoolean(DATA_PAUSED, false)

		fun getMax(data: Data): Int = data.getInt(DATA_MAX, 0)

		fun getError(data: Data): String? = data.getString(DATA_ERROR)

		fun getProgress(data: Data): Int = data.getInt(DATA_PROGRESS, 0)

		fun getEta(data: Data): Long = data.getLong(DATA_ETA, -1L)

		fun isQueued(data: Data): Boolean = data.getBoolean(DATA_QUEUED, false)

		fun retryAtMillis(data: Data): Long = data.getLong("retry_at", 0L)

		fun getSpeed(data: Data): Long = data.getLong(DATA_SPEED, 0L)
		fun isVerifying(data: Data) = data.getBoolean("verifying", false)
		fun restoredPages(data: Data) = data.getInt("restored_pages", 0)
		fun chapterPages(data: Data) = data.getInt("chapter_pages", 0)
		fun savedPages(data: Data) = data.getInt("saved_pages", 0)

		fun isStuck(data: Data): Boolean = data.getBoolean(DATA_STUCK, false)

		fun getTimestamp(data: Data): Instant = Instant.ofEpochMilli(data.getLong(DATA_TIMESTAMP, 0L))

		fun getDownloadedChapters(data: Data): Int = data.getInt(DATA_CHAPTERS, 0)

		fun getPriority(data: Data): Int = data.getInt(DATA_PRIORITY, 0)
	}
}
