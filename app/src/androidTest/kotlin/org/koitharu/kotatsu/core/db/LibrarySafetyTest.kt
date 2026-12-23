package org.koitharu.kotatsu.core.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.bookmarks.data.BookmarkEntity
import org.koitharu.kotatsu.bookmarks.data.TITLE_MARKER_CHAPTER
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity

@RunWith(AndroidJUnit4::class)
class LibrarySafetyTest {
	private suspend fun MangaDatabase.withFixture(block: suspend (MangaDatabase) -> Unit) {
		try { block(this) } finally { close() }
	}

	@Test fun quickAddUndoLeavesNewerEditsAndOtherShelvesAlone() = runBlocking {
		val ctx = InstrumentationRegistry.getInstrumentation().targetContext
		Room.inMemoryDatabaseBuilder(ctx, MangaDatabase::class.java).build().withFixture { db ->
			db.getMangaDao().upsert(MangaEntity(1, "Sample", null, "/1", "https://example.org/1",
				-1f, false, null, "", null, null, null, "TEST"))
			for (id in 1..2) db.getFavouriteCategoriesDao().insert(
				FavouriteCategoryEntity(id, 1L, 0, "Shelf $id", "NEWEST", false, false, true, 0))
			val dao = db.getFavouritesDao()
			val original = FavouriteEntity(1, 1, 0, false, 100, 0)
			val other = original.copy(categoryId = 2)
			dao.insert(other)
			for (edited in listOf(original.copy(isPinned = true), original.copy(createdAt = 101),
				original.copy(sortKey = 2))) {
				dao.insert(edited)
				assertFalse(dao.undoQuickAdd(original))
				assertEquals(setOf(edited, other), dao.findAllRaw(1L).toSet())
			}
			dao.insert(original)
			assertTrue(dao.undoQuickAdd(original))
			assertFalse(dao.undoQuickAdd(original))
			assertEquals(listOf(other), dao.findAllRaw(1L))
		}
	}

	@Test fun mixedSelectionsKeepRealAndLegacyPageZeroAndTrackingFields() = runBlocking {
		val ctx = InstrumentationRegistry.getInstrumentation().targetContext
		val name = "safety-fixture-${java.util.UUID.randomUUID()}"
		fun open() = Room.databaseBuilder(ctx, MangaDatabase::class.java, name).build()
		try {
			open().withFixture { db ->
				val marks = db.getBookmarksDao()
				for (id in 1L..3L) {
					db.getMangaDao().upsert(MangaEntity(id, "Title $id", null, "/$id",
						"https://example.org/$id", -1f, false, null, "", null, null, null, "TEST"))
					marks.insert(BookmarkEntity(id, 0, 0, 0, 0, "", 8, 0f))
					marks.insert(BookmarkEntity(id, id, 30, 4, 123, "saved", 9, .6f))
					if (id != 2L) marks.insert(BookmarkEntity(id, id + 20, TITLE_MARKER_CHAPTER, 0, 0, "", 10, 0f))
					for (service in 0..1) db.getScrobblingDao().upsert(
						ScrobblingEntity(service, 0, id, id, "reading", 112, "note", .7f))
				}
				val ids = listOf(1L, 2L)
				assertEquals(listOf(1L), marks.markedTitles(ids, TITLE_MARKER_CHAPTER))
				for (id in ids + ids.reversed()) {
					marks.clearTitleMarker(id, TITLE_MARKER_CHAPTER)
					db.getScrobblingDao().setLocalStatus(id, null)
				}
			}
			open().withFixture { db ->
				val marks = db.getBookmarksDao()
				assertEquals(listOf(3L), marks.markedTitles(listOf(1, 2, 3), TITLE_MARKER_CHAPTER))
				for (id in 1L..2L) {
					assertEquals(listOf(BookmarkEntity(id, 0, 0, 0, 0, "", 8, 0f),
						BookmarkEntity(id, id, 30, 4, 123, "saved", 9, .6f)), marks.findAll(id).sortedBy { it.pageId })
					val entry = requireNotNull(db.getScrobblingDao().find(0, id))
					assertNull(entry.status)
					assertEquals(112, entry.chapter)
					assertEquals("note", entry.comment)
					assertEquals(.7f, entry.rating, 0f)
					assertEquals("reading", db.getScrobblingDao().find(1, id)?.status)
				}
			}
		} finally {
			ctx.deleteDatabase(name)
		}
	}
}
