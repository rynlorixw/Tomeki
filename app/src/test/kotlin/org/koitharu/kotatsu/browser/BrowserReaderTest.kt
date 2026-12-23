package org.koitharu.kotatsu.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.discover.data.testManga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.reader.ui.ReaderState

class BrowserReaderTest {
    private val manga = testManga("Sample", "/series/sample")
    private val book = BrowserBook(manga.publicUrl, manga, saved = false, resume = null)

    @Test fun unknownAndEmptyChaptersDoNotInventAReadingPosition() {
        assertNull(book.readerTarget())
        assertNull(book.copy(saved = true, manga = manga.copy(chapters = emptyList())).readerTarget())
    }

    @Test fun readFirstStartsOnTheActualOpeningChapterEvenForASavedBook() {
        val opening = MangaChapter(
            id = 705L, title = "Prologue", number = 0.5f, volume = 0, url = "/chapter/intro",
            scanlator = null, uploadDate = 0L, branch = null, source = manga.source,
        )
        val volume = manga.copy(chapters = listOf(opening, opening.copy(id = 713L, number = 1f, url = "/chapter/1")))
        for (saved in listOf(false, true)) {
            val target = book.copy(manga = volume, saved = saved).readerTarget()
            assertEquals(ReaderState(705L, 0, 0), target?.state)
        }
    }

    @Test fun continueUsesTheExactOffsetEvenWithoutMembershipOrAFreshChapterList() {
        val original = ReaderState(713L, 26, 184)
        for (saved in listOf(false, true)) {
            val target = book.copy(saved = saved, resume = original).readerTarget()
            assertEquals(original, target?.state)
        }
    }
}
