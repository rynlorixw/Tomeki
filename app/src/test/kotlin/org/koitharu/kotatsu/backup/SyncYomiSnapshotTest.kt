package org.koitharu.kotatsu.backup

import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.backup.model.MihonBackup
import org.koitharu.kotatsu.backup.model.MihonBackupChapter
import org.koitharu.kotatsu.backup.model.MihonBackupHistory
import org.koitharu.kotatsu.backup.model.MihonBackupManga
import org.koitharu.kotatsu.backup.model.MihonBackupTracking

class SyncYomiSnapshotTest {
	private val remote = MihonBackupManga(
		source = 100L,
		url = "/series",
		notes = "kept",
		tracking = listOf(MihonBackupTracking(syncId = 1, libraryId = 50L)),
		history = listOf(MihonBackupHistory("/first", lastRead = 10L, readDuration = 300L)),
		chapters = listOf(
			MihonBackupChapter("/first", "First", bookmark = true, lastPageRead = 5L, lastModifiedAt = 10L),
			MihonBackupChapter("/second", "Second"),
		),
	)
	private val previous = MihonBackup(listOf(remote))

	@Test fun syncOnlyAcceptsNewerDatedHistoryWhenReadingPositionExists() {
		val local = HistoryEntity(
			mangaId = 1L, createdAt = 10L, updatedAt = 20L, chapterId = 12L,
			page = 5, scroll = 0f, percent = 0.4f, deletedAt = 0L, chaptersCount = 2,
		)
		assertTrue(local.keepSyncYomiPosition(null))
		assertTrue(local.keepSyncYomiPosition(10L))
		assertTrue(local.keepSyncYomiPosition(20L))
		assertFalse(local.keepSyncYomiPosition(30L))
		assertTrue(local.copy(deletedAt = 40L).keepSyncYomiPosition(30L))
		assertFalse(null.keepSyncYomiPosition(30L))
	}

	@Test fun titlesMustMatchBySourceAndUrlBeforeReplacingServerData() {
		assertNull(preserveRemoteRecords(previous, MihonBackup(emptyList())))
		assertNull(preserveRemoteRecords(previous, MihonBackup(listOf(remote.copy(source = 200L)))))
		assertNull(preserveRemoteRecords(previous, MihonBackup(listOf(remote.copy(url = "/other")))))
	}

	@Test fun localProgressDoesNotEraseRemoteMetadataOrUnreadChapters() {
		val local = MihonBackupManga(
			source = 100L,
			url = "/series",
			history = listOf(MihonBackupHistory("/first", lastRead = 20L)),
			chapters = listOf(MihonBackupChapter("/first", "First", lastPageRead = 7L, lastModifiedAt = 20L)),
		)
		val merged = requireNotNull(preserveRemoteRecords(previous, MihonBackup(listOf(local)))).backupManga.single()
		assertEquals(remote.tracking, merged.tracking)
		assertEquals("kept", merged.notes)
		assertEquals(2, merged.chapters.size)
		assertTrue(merged.chapters.first().bookmark)
		assertEquals(7L, merged.chapters.first().lastPageRead)
		assertEquals(20L, merged.history.single().lastRead)
		assertEquals(300L, merged.history.single().readDuration)
	}
}
