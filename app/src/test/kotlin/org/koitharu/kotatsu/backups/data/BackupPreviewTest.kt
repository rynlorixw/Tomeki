package org.koitharu.kotatsu.backups.data

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Test
import org.junit.Assert.*
import org.koitharu.kotatsu.backups.domain.BackupSection
import org.koitharu.kotatsu.core.exceptions.BadBackupFormatException

class BackupPreviewTest {
	private fun fixture(vararg data: Pair<String, String>, block: (File) -> Unit) {
		val file = File.createTempFile("tmk-fixture", ".zip")
		try {
			ZipOutputStream(file.outputStream()).use { zip ->
				for ((name, json) in data) {
					zip.putNextEntry(ZipEntry(name))
					zip.write(json.toByteArray())
					zip.closeEntry()
				}
			}
			block(file)
		} finally {
			file.delete()
		}
	}

	@Test fun previewRejectsUnreadableSelectionAndTruncation() {
		fixture("settings" to """[{"example":true}]""", "history" to "[{") { file ->
			val preview = inspectBackup(file)
			assertEquals(1, preview.counts[BackupSection.SETTINGS])
			assertTrue(BackupSection.HISTORY in preview.unreadable)
			assertThrows(BadBackupFormatException::class.java) { preview.requireSelection(setOf(BackupSection.HISTORY)) }
			file.writeBytes(file.readBytes().dropLast(12).toByteArray())
			assertThrows(BadBackupFormatException::class.java) { inspectBackup(file) }
		}
	}

	@Test fun rejectsDuplicateSectionsAndEmptyBackup() {
		fixture("settings" to "[{}]", "settings.json" to "[{}]") { file ->
			assertThrows(BadBackupFormatException::class.java) { inspectBackup(file) }
		}
		fixture("history" to "[]") { file ->
			assertThrows(BadBackupFormatException::class.java) { inspectBackup(file) }
		}
	}
}
