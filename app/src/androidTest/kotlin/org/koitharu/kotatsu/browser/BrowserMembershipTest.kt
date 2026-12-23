package org.koitharu.kotatsu.browser

import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.SampleData
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toEntity
import org.koitharu.kotatsu.core.model.getPreferredBranch
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.reader.ui.ReaderState
import javax.inject.Inject

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class BrowserMembershipTest {
	@get:Rule val hilt = HiltAndroidRule(this)
	@Inject lateinit var db: MangaDatabase
	@Inject lateinit var favorites: FavouritesRepository
	@Inject lateinit var reader: SmartReader
	@Inject lateinit var data: MangaDataRepository
	@Inject lateinit var history: HistoryRepository

	@Before fun prepare() {
		hilt.inject()
		db.clearAllTables()
	}

	@Test fun twoTabsOneMembershipAndExactResume() = runBlocking<Unit> {
		val previousCategory = favorites.defaultCategoryId
		val wasEnabled = favorites.isQuickAddEnabled
		val tabs = List(2) { BrowserBookModel(db, favorites, reader) }
		val url = "https://books.example/series/test"
		val fixture = SampleData.mangaDetails.copy(publicUrl = url)
		val category = favorites.createCategory(
			title = "Fixture", sortOrder = SampleData.favouriteCategory.order,
			isTrackerEnabled = false, isVisibleOnShelf = true,
		)
		try {
			db.getMangaDao().upsert(fixture.toEntity())
			data.updateChapters(fixture)
			favorites.defaultCategoryId = category.id
			favorites.isQuickAddEnabled = true
			val alias = "https://books.example/series/test/"
			val target = requireNotNull(BrowserRules.page(url))
			assertTrue(BrowserRules.detailsCandidate(target))
			assertTrue(alias in BrowserRules.identityUrls(target))
			tabs[0].present(url, fixture)
			tabs[1].present(alias, fixture.copy(publicUrl = alias))
			val entries = tabs.map { requireNotNull(it.book.value) }
			for (entry in entries) {
				assertFalse(entry.saved)
				assertEquals(ReaderState(fixture, fixture.getPreferredBranch(null)), entry.readerTarget()?.state)
			}
			val failures = java.util.concurrent.atomic.AtomicInteger()
			val writes = java.util.concurrent.atomic.AtomicInteger()
			withContext(Dispatchers.Main) {
				tabs.forEachIndexed { index, tab ->
					tab.save(entries[index], {}, { writes.incrementAndGet() }, { failures.incrementAndGet() })
				}
			}
			withTimeout(5000) {
				tabs.forEach { tab -> tab.book.first { it?.saved == true && !it.saving } }
			}
			assertEquals(0, failures.get())
			assertEquals(1, writes.get())
			assertEquals(1, db.getFavouritesDao().findAllRaw(fixture.id).size)
			history.addOrUpdate(manga = fixture, chapterId = SampleData.chapter.id,
				page = 3, scroll = 40, percent = .2f, force = false)
			tabs[0].clear()
			tabs[0].present(alias, fixture)
			val again = requireNotNull(tabs[0].book.value)
			assertTrue(again.saved)
			assertEquals(ReaderState(SampleData.chapter.id, 3, 40), again.readerTarget()?.state)
		} finally {
			tabs.forEach { it.viewModelScope.cancel() }
			favorites.defaultCategoryId = previousCategory
			favorites.isQuickAddEnabled = wasEnabled
		}
	}
}
