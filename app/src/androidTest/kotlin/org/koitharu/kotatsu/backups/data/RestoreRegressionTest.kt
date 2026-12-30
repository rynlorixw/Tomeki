package org.koitharu.kotatsu.backups.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.koitharu.kotatsu.backups.domain.BackupSection
import org.koitharu.kotatsu.backups.ui.restore.RestoreReport
import org.koitharu.kotatsu.backups.ui.restore.RestoreStatus
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.progress.Progress
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.filter.data.SavedFiltersRepository
import org.koitharu.kotatsu.reader.data.TapGridSettings
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RestoreRegressionTest {
	private val context = ApplicationProvider.getApplicationContext<Context>()
	private val db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
	private val settings = AppSettings(context)
	private val repo = BackupRepository(
		database = db, settings = settings, tapGridSettings = TapGridSettings(context),
		mangaSourcesRepository = MangaSourcesRepository(context = context, db = db, settings = settings),
		savedFiltersRepository = SavedFiltersRepository(context = context),
	)
	private val file = File.createTempFile("synthetic", ".zip", context.cacheDir)
	private val report = RestoreReport()
	private val manga = """{"id":42,"title":"Example","url":"/42","public_url":"https://example.org/42","cover_url":"","source":"TEST"}"""
	private val history = "history" to """[{"manga_id":42,"created_at":1,"updated_at":2,"chapter_id":3,"page":1,"scroll":0,"manga":$manga}]"""

	private suspend fun importSections(vararg entries: Pair<String, String>) {
		ZipOutputStream(file.outputStream()).use { zip ->
			for ((name, data) in entries) {
				zip.putNextEntry(ZipEntry(name))
				zip.write(data.toByteArray())
				zip.closeEntry()
			}
		}
		report.expected = inspectBackup(file).counts
		report.applied.clear()
		repo.restoreVerified(file, report.expected.keys, FlowCollector {}) { section, result ->
			report.applied[section] = result.size - result.failures.size
		}
	}

	@Test
	fun desktopExportRestoresFavoriteStatusAndExactResumePoint() = runBlocking {
		androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
			.open("desktop-progress.bak").use { source -> file.outputStream().use { source.copyTo(it) } }
		val preview = inspectBackup(file)
		assertTrue(preview.unreadable.isEmpty())
		assertTrue(BackupSection.SETTINGS !in preview.counts)
		repo.restoreVerified(file, preview.counts.keys, FlowCollector {}) { _, _ -> }
		assertTrue(db.getFavouritesDao().findAllRaw(42L).single().isPinned)
		assertEquals("rereading", db.getScrobblingDao().find(0, 42)?.status)
		val row = requireNotNull(db.getHistoryDao().find(42L))
		assertEquals(71L, row.chapterId)
		assertEquals(7, row.page)
	}

	@Test
	fun protectHistoryRechecksTiesNewerRowsAndDeletions() = runBlocking {
		importSections(history)
		val dao = db.getHistoryDao()
		val original = requireNotNull(dao.find(42))
		assertEquals(1, inspectBackup(file, mapOf(42L to original)).protectedPositions)
		dao.update(original.copy(updatedAt = 10, page = 8))
		var kept = 0
		repo.restoreVerified(file, setOf(BackupSection.HISTORY), FlowCollector {}, true, { kept++ }) { _, _ -> }
		assertEquals(1, kept)
		assertEquals(8, dao.find(42)?.page)
		dao.delete(42)
		importSections(history)
		assertEquals(null, dao.find(42))
		repo.restoreVerified(file, setOf(BackupSection.HISTORY), FlowCollector {}, false) { _, _ -> }
		assertEquals(1, dao.find(42)?.page)
		dao.update(original.copy(updatedAt = 1, page = 9))
		importSections(history)
		assertEquals(1, dao.find(42)?.page)
	}

	@Test
	fun legacyOrphanSessionsDoNotBlockHistoryOrOtherSessions() = runBlocking {
		importSections(
			"statistics" to """[{"manga_id":43,"started_at":10,"duration":30,"pages":4},
				{"manga_id":42,"started_at":11,"duration":20,"pages":3}]""",
			history,
		)
		assertEquals(RestoreStatus.PARTIAL, report.status)
		assertEquals(2, report.expected[BackupSection.STATS])
		assertEquals(1, report.applied[BackupSection.STATS])
		assertEquals(42L, db.getHistoryDao().findAllIds().single())
		assertEquals(42L, db.getStatsDao().getSessions(0L, emptySet()).single().mangaId)
		db.openHelper.writableDatabase.execSQL("UPDATE history SET deleted_at = 20 WHERE manga_id = 42")
		ZipOutputStream(file.outputStream()).use { repo.createBackup(it, null) }
		val exported = inspectBackup(file)
		assertTrue(BackupSection.STATS !in exported.counts && BackupSection.STATS !in exported.unreadable)
	}

	@Test
	fun legacySessionsKeepExistingChapterCount() = runBlocking {
		importSections(history, "statistics" to """[{"manga_id":42,"started_at":10,"duration":5,"pages":2,"chapters":3}]""")
		importSections(history, "statistics" to """[{"manga_id":42,"started_at":10,"duration":30,"pages":4}]""")
		val session = db.getStatsDao().getSessions(0L, emptySet()).single()
		assertEquals(3, session.chapters)
		assertEquals(4, session.pages)
	}

	@Test
	fun collidingCategoryGetsItsOwnMembershipAndStableIdOnRepeatRestore() = runBlocking {
		val favorites = "favourites" to """[{"manga_id":42,"category_id":8001,"created_at":2,"manga":$manga}]"""
		val categories = """[{"category_id":8001,"created_at":2,"sort_key":1,"title":"Imported","download_new_chapters":true},
			{"category_id":8002,"created_at":3,"sort_key":2,"title":"New"}]"""
		importSections(favorites, "categories" to categories)
		val membership = db.getFavouritesDao().findAllRaw(42L).single()
		assertTrue(membership.categoryId > 8002L)
		importSections(favorites, "categories" to categories.replace(""","download_new_chapters":true""", ""))
		assertEquals(listOf("Original", "New", "Imported"), titles())
		assertEquals(membership, db.getFavouritesDao().findAllRaw(42L).single())
		assertTrue(db.getFavouriteCategoriesDao().find(membership.categoryId.toInt()).downloadNewChapters)
		assertTrue(!db.getFavouriteCategoriesDao().find(8001).downloadNewChapters)
	}

	@Test
	fun missingCategoryNeverFallsBackToUnrelatedLocalId() = runBlocking {
		importSections(
			"categories" to """[{"category_id":8002,"created_at":1,"sort_key":1,"title":"New"}]""",
			"favourites" to """[{"manga_id":42,"category_id":8001,"created_at":2,"manga":$manga}]""",
		)
		assertEquals(RestoreStatus.PARTIAL, report.status)
		assertEquals(0, report.applied[BackupSection.FAVOURITES])
		assertTrue(db.getFavouritesDao().findAllRaw(42L).isEmpty())
	}

	@Before
	fun seed() {
		db.openHelper.writableDatabase.execSQL(
			"INSERT INTO favourite_categories (category_id,created_at,sort_key,title,`order`,track,download_new_chapters,show_in_lib,deleted_at) VALUES (8001,1,1,'Original','NEWEST',1,0,1,0)"
		)
	}

	@After
	fun close() {
		db.close()
		file.delete()
	}

	private fun titles() = db.openHelper.readableDatabase.query(
		"SELECT title FROM favourite_categories ORDER BY category_id"
	).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

	private suspend fun restore(invalidIdentity: Boolean = false, progress: FlowCollector<Progress> = FlowCollector {}) {
		ZipOutputStream(file.outputStream()).use { zip ->
			if (invalidIdentity) {
				zip.putNextEntry(ZipEntry("identity"))
				zip.write("""[{"secret":"invalid"}]""".toByteArray())
				zip.closeEntry()
			}
			zip.putNextEntry(ZipEntry("categories"))
			zip.write("""[{"category_id":8001,"created_at":1,"sort_key":1,"title":"Original","track":false},
				{"category_id":8002,"created_at":1,"sort_key":2,"title":"New"}]""".toByteArray())
			zip.closeEntry()
		}
		report.expected = inspectBackup(file).counts
		repo.restoreVerified(file, report.expected.keys, progress) { section, result ->
			report.applied[section] = result.size - result.failures.size
		}
	}

    // Unmodified synthetic dates.bak from the Windows companion's VerifyArchives test.
    @Test
    fun windowsExportSurvivesSelectiveAndroidBackup() = runBlocking {
        val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
        assets.open("desktop-dates-fixture.zip").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val preview = inspectBackup(file)
        assertTrue(preview.unreadable.isEmpty())
        repo.restoreVerified(file, preview.counts.keys, FlowCollector {}) { _, _ -> }
        val dates = db.getScrobblingDao().allDates().single { it.started == "2026-03-04" }
        assertEquals("2026-04-05", dates.finished)
        assertEquals(null, db.getScrobblingDao().find(0, dates.mangaId))
        ZipOutputStream(file.outputStream()).use { repo.exportLibrary(it, setOf(dates.mangaId), emptySet()) }
        val exported = inspectBackup(file)
        assertTrue(exported.unreadable.isEmpty())
        assertEquals(1, exported.counts[BackupSection.FAVOURITES])
        assertEquals(1, exported.counts[BackupSection.SCROBBLING])
        db.getScrobblingDao().saveDates(dates.copy(started = null, finished = null))
        repo.restoreVerified(file, exported.counts.keys, FlowCollector {}) { _, _ -> }
        assertEquals(dates, db.getScrobblingDao().dates(dates.mangaId))
    }

    private suspend fun restoreLogs(rows: String) {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("scrobbling"))
            zip.write(rows.toByteArray())
            zip.closeEntry()
        }
        repo.restoreVerified(file, setOf(BackupSection.SCROBBLING), FlowCollector {}) { _, _ -> }
    }

    @Test
    fun datesAloneDoNotCreateStatusOrResetProgress() = runBlocking {
        val dao = db.getScrobblingDao()
        restoreLogs("""[{"scrobbler":0,"id":0,"manga_id":17,"target_id":17,"status":"reading","chapter":14,"comment":null,"rating":0.7}]""")
        restoreLogs("""[{"scrobbler":0,"id":0,"manga_id":17,"target_id":17,"status":null,"chapter":0,"comment":null,"rating":0,"started_at":"2026-02-03","dates_only":true},
            {"scrobbler":0,"id":0,"manga_id":18,"target_id":18,"status":null,"chapter":0,"comment":null,"rating":0,"finished_at":"2026-03-04","dates_only":true}]""")
        assertEquals(14, dao.find(0,17)?.chapter)
        assertEquals(0.7f, dao.find(0,17)?.rating)
        assertEquals("2026-02-03", dao.dates(17)?.started)
        assertEquals(null, dao.find(0,18))
        assertEquals("2026-03-04", dao.dates(18)?.finished)
    }

    @Test
    fun invalidDatesRollBackRatingsAndDatesTogether() = runBlocking {
        val result = runCatching {
            restoreLogs("""[{"scrobbler":0,"id":0,"manga_id":17,"target_id":17,"status":null,"chapter":0,"comment":null,"rating":0.8,"started_at":"2026-03-02"},
                {"scrobbler":0,"id":0,"manga_id":18,"target_id":18,"status":null,"chapter":0,"comment":null,"rating":0.5,"started_at":"2026-03-05","finished_at":"2026-03-01"}]""")
        }
        assertTrue(result.isFailure)
        assertEquals(null, db.getScrobblingDao().dates(17))
        assertEquals(null, db.getScrobblingDao().find(0,17))
    }

	@Test
	fun successfulCommitReportsBothRows() = runBlocking {
		restore()
		assertEquals(listOf("Original", "New"), titles())
		assertTrue(!db.getFavouriteCategoriesDao().find(8001).track)
		assertEquals(mapOf(BackupSection.CATEGORIES to 2), report.applied)
		assertEquals(RestoreStatus.SUCCESS, report.status)
	}

	@Test
	fun secondRowFailureRollsBackUpdate() = runBlocking {
		db.openHelper.writableDatabase.execSQL(
			"CREATE TRIGGER fail_insert BEFORE INSERT ON favourite_categories WHEN NEW.category_id = 8002 " +
				"BEGIN SELECT RAISE(ABORT, 'simulated failure'); END"
		)
		val failure = runCatching { restore() }.exceptionOrNull()
		assertTrue(failure.toString(), failure?.message?.contains("simulated failure") == true)
		assertEquals(listOf("Original"), titles())
		assertTrue(db.getFavouriteCategoriesDao().find(8001).track)
		assertTrue(report.applied.isEmpty())
	}

	@Test
	fun cancellationBeforeCommitRollsBack() = runBlocking {
		val job = launch {
			restore { if (it.progress == 1) currentCoroutineContext().cancel() }
		}
		job.join()
		assertTrue(job.isCancelled)
		assertEquals(listOf("Original"), titles())
		assertTrue(db.getFavouriteCategoriesDao().find(8001).track)
		assertTrue(report.applied.isEmpty())
	}

	@Test
	fun separateSectionFailureReportsOnlyCommittedRows() = runBlocking {
		assertTrue(runCatching { restore(invalidIdentity = true) }.isFailure)
		assertEquals(listOf("Original", "New"), titles())
		assertTrue(!db.getFavouriteCategoriesDao().find(8001).track)
		assertEquals(mapOf(BackupSection.CATEGORIES to 2), report.applied)
		assertEquals(RestoreStatus.PARTIAL, report.status)
	}
}
