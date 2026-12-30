package org.koitharu.kotatsu.backups.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeToSequence
import org.koitharu.kotatsu.backups.data.model.*
import org.koitharu.kotatsu.backups.domain.BackupSection
import org.koitharu.kotatsu.core.exceptions.BadBackupFormatException
import org.koitharu.kotatsu.filter.data.PersistableFilter
import org.koitharu.kotatsu.history.data.HistoryEntity
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.InterruptedIOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

internal val backupJson = Json {
	allowSpecialFloatingPointValues = true
	coerceInputValues = true
	encodeDefaults = true
	ignoreUnknownKeys = true
	useAlternativeNames = false
}

internal data class BackupPreview(
	val counts: Map<BackupSection, Int>,
	val unreadable: Set<BackupSection>,
	val createdAt: Long?,
	val protectedPositions: Int = 0,
) {
	fun requireSelection(selected: Set<BackupSection>) {
		if (selected.isEmpty() || !counts.keys.containsAll(selected) ||
			selected.any { it.prerequisite?.let { parent -> parent !in selected } == true }) throw BadBackupFormatException(null)
	}
}

// Keep the exact bytes being inspected private. A document provider can return different bytes on reopen.
internal suspend fun <T> withBackupCopy(
	cache: File,
	open: () -> InputStream,
	useCopy: suspend (File, ByteArray) -> T,
): T = withContext(Dispatchers.IO) {
	val copy = File.createTempFile("tmk-restore-", ".zip", cache)
	try {
		val digest = MessageDigest.getInstance("SHA-256")
		runInterruptible {
			DigestInputStream(open(), digest).use { input ->
				copy.outputStream().buffered().use { output ->
					val buffer = ByteArray(32 * 1024)
					var remaining = minOf(1L shl 30, cache.usableSpace - (32L shl 20))
					while (true) {
						if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
						val n = input.read(buffer)
						if (n < 0) break
						remaining -= n
						if (remaining < 0) throw java.io.IOException("Insufficient space or backup exceeds 1 GiB")
						output.write(buffer, 0, n)
					}
				}
			}
		}
		useCopy(copy, digest.digest())
	} finally {
		copy.delete()
	}
}

internal fun HistoryEntity?.keepPosition(incoming: HistoryBackup): Boolean =
	this != null && maxOf(updatedAt, deletedAt) >= incoming.updatedAt

internal fun inspectBackup(file: File, local: Map<Long, HistoryEntity> = emptyMap()): BackupPreview {
	var protectedPositions = 0
	val counts = mutableMapOf<BackupSection, Int>()
	val unreadable = mutableSetOf<BackupSection>()
	val seen = mutableSetOf<BackupSection>()
	var date: Long? = null
	try {
		// ZipInputStream alone can accept an archive cut off after the last local member.
		ZipFile(file).use { directory ->
			if (directory.size() > 512) throw BadBackupFormatException(null)
			var remaining = 2L shl 30
			for (member in directory.entries()) {
				if (member.size !in 0L..remaining) throw BadBackupFormatException(null)
				remaining -= member.size
			}
			ZipInputStream(file.inputStream().buffered()).use { input ->
				var entries = 0
				while (true) {
					val entry = input.nextEntry ?: break
					entries++
					val section = BackupSection.of(entry)
					if (section != null) {
						if (!seen.add(section)) throw BadBackupFormatException(null)
						try {
							val count = when (section) {
								BackupSection.INDEX -> {
									date = input.records<BackupIndex>().singleOrNull()?.createdAt
									0
								}
								BackupSection.HISTORY -> input.records<HistoryBackup>().onEach {
									if (local[it.mangaId].keepPosition(it)) protectedPositions++
								}.count()
								BackupSection.CATEGORIES -> input.records<CategoryBackup>().count()
								BackupSection.FAVOURITES -> input.records<FavouriteBackup>().count()
								BackupSection.BOOKMARKS -> input.records<BookmarkBackup>().count()
								BackupSection.SOURCES -> input.records<SourceBackup>().count()
								BackupSection.SCROBBLING -> input.records<ScrobblingBackup>().count()
								BackupSection.STATS -> input.records<StatisticBackup>().count()
								BackupSection.HIDDEN_IMAGES -> input.records<HiddenImageBackup>().count()
								BackupSection.DISMISSED -> input.records<DismissedBackup>().count()
								BackupSection.SAVED_FILTERS -> input.records<PersistableFilter>().count()
								BackupSection.SETTINGS, BackupSection.SETTINGS_READER_GRID, BackupSection.IDENTITY -> {
									val values = input.records<JsonObject>().singleOrNull()
									when {
										values.isNullOrEmpty() -> 0
										section != BackupSection.IDENTITY -> 1
										(values["secret"] as? JsonPrimitive)?.isString == true &&
											(values["secret"] as JsonPrimitive).content.isNotBlank() -> 1
										else -> 0
									}
								}
							}
							if (count > 0) counts[section] = count
						} catch (_: SerializationException) {
							if (section != BackupSection.INDEX) unreadable.add(section)
						}
					}
					input.closeEntry()
					val central = directory.getEntry(entry.name) ?: throw BadBackupFormatException(null)
					if (central.crc != entry.crc || central.size != entry.size) throw BadBackupFormatException(null)
				}
				if (entries != directory.size()) throw BadBackupFormatException(null)
			}
		}
	} catch (e: ZipException) {
		throw BadBackupFormatException(e)
	} catch (e: EOFException) {
		throw BadBackupFormatException(e)
	}
	for (section in BackupSection.entries) {
		val parent = section.prerequisite ?: continue
		if (parent !in counts && counts.remove(section) != null) unreadable.add(section)
	}
	if (counts.isEmpty()) throw BadBackupFormatException(null)
	return BackupPreview(counts, unreadable, date, protectedPositions)
}

private inline fun <reified T> InputStream.records(): Sequence<T> =
	backupJson.decodeToSequence<T>(this, DecodeSequenceMode.ARRAY_WRAPPED).onEach {
		if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
	}
