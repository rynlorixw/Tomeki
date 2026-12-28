package org.koitharu.kotatsu.details.ui

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.ReadingDates
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.core.model.TestMangaSource
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import java.time.LocalDate

class ReadingEditorTest {
    @Test fun saveUndoAndConflictUseOneLocalRecord() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
        try {
            val id = 782042L
            val history = db.getHistoryDao()
            val logs = db.getScrobblingDao()
            val original = HistoryEntity(id, 1, 2, 55, 12, 13f, .21f, 0, 2)
            val dates = ReadingDates(id, "2025-01-01", null)
            db.getFavouriteCategoriesDao().insert(
                FavouriteCategoryEntity(1, 1L, 0, "Shelf", "NEWEST", false, false, true, 0))
            db.getMangaDao().upsert(MangaEntity(id, "Test", null, "/test", "https://example.org/test",
                -1f, false, null, "", null, null, null, "TEST"))
            db.getFavouritesDao().insert(FavouriteEntity(id, 1, 0, false, 100, 0))
            history.insert(original)
            logs.saveDates(dates)
            logs.upsert(ScrobblingEntity(0, 0, id, id, "reading", 1, "note", .8f))
            logs.upsert(ScrobblingEntity(2, 0, id, 77, "reading", 1, null, .5f))
            val chapters = listOf(55L, 56L).mapIndexed { i, key ->
                MangaChapter(key, null, 50f + i / 2f, 0, "/$key", null, 0, null, TestMangaSource)
            }
            val model = ReadingLogViewModel(context, db)
            suspend fun correct(): ReadingNotice.Saved {
                withContext(Dispatchers.Main) { model.startEdit(id) }
                val draft = model.editor.filterNotNull().first()
                withContext(Dispatchers.Main) {
                    model.edit(draft.copy(status = "on_hold", chapterId = 56,
                        log = draft.log.copy(rating = 7, finish = LocalDate.of(2025, 2, 1))))
                    model.saveEdit(chapters)
                }
                val saved = model.notice.filterNotNull().first() as ReadingNotice.Saved
                assertEquals(56L, history.find(id)?.chapterId)
                assertEquals("on_hold", logs.find(0, id)?.status)
                assertEquals("reading", logs.find(2, id)?.status)
                assertEquals("2025-02-01", logs.dates(id)?.finished)
                return saved
            }
            withTimeout(10_000L) {
                val saved = correct()
                withContext(Dispatchers.Main) { model.finishNotice(saved, true) }
                history.observe(id).first { it == original }
                assertEquals("reading", logs.find(0, id)?.status)
                assertEquals(dates, logs.dates(id))
                val corrected = correct()
                val advanced = requireNotNull(history.find(id)).copy(page = 16)
                history.update(advanced)
                withContext(Dispatchers.Main) { model.finishNotice(corrected, true) }
                model.notice.first { it is ReadingNotice.Failed }
                assertEquals(advanced, history.find(id))
                assertEquals("on_hold", logs.find(0, id)?.status)
            }
        } finally {
            db.close()
        }
    }
}
