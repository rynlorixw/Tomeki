package org.koitharu.kotatsu.backups.domain

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.runBlocking
import org.koitharu.kotatsu.backups.data.BackupRepository
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.filter.data.SavedFiltersRepository
import org.koitharu.kotatsu.reader.data.TapGridSettings
import org.koitharu.kotatsu.sourcescore.data.CommunitySettings
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.EnumSet
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class AppBackupAgent : BackupAgent() {

	override fun onBackup(
		oldState: ParcelFileDescriptor?,
		data: BackupDataOutput?,
		newState: ParcelFileDescriptor?
	) = Unit

	override fun onRestore(
		data: BackupDataInput?,
		appVersionCode: Int,
		newState: ParcelFileDescriptor?
	) = Unit

	private fun createRepository(): BackupRepository {
		val db = MangaDatabase(context = applicationContext)
		val settings = AppSettings(applicationContext)
		return BackupRepository(
			database = db,
			settings = settings,
			tapGridSettings = TapGridSettings(applicationContext),
			mangaSourcesRepository = MangaSourcesRepository(
				context = applicationContext,
				db = db,
				settings = settings,
			),
			savedFiltersRepository = SavedFiltersRepository(
				context = applicationContext,
			),
			communitySettings = CommunitySettings(applicationContext),
		)
	}

	/**
	 * The community identity travels with the automatic backup.
	 *
	 * It already did, incidentally: `backup_content.xml` and `backup_rules.xml` both include every
	 * SharedPreferences file, and `super.onFullBackup` honours that - so the key rode along in
	 * `community.xml` whether or not anyone intended it. Passing [CommunitySettings] here makes the
	 * agent's own archive carry it as well, so the two restore paths agree instead of one silently
	 * doing more than the other.
	 *
	 * The trade is deliberate and worth naming: the key leaves the device through Google's backup
	 * transport. That is the price of comments and ratings surviving a phone that was lost rather than
	 * replaced on purpose.
	 */
	override fun onFullBackup(data: FullBackupDataOutput) {
		super.onFullBackup(data)
		val file = createBackupFile(this, createRepository())
		try {
			fullBackupFile(file, data)
		} finally {
			file.delete()
		}
	}

	override fun onRestoreFile(
		data: ParcelFileDescriptor,
		size: Long,
		destination: File?,
		type: Int,
		mode: Long,
		mtime: Long
	) {
		if (destination?.name?.endsWith(".bk.zip") == true) {
			restoreBackupFile(data.fileDescriptor, size, createRepository())
			destination.delete()
		} else {
			super.onRestoreFile(data, size, destination, type, mode, mtime)
		}
	}

	@VisibleForTesting
	fun createBackupFile(context: Context, repository: BackupRepository): File {
		val file = BackupUtils.createTempFile(context)
		ZipOutputStream(file.outputStream()).use { output ->
			runBlocking {
				repository.createBackup(output, null)
			}
		}
		return file
	}

	@VisibleForTesting
	fun restoreBackupFile(fd: FileDescriptor, size: Long, repository: BackupRepository) {
		ZipInputStream(LimitedInputStream(FileInputStream(fd), size)).use { input ->
			val sections = EnumSet.allOf(BackupSection::class.java)
			// managed externally
			sections.remove(BackupSection.SETTINGS)
			sections.remove(BackupSection.SETTINGS_READER_GRID)
			// This agent has no hidden-image or dismissal store.
			sections.remove(BackupSection.HIDDEN_IMAGES)
			sections.remove(BackupSection.DISMISSED)
			runBlocking {
				repository.restoreBackup(input, sections, null)
			}
		}
	}

	private class LimitedInputStream(
		input: InputStream,
		limit: Long,
	) : FilterInputStream(input) {

		private var remaining: Long = limit.coerceAtLeast(0L)

		override fun available(): Int = minOf(`in`.available().toLong(), remaining).toInt()

		override fun read(): Int {
			if (remaining == 0L) return -1
			val result = `in`.read()
			if (result != -1) remaining--
			return result
		}

		override fun read(b: ByteArray, off: Int, len: Int): Int {
			if (remaining == 0L) return -1
			val toRead = minOf(len.toLong(), remaining).toInt()
			val result = `in`.read(b, off, toRead)
			if (result != -1) remaining -= result
			return result
		}

		override fun skip(n: Long): Long {
			val skipped = `in`.skip(minOf(n, remaining))
			remaining -= skipped
			return skipped
		}
	}
}
