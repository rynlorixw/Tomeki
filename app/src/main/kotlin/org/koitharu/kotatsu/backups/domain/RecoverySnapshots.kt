package org.koitharu.kotatsu.backups.domain

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.backups.data.BackupRepository
import java.io.File
import java.io.IOException
import java.util.Date
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RecoverySnapshots @Inject constructor(
	@ApplicationContext context: Context,
	private val backup: BackupRepository,
) {
	private val directory = File(context.noBackupFilesDir, "recovery-snapshots")
	private val restoreLock = Mutex()

	suspend fun <T> beforeRestore(restore: suspend () -> T): T = restoreLock.withLock {
		withContext(Dispatchers.IO) {
			if (!directory.isDirectory && !directory.mkdirs()) {
				throw IOException("Unable to create the recovery snapshot directory")
			}
			val temporary = File.createTempFile("snapshot-", ".tmp", directory)
			val snapshot = File(directory, temporary.nameWithoutExtension + ".zip")
			try {
				ZipOutputStream(temporary.outputStream().buffered()).use { output ->
					backup.createBackup(output, progress = null)
				}
				if (!temporary.renameTo(snapshot)) {
					throw IOException("Unable to save the recovery snapshot")
				}
			} finally {
				temporary.delete()
			}
		}
		try {
			restore()
		} finally {
			withContext(Dispatchers.IO) {
				snapshotFiles().drop(5).forEach { it.delete() }
			}
		}
	}

	suspend fun list(): List<BackupFile> = withContext(Dispatchers.IO) {
		snapshotFiles().map { BackupFile(Uri.fromFile(it), Date(it.lastModified())) }
	}

	private fun snapshotFiles(): List<File> =
		directory.listFiles { file -> file.isFile && file.extension == "zip" }
			.orEmpty()
			.sortedByDescending(File::lastModified)
}
