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
import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.favourites.domain.ChapterRange
import org.koitharu.kotatsu.favourites.domain.ShelfRules
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.favourites.domain.LibraryType
import org.koitharu.kotatsu.favourites.domain.LibraryVisibility
import org.koitharu.kotatsu.favourites.domain.ShelfSelection
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.SourceVariant
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

@RunWith(AndroidJUnit4::class)
class ShelfStatusCountTest {
	@Test fun groupedSourcesIncludeOlderVariantsAndDeletedHistoryIsUnread() = runBlocking {
		val ctx = InstrumentationRegistry.getInstrumentation().targetContext
		val db = Room.inMemoryDatabaseBuilder(ctx, MangaDatabase::class.java).build()
		try {
			val dao = db.getFavouritesDao()
			db.getFavouriteCategoriesDao().insert(FavouriteCategoryEntity(1, 1L, 0, "Test", "NEWEST", false, false, true, 0))
			val source = ParserMangaSource("brand", "Brand", "en", ContentType.MANGA, variants = listOf(
				SourceVariant("old'id", "en", "https://example.org", "example.org"),
			))
			val ids = listOf(source.name, source.variants.single().id, "unrelated")
			ids.forEachIndexed { index, name ->
				val id = index + 1L
				db.getMangaDao().upsert(MangaEntity(id, "Book $id", null, "/$id", "https://example.org/$id",
					-1f, false, null, "", null, null, null, name))
				dao.insert(FavouriteEntity(id, 1, 0, false, 100, 0))
				db.getScrobblingDao().upsert(ScrobblingEntity(0, 0, id, id, "reading", 0, null, 0f))
			}
			val finished = HistoryEntity(1, 1, 2, 1, 0, 0f, 1f, 0, 12)
			for (deleted in listOf(0L, 3L)) {
				db.getHistoryDao().upsertForSync(finished.copy(deletedAt = deleted, updatedAt = 2 + deleted))
				for (tracking in listOf(false, true)) {
					suspend fun count(vararg filters: ListFilterOption) =
						dao.statusCounts(tracking, setOf(ListFilterOption.Source(source), *filters), "").getValue(ListFilterOption.All)
					assertEquals(2, count())
					assertEquals(if (deleted == 0L) 1 else 0, count(ListFilterOption.Macro.COMPLETED))
					assertEquals(if (deleted == 0L) 1 else 2, count(ListFilterOption.Macro.UNREAD))
				}
			}
		} finally {
			db.close()
		}
	}

	@Test fun adultManhwaFromSparseCatalogsAppearsOnOneShelfOnly() = runBlocking {
		val ctx = InstrumentationRegistry.getInstrumentation().targetContext
		val db = Room.inMemoryDatabaseBuilder(ctx, MangaDatabase::class.java).build()
		try {
			val dao = db.getFavouritesDao()
			db.getFavouriteCategoriesDao().insert(FavouriteCategoryEntity(1, 1L, 0, "Test", "NEWEST", false, false, true, 0))
			suspend fun save(id: Long, source: String, rating: String? = "ADULT") {
				db.getMangaDao().upsert(MangaEntity(id, "Book $id", null, "/$id", "https://example.org/$id",
					-1f, true, rating, "", null, null, null, source))
				dao.insert(FavouriteEntity(id, 1, 0, false, 100, 0))
			}
			suspend fun count(type: LibraryType, hidden: LibraryVisibility = LibraryVisibility()): Int {
				val filter = ListFilterOption.Visibility(ShelfSelection(type = type).applyTo(hidden))
				return dao.statusCounts(false, setOf(filter), "").getValue(ListFilterOption.All)
			}
			save(1, "ny_toontop_io_en")
			db.getTagsDao().upsert(listOf(TagEntity(7L, "Mature", "mature", "ny_toontop_io_en", false)))
			db.openHelper.writableDatabase.execSQL("INSERT INTO manga_tags(manga_id,tag_id) VALUES(1,7)")
			save(2, "ky_revivalscans_com_en", null)
			assertEquals(0, count(LibraryType.OTHER))
			assertEquals(2, count(LibraryType.ADULT_MANHWA))
			save(3, "unrelated_adult_catalog")
			save(4, "ny_toontop_io_en")
			db.getTagsDao().upsert(listOf(TagEntity(8L, "Manhua", "manhua", "ny_toontop_io_en", false)))
			db.openHelper.writableDatabase.execSQL("INSERT INTO manga_tags(manga_id,tag_id) VALUES(4,8)")
			val books = (1L..4L).map { requireNotNull(db.getMangaDao().find(it)).toManga() }
			for (type in LibraryType.entries) {
				val lens = ShelfSelection(type = type).applyTo(LibraryVisibility())
				assertEquals(type.name, books.count { !lens.isHidden(it) }, count(type))
			}
			assertEquals(1, count(LibraryType.MANHUA))
			assertEquals(1, count(LibraryType.OTHER))
			assertEquals(2, count(LibraryType.ADULT_MANHWA))
			assertEquals(0, count(LibraryType.MANHWA))
			assertEquals(1, count(LibraryType.ADULT_MANHWA, LibraryVisibility(hiddenTitles = setOf(1L))))
			assertEquals(0, count(LibraryType.ADULT_MANHWA, LibraryVisibility(setOf(LibraryType.ADULT_MANHWA))))
		} finally {
			db.close()
		}
	}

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
