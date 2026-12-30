package org.koitharu.kotatsu.details.ui

import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

internal data class ReadingRecord(
    val id: Long,
    val log: ReadingLog,
    val local: ScrobblingEntity?,
    val history: HistoryEntity?,
) {
    val chapterId get() = history?.takeIf { it.deletedAt == 0L }?.chapterId

    // ScrobblingEntity uses reference equality. Compare the actual fields before Save and Undo.
    fun matches(other: ReadingRecord): Boolean = id == other.id && log == other.log &&
        history == other.history && local?.id == other.local?.id && local?.status == other.local?.status &&
        local?.rating == other.local?.rating && local?.comment == other.local?.comment &&
        local?.targetId == other.local?.targetId && local?.chapter == other.local?.chapter
}

internal data class ReadingEdit(
    val original: ReadingRecord,
    val log: ReadingLog = original.log,
    val status: String? = original.local?.status,
    val chapterId: Long? = original.chapterId,
    val saving: Boolean = false,
    val failed: Boolean = false,
) {
    val changed get() = log != original.log || status != original.local?.status || chapterId != original.chapterId

    fun result(chapters: List<MangaChapter>, now: Long): ReadingRecord {
        require(log.valid)
        val row = original.local
        val updated = if (status == row?.status && log.rating == original.log.rating) row else {
            val rating = if (log.rating == original.log.rating && row != null) row.rating else log.rating / 10f
            row?.copy(status, row.comment, rating)
                ?: ScrobblingEntity(0, 0, original.id, original.id, status, 0, null, rating)
        }
        val position = if (chapterId == original.chapterId) original.history else {
            val target = requireNotNull(chapters.singleOrNull { it.id == chapterId })
            val branch = chapters.filter { it.branch == target.branch }
            val index = branch.indexOfFirst { it.id == target.id }
            // A correction means resume at the first page, even if this is the final chapter.
            HistoryEntity(
                mangaId = original.id,
                createdAt = original.history?.takeIf { it.deletedAt == 0L }?.createdAt ?: now,
                updatedAt = now, chapterId = target.id, page = 0, scroll = 0f,
                percent = index.toFloat() / branch.size, deletedAt = 0L, chaptersCount = branch.size,
            )
        }
        return original.copy(log = log, history = position, local = updated)
    }
}

internal fun String?.readingStatus(): ScrobblingStatus? = when (this?.lowercase()) {
    "reading", "current", "watching" -> ScrobblingStatus.READING
    "plan_to_read", "planned", "planning" -> ScrobblingStatus.PLANNED
    "completed" -> ScrobblingStatus.COMPLETED
    "on_hold", "paused" -> ScrobblingStatus.ON_HOLD
    "rereading", "re_reading", "repeating", "rewatching" -> ScrobblingStatus.RE_READING
    "dropped" -> ScrobblingStatus.DROPPED
    else -> null
}

internal fun ScrobblingStatus.localValue() = when (this) {
    ScrobblingStatus.PLANNED -> "plan_to_read"
    ScrobblingStatus.RE_READING -> "rereading"
    else -> name.lowercase()
}
