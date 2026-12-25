package org.koitharu.kotatsu.core.db

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.core.db.entity.*
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.history.data.completeSavedDoujinshi
import org.koitharu.kotatsu.history.data.reachedSingleChapterEnd
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity

class DoujinshiCompletionTest {
    @Test fun onlyAtTheEndOutsideIncognito() {
        assertTrue(reachedSingleChapterEnd(false, 3L, 3L, 1f))
        for (progress in listOf(-1f, 0f, .99f, .99999f, 1.1f)) {
            assertFalse(reachedSingleChapterEnd(false, 3L, 3L, progress))
        }
        assertFalse(reachedSingleChapterEnd(true, 3L, 3L, 1f))
        assertFalse(reachedSingleChapterEnd(null, 3L, 3L, 1f))
        assertFalse(reachedSingleChapterEnd(false, null, 3L, 1f))
        assertFalse(reachedSingleChapterEnd(false, 2L, 3L, 1f))
    }

    private fun fixture(block: suspend MangaDatabase.() -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
        try {
            db.getFavouriteCategoriesDao().insert(
                FavouriteCategoryEntity(1, 1L, 0, "Test", "NEWEST", false, false, true, 0))
            db.block()
        } finally {
            db.close()
        }
    }

    private suspend fun MangaDatabase.seed(id: Long, tag: String? = null, saved: Boolean = true,
                                            source: String = "ny_nhentai_net_all") {
        val tags = if (tag == null) emptyList() else listOf(TagEntity(id, tag, tag, source, false))
        getTagsDao().upsert(tags)
        getMangaDao().upsert(MangaEntity(id, "Example", null, "/$id",
            "https://example.org/$id", -1f, false, null, "", null, null, null, source), tags)
        if (saved) getFavouritesDao().insert(FavouriteEntity(id, 1, 0, false, 100, 0))
    }

    @Test fun updatesOnlyTheLocalStatusAndPreservesLog() = fixture {
        seed(1)
        val dao = getScrobblingDao()
        dao.upsert(ScrobblingEntity(0, 0, 1, 1, "plan_to_read", 1, "note", .8f))
        dao.upsert(ScrobblingEntity(2, 0, 1, 77, "reading", 1, null, .5f))
        val dates = ReadingDates(1, "2026-01-01", null)
        dao.saveDates(dates)
        repeat(2) { completeSavedDoujinshi(1, 3) }
        val log = requireNotNull(dao.find(0, 1))
        assertEquals("completed", log.status)
        assertEquals("note", log.comment)
        assertEquals(.8f, log.rating, .0001f)
        assertEquals(1, log.chapter)
        assertEquals(dates, dao.dates(1))
        assertEquals("reading", dao.find(2, 1)?.status)
        assertEquals(2, dao.findAll(1).size)
    }

    @Test fun taggedDoujinshiWithoutStatusCanFinish() = fixture {
        seed(2, "Doujinshi", source = "TEST")
        completeSavedDoujinshi(2, 4)
        assertEquals("completed", getScrobblingDao().find(0, 2)?.status)
    }

    @Test fun skipsOtherTypesAndUnsavedTitles() = fixture {
        seed(3, "Manga")
        seed(4, "Manhwa")
        seed(5, saved = false)
        seed(6, source = "TEST")
        for (id in 3L..6L) {
            completeSavedDoujinshi(id, 3)
            assertNull(getScrobblingDao().find(0, id))
        }
    }

    @Test fun aPartialDownloadIsNotAOneShot() = fixture {
        seed(7)
        val chapters = (1..2).map { ChapterEntity(it.toLong(), 7, "Chapter", it.toFloat(), 0,
            "/$it", null, 0L, null, "TEST", it) }
        getChaptersDao().replaceAll(7, chapters)
        completeSavedDoujinshi(7, 1)
        assertNull(getScrobblingDao().find(0, 7))
        getChaptersDao().replaceAll(7, chapters.take(1))
        completeSavedDoujinshi(7, 1)
        assertEquals("completed", getScrobblingDao().find(0, 7)?.status)
    }
}
