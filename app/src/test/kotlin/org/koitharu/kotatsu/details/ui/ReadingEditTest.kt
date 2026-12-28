package org.koitharu.kotatsu.details.ui

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.core.model.TestMangaSource
import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

class ReadingEditTest {
    private val history = HistoryEntity(99, 1, 2, 101, 18, 12f, .24f, 0, 3)
    private val row = ScrobblingEntity(0, 0, 99, 99, "reading", 1, "local note", .72f)
    private val original = ReadingRecord(99, ReadingLog(rating = 7), row, history)
    private fun chapter(id: Long, n: Float, group: String = "A") =
        MangaChapter(id, null, n, 0, "/$id", null, 0, group, TestMangaSource)
    private val chapters = listOf(
        chapter(101, 50f), chapter(102, 50.5f, "B"), chapter(103, 50.5f), chapter(104, 51f),
    )

    @Test fun dateOrStatusPreservesRatingAndPage() {
        val next = ReadingEdit(original, log = original.log.copy(start = LocalDate.of(2025, 1, 1)),
            status = "on_hold").result(emptyList(), 99)
        assertSame(history, next.history)
        assertEquals(.72f, requireNotNull(next.local).rating, 0f)
        assertEquals(row.comment, next.local?.comment)
        assertEquals("on_hold", next.local?.status)
        assertSame(history, ReadingEdit(original, chapterId = 101).result(chapters, 99).history)
    }

    @Test fun fractionalChapterUsesItsIdInTheCorrectBranch() {
        val edit = ReadingEdit(original, chapterId = 103)
        val result = requireNotNull(edit.result(chapters, 30).history)
        assertEquals(history.copy(updatedAt = 30, chapterId = 103, page = 0, scroll = 0f, percent = 1f / 3), result)
        assertFalse(edit.result(chapters, 30).matches(original))
        assertSame(row, edit.result(chapters, 30).local)
    }

    @Test fun ambiguousOrMissingChapterIsRejected() {
        val edit = ReadingEdit(original, chapterId = 103)
        assertTrue(runCatching { edit.result(chapters + chapter(103, 53f), 30) }.isFailure)
        assertTrue(runCatching { edit.result(emptyList(), 30) }.isFailure)
    }

    @Test fun changesSinceSavePreventUndoEvenAtSameTimestamp() {
        val after = ReadingEdit(original, chapterId = 104).result(chapters, 100)
        assertTrue(after.matches(after.copy(local = row.copy(row.status, row.comment, row.rating))))
        assertFalse(after.matches(after.copy(history = after.history?.copy(page = 3))))
        assertFalse(after.matches(after.copy(local = row.copy("completed", row.comment, row.rating))))
        assertTrue(requireNotNull(after.history).percent < 1f)
    }

    @Test fun firstChapterDoesNotReviveOldDeletedPage() {
        val previous = original.copy(history = history.copy(deletedAt = 12))
        val after = ReadingEdit(previous, chapterId = 101).result(chapters, 30)
        assertEquals(HistoryEntity(99, 30, 30, 101, 0, 0f, 0f, 0, 3), after.history)
    }

    @Test fun statusRoundTripMatchesLibrary() {
        for (status in ScrobblingStatus.entries) assertEquals(status, status.localValue().readingStatus())
        assertEquals("plan_to_read", ScrobblingStatus.PLANNED.localValue())
        assertEquals("rereading", ScrobblingStatus.RE_READING.localValue())
    }
}
