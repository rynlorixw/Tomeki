package org.koitharu.kotatsu.core.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.core.db.entity.TagEntity
import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.favourites.domain.ChapterRange
import org.koitharu.kotatsu.favourites.domain.ShelfRules
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.favourites.domain.LibraryVisibility
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

@RunWith(AndroidJUnit4::class)
class ShelfStatusCountTest {
	@Test fun chapterRangeAndGenreExclusionsPreserveVisibilityAndUnknowns() = runBlocking {
		val ctx = InstrumentationRegistry.getInstrumentation().targetContext
		val db = Room.inMemoryDatabaseBuilder(ctx, MangaDatabase::class.java).build()
		try {
			val dao = db.getFavouritesDao()
			db.getFavouriteCategoriesDao().insert(FavouriteCategoryEntity(1, 1L, 0, "Test", "NEWEST", false, false, true, 0))
			for (id in 1L..5L) {
				db.getMangaDao().upsert(MangaEntity(id, "Book $id", null, "/$id", "https://example.org/$id",
					-1f, false, null, "", null, null, null, "TEST"))
				dao.insert(FavouriteEntity(id, 1, 0, false, 100, 0))
				db.getScrobblingDao().upsert(ScrobblingEntity(0, 0, id, id, "reading", 0, null, 0f))
				if (id != 5L) db.getHistoryDao().upsertForSync(HistoryEntity(id, 1, 2, 1, 0, 0f, 0f, 0, id.toInt() * 10))
			}
			db.getTagsDao().upsert(listOf(TagEntity(7L, "Genre: Drama", "drama", "TEST", false)))
			db.openHelper.writableDatabase.execSQL("INSERT INTO manga_tags(manga_id,tag_id) VALUES(2,7)")
			for (tracking in listOf(true, false)) {
				for (unknown in listOf(true, false)) {
					val rules = ShelfRules(setOf("Drama"), ChapterRange(10, 30, unknown))
					val filter = ListFilterOption.Visibility(LibraryVisibility(hiddenTitles = setOf(3L)), shelfRules = rules)
					val counts = dao.statusCounts(tracking, setOf(filter), "")
					assertEquals(if (unknown) 2 else 1, counts.getValue(ListFilterOption.All))
				}
				assertEquals(5, dao.statusCounts(tracking, emptySet(), "").getValue(ListFilterOption.All))
			}
		} finally {
			db.close()
		}
	}

	@Test fun countsUseVisibleDistinctTitlesAcrossCategoriesAndTrackers() = runBlocking {
		val ctx = InstrumentationRegistry.getInstrumentation().targetContext
		val db = Room.inMemoryDatabaseBuilder(ctx, MangaDatabase::class.java).build()
		try {
			val dao = db.getFavouritesDao()
			for (id in 1..2) db.getFavouriteCategoriesDao().insert(
				FavouriteCategoryEntity(id, 1L, 0, "Shelf $id", "NEWEST", false, false, true, 0))
			for (id in 1L..4L) {
				db.getMangaDao().upsert(MangaEntity(id, "Title $id", null, "/$id",
					"https://example.org/$id", -1f, false, null, "", null, null, null, "TEST"))
				for (category in 1L..2L) dao.insert(FavouriteEntity(id, category, 0, false, 100, 0))
				if (id == 4L) continue
				for (service in 0..1) db.getScrobblingDao().upsert(
					ScrobblingEntity(service, 0, id, id, if (id == 2L) "planning" else "reading", 1, null, 0f))
			}
			val reading = ListFilterOption.TrackingStatus(ScrobblingStatus.READING)
			val filters = setOf(reading, ListFilterOption.Visibility(LibraryVisibility(hiddenTitles = setOf(3L))))
			for (tracking in listOf(true, false)) {
				val counts = dao.statusCounts(tracking, filters, "")
				assertEquals(7, counts.size)
				assertEquals(if (tracking) 2 else 3, counts.getValue(ListFilterOption.All))
				assertEquals(1, counts.getValue(reading))
				assertEquals(1, counts.getValue(ListFilterOption.TrackingStatus(ScrobblingStatus.PLANNED)))
				assertEquals(0, counts.getValue(ListFilterOption.TrackingStatus(ScrobblingStatus.DROPPED)))
				assertEquals(1, dao.statusCounts(tracking, filters, "Title 2").getValue(ListFilterOption.All))
			}
		} finally {
			db.close()
		}
	}
}
