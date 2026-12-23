package org.koitharu.kotatsu.details.ui

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.favourites.data.ShelfChapter

class ReadingLogTest {
    private val day = LocalDate.of(2026, 12, 17)

    @Test fun fillOnlyBlanks() {
        val old = ReadingLog(day, null, 7)
        val next = old.fill(ReadingLog(day.minusDays(2), day, 9))
        assertEquals(ReadingLog(day, day, 7), next)
        assertEquals(next, next.fill(ReadingLog(day, day, 9)))
    }

    @Test fun ignoreConflictingDate() {
        val old = ReadingLog(day)
        assertEquals(old, old.fill(ReadingLog(finish = day.minusDays(1))))
        assertFalse(ReadingLog(rating = 11).valid)
    }

    @Test fun allowFinishOnlyAndSameDay() {
        assertTrue(ReadingLog(finish = day).valid)
        assertEquals(ReadingLog(day, day, 10), ReadingLog(finish = day).fill(ReadingLog(day, null, 10)))
    }

    @Test fun libraryShowsReadingPosition() {
        val book = ShelfChapter(1, 150f, 112, false, 0, null, null)
        assertEquals("Ch. 112/150", book.chapterLabel())
        assertTrue(book.unread)
        assertEquals("Ch. 112.5/150", book.copy(historyChapter = 112.5f).chapterLabel())
        assertEquals("Ch. 1/120", book.copy(progress = 0, latest = 120f).chapterLabel())
        assertEquals("Ch. 40/40", book.copy(progress = 40, latest = 40f).chapterLabel())
        assertEquals("Ch. 112", book.copy(latest = null).chapterLabel())
        assertEquals("Ch. 1", book.copy(latest = 1f).chapterLabel(gallery = true))
        assertFalse(book.copy(historyChapter = 150f).unread)
    }

    @Test fun chapterStatus() {
        val read = ShelfChapter(1, 134f, 134, false, 0, null, null)
        assertFalse(read.unread)
        assertTrue(read.copy(latest = 134.5f).unread)
        assertTrue(read.copy(latest = 135f).unread)
        assertFalse(read.copy(latest = null).unread)
        assertTrue(read.copy(newCount = 1, finished = true).unread)
    }
}
