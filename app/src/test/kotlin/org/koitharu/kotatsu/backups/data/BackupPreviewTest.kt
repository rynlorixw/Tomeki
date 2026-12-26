package org.koitharu.kotatsu.backups.data

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Test
import org.junit.Assert.*
import org.koitharu.kotatsu.backups.data.model.CategoryBackup
import org.koitharu.kotatsu.backups.data.model.StatisticBackup
import org.koitharu.kotatsu.backups.domain.BackupSection
import org.koitharu.kotatsu.core.exceptions.BadBackupFormatException
import org.koitharu.kotatsu.stats.data.StatsEntity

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

	@Test fun statsRequireSelectedReadableHistory() {
		val stats = """[{"manga_id":1,"started_at":2,"duration":3,"pages":4}]"""
		fixture("statistics" to stats, "history" to "[]", "settings" to """[{"example":true}]""") { file ->
			val preview = inspectBackup(file)
			assertEquals(setOf(BackupSection.STATS), preview.unreadable)
			assertEquals(setOf(BackupSection.SETTINGS), preview.counts.keys)
		}
		val preview = BackupPreview(mapOf(BackupSection.HISTORY to 1, BackupSection.STATS to 1), emptySet(), null)
		assertThrows(BadBackupFormatException::class.java) { preview.requireSelection(setOf(BackupSection.STATS)) }
		preview.requireSelection(preview.counts.keys)
	}

	@Test fun sessionCountsSurviveRoundTripAndLegacySessionsStillDecode() {
		val session = StatsEntity(42, 1, 2, 3, 4)
		val encoded = backupJson.encodeToString(StatisticBackup.serializer(), StatisticBackup(session))
		assertEquals(session, backupJson.decodeFromString(StatisticBackup.serializer(), encoded).toEntity())
		val legacy = """{"manga_id":42,"started_at":1,"duration":2,"pages":3}"""
		val row = backupJson.decodeFromString(StatisticBackup.serializer(), legacy)
		assertNull(row.chapters)
		assertEquals(0, row.toEntity().chapters)
	}

	@Test fun categoryDownloadsDistinguishMissingFromExplicitFalse() {
		val legacy = """{"category_id":1,"created_at":2,"sort_key":3,"title":"Books"}"""
		val row = backupJson.decodeFromString(CategoryBackup.serializer(), legacy)
		val local = row.toEntity().copy(downloadNewChapters = true)
		assertFalse(row.toEntity().downloadNewChapters)
		assertTrue(row.toEntity(local).downloadNewChapters)
		for (flag in listOf(true, false)) {
			val saved = CategoryBackup(local.copy(downloadNewChapters = flag))
			val encoded = backupJson.encodeToString(CategoryBackup.serializer(), saved)
			val decoded = backupJson.decodeFromString(CategoryBackup.serializer(), encoded)
			assertEquals(flag, decoded.toEntity(local).downloadNewChapters)
		}
	}
}
