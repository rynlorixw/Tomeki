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
			zip.write("""[{"category_id":8001,"created_at":1,"sort_key":1,"title":"Changed"},
				{"category_id":8002,"created_at":1,"sort_key":2,"title":"New"}]""".toByteArray())
			zip.closeEntry()
		}
		report.expected = inspectBackup(file).counts
		repo.restoreVerified(file, report.expected.keys, progress) { section, result ->
			report.applied[section] = result.size - result.failures.size
		}
	}

	@Test
	fun successfulCommitReportsBothRows() = runBlocking {
		restore()
		assertEquals(listOf("Changed", "New"), titles())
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
		assertTrue(report.applied.isEmpty())
	}

	@Test
	fun separateSectionFailureReportsOnlyCommittedRows() = runBlocking {
		assertTrue(runCatching { restore(invalidIdentity = true) }.isFailure)
		assertEquals(listOf("Changed", "New"), titles())
		assertEquals(mapOf(BackupSection.CATEGORIES to 2), report.applied)
		assertEquals(RestoreStatus.PARTIAL, report.status)
	}
}
