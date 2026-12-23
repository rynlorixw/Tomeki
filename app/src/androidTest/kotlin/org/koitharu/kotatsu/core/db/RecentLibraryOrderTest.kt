package org.koitharu.kotatsu.core.db

import org.koitharu.kotatsu.history.data.finishGallery
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.ContentType
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.core.db.entity.ChapterEntity
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.favourites.domain.LibraryVisibility
import org.koitharu.kotatsu.list.domain.ListFilterOption
import androidx.room.withTransaction
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.list.domain.ListSortOrder

@RunWith(AndroidJUnit4::class)
class RecentLibraryOrderTest {
    private lateinit var db: MangaDatabase
    private val order = ListSortOrder.RECENT_ACTIVITY

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, MangaDatabase::class.java,
        ).build()
        for (id in 1..2) {
            db.getFavouriteCategoriesDao().upsert(
                FavouriteCategoryEntity(id, 1L, 0, "Shelf $id", order.name, false, false, true, 0L),
            )
        }
        for (id in 1L..3L) {
            db.getMangaDao().upsert(
                MangaEntity(id, "Book $id", null, "/$id", "https://example.org/$id",
                    -1f, false, null, "cover-$id", null, null, null, "TEST"),
            )
            add(id, 1L, id * 10L)
        }
    }

    @Test fun downloadedFilterAndBadgeFollowIndexAndRespectHiddenTitles() = runBlocking {
        val dao = db.getFavouritesDao()
        val index = db.getLocalMangaIndexDao()
        val saved = setOf<ListFilterOption>(ListFilterOption.Downloaded)
        val hidden = ListFilterOption.Visibility(LibraryVisibility(hiddenTitles = setOf(2L)))
        val books = dao.observeAll(order, saved, 100)
        val badge = dao.observeShelf(listOf(2L))
        assertEquals(false, badge.first().single().downloaded)
        index.upsert(org.koitharu.kotatsu.local.data.index.LocalMangaIndexEntity(2L, "/test/2.cbz"))
        assertEquals(true, badge.first().single().downloaded)
        assertEquals(listOf(2L), books.first().map { it.manga.id })
        assertEquals(0, dao.observeAll(order, saved + hidden, 100).first().size)
        index.delete(2L)
        assertEquals(false, badge.first().single().downloaded)
        assertEquals(0, books.first().size)
        assertEquals(3, grid().first().size)
    }

    @Test fun searchSkipsCoverBlobsAndLoadsOnlyRequestedIds() = runBlocking {
        val dao = db.getMangaDao()
        val rows = dao.observeSearchBooks().first()
        assertEquals(3, rows.size)
        assertEquals(setOf(""), rows.map { it.manga.coverUrl }.toSet())
        assertEquals(listOf("cover-2"), dao.searchBooksById(listOf(2L)).map { it.manga.coverUrl })
    }

    @Test fun singleGalleryCompletionKeepsPageAndDoesNotAffectSeries() = runBlocking {
        val source = ParserMangaSource("ny_nhentai_net_all", "NHentai.net", "en", ContentType.DOUJINSHI)
        val manga = Manga(id = 1L, title = "Sample", url = "/g/12/", publicUrl = "https://nhentai.net/g/12/", source = source)
        read(1L, 345L)
        val prior = requireNotNull(db.getHistoryDao().find(1L))
        assertEquals(true, db.finishGallery(manga))
        assertEquals(prior.copy(percent = 1f), db.getHistoryDao().find(1L))
        assertEquals(false, db.finishGallery(manga.copy(id = 2L, url = "/series/12", publicUrl = "https://example.com/series/12")))
        assertEquals(null, db.getHistoryDao().find(2L))
        assertEquals(true, db.finishGallery(manga.copy(id = 3L)))
        assertEquals(1f, db.getHistoryDao().find(3L)?.percent)
    }

    @Test fun undoTargetsOnlyActiveUnchangedMemberships() = runBlocking {
        val dao = db.getFavouritesDao()
        add(1L, 2L, 100L, pinned = true)
        dao.delete(1L, 1L)
        val targets = dao.removalTargets(listOf(1L, 2L), null)
        assertEquals(setOf(1L to 2L, 2L to 1L), targets.map { it.mangaId to it.categoryId }.toSet())
        db.getChaptersDao().replaceAll(1L, listOf(ChapterEntity(100L, 1L, "Sample", 1f, 0, "/1", null, 0, null, "TEST", 0)))
        dao.removeActive(listOf(1L, 2L), null, 12345L)
        db.getChaptersDao().gc(12344L)
        assertEquals(1, db.getChaptersDao().findAll(1L).size)
        dao.upsert(FavouriteEntity(2L, 1L, 0, true, 20L, 12346L))
        for (row in targets) {
            dao.undoRemoval(row.mangaId, row.categoryId, 12345L, row.createdAt, row.isPinned, row.sortKey)
        }
        assertEquals(listOf(2L), dao.findCategoriesIds(1L))
        assertEquals(true, dao.findAllRaw(1L).single().isPinned)
        assertEquals(emptyList<Long>(), dao.findCategoriesIds(2L))
    }

    @Test fun personalRatingAndFilterChoicesUseVisibleBooks() = runBlocking {
        db.getScrobblingDao().upsert(ScrobblingEntity(0, 0, 1L, 1L, null, 0, null, 0.9f))
        db.getScrobblingDao().upsert(ScrobblingEntity(0, 0, 2L, 2L, "reading", 0, null, 0.4f))
        assertEquals(listOf(1L, 2L, 3L), grid(sort = ListSortOrder.PERSONAL_RATING).first())
        val dao = db.getFavouritesDao()
        val empty = ListFilterOption.Visibility(LibraryVisibility(hiddenTitles = setOf(1L, 2L, 3L)))
        assertEquals(emptyList<String>(), dao.filterValues(empty, false, false, false))
        val all = ListFilterOption.Visibility(LibraryVisibility())
        assertEquals(listOf("TEST"), dao.filterValues(all, false, false, false))
    }

    @Test fun trackingSearchIncludesOlderTitlesOutsideFavourites() = runBlocking {
        db.withTransaction {
            for (id in 4L..504L) {
                db.getMangaDao().upsert(MangaEntity(id, "Tracked $id", null, "/$id", "https://example.org/$id",
                    -1f, false, null, "cover-$id", null, null, null, "TEST"))
                db.getScrobblingDao().upsert(ScrobblingEntity(0, 0, id, id, "reading", 0, null, 0f))
            }
        }
        val dao = db.getMangaDao()
        val rows = dao.observeTrackedSearchBooks().first()
        assertEquals((4L..504L).toSet(), rows.map { it.manga.id }.toSet())
        assertEquals(setOf(""), rows.map { it.manga.coverUrl }.toSet())
        assertEquals(3, dao.observeSearchBooks().first().size)
    }

    @After
    fun close() = db.close()

    private suspend fun add(id: Long, category: Long, time: Long, pinned: Boolean = false) {
        db.getFavouritesDao().insert(FavouriteEntity(id, category, 0, pinned, time, 0L))
    }

    private suspend fun read(id: Long, time: Long) {
        db.getHistoryDao().upsert(HistoryEntity(id, time, time, 100L, 2, 0f, 0.5f, 0L, 1))
    }

    private fun grid(limit: Int = 12, sort: ListSortOrder = order) =
        db.getFavouritesDao().observeAll(sort, emptySet(), limit).map { list -> list.map { it.manga.id } }

    @Test
    fun readingAndAddingReorderTheLiveFirstPage() = runBlocking {
        withTimeout(10000L) {
            val visible = grid(limit = 2).produceIn(this)
            try {
                assertEquals(listOf(3L, 2L), visible.receive())
                read(1L, 40L)
                assertEquals(listOf(1L, 3L), visible.receive())
                add(2L, 2L, 50L)
                assertEquals(listOf(2L, 1L), visible.receive())
                read(1L, 60L)
                assertEquals(listOf(1L, 2L), visible.receive())
            } finally {
                visible.cancel()
            }
        }
    }

    @Test
    fun oldAndDeletedHistoryDoNotDisplaceRecentAdditions() = runBlocking {
        read(3L, 1L)
        read(1L, 90L)
        db.getHistoryDao().delete(1L)
        assertEquals(listOf(3L, 2L, 1L), grid().first())
        read(2L, 75L)
        assertEquals(listOf(2L, 3L, 1L), grid().first())
        assertEquals(listOf(3L, 2L, 1L), grid(sort = ListSortOrder.NEWEST).first())
    }

    @Test
    fun multipleCategoriesKeepOneTileAndRespectPinsAndScope() = runBlocking {
        add(1L, 2L, 50L, pinned = true)
        read(2L, 80L)
        assertEquals(listOf(1L, 2L, 3L), grid().first())
        assertEquals(listOf("cover-1", "cover-2", "cover-3"),
            db.getFavouritesDao().findCovers(order, 3).map { it.url })
        assertEquals(listOf("cover-2", "cover-3", "cover-1"),
            db.getFavouritesDao().findCovers(1L, order).map { it.url })
        assertEquals(listOf(2L), db.getFavouritesDao().observeAll(order, emptySet(), 1, "Book 2")
            .first().map { it.manga.id })
    }
}
