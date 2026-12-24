package org.koitharu.kotatsu.local.data.output

import androidx.annotation.WorkerThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.util.MimeTypes
import org.koitharu.kotatsu.core.util.ext.MimeType
import org.koitharu.kotatsu.core.util.ext.deleteAwait
import org.koitharu.kotatsu.core.util.ext.readText
import org.koitharu.kotatsu.core.zip.ZipOutput
import org.koitharu.kotatsu.local.data.MangaIndex
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.io.File
import java.util.zip.ZipFile

class LocalMangaZipOutput(
	rootFile: File,
	manga: Manga,
) : LocalMangaOutput(rootFile) {

	private val output = ZipOutput(File(rootFile.path + ".tmp"))
	private val index = MangaIndex(null)
	private val mutex = Mutex()

	init {
		if (!manga.isLocal) {
			index.setMangaInfo(manga)
		}
	}

	override suspend fun mergeWithExisting() = mutex.withLock {
		if (rootFile.exists()) {
			runInterruptible(Dispatchers.IO) {
				mergeWith(rootFile)
			}
		}
	}

	override suspend fun addCover(file: File, type: MimeType?) = mutex.withLock {
		val name = buildString {
			append(PageManifest.pageName(0, 0, 0))
			MimeTypes.getExtension(type)?.let { ext ->
				append('.')
				append(ext)
			}
		}
		runInterruptible(Dispatchers.IO) {
			output.put(name, file)
		}
		index.setCoverEntry(name)
	}

	override suspend fun addPage(chapter: IndexedValue<MangaChapter>, file: File, pageNumber: Int, type: MimeType?) =
		mutex.withLock {
			val name = buildString {
				append(PageManifest.pageName(chapter.value.branch.hashCode(), chapter.index + 1, pageNumber))
				MimeTypes.getExtension(type)?.let { ext ->
					append('.')
					append(ext)
				}
			}
			runInterruptible(Dispatchers.IO) {
				check(output.put(name, file)) { "Duplicate page in archive" }
			}
			index.addChapter(chapter, null)
		}

	override suspend fun flushChapter(chapter: MangaChapter): Boolean = false

	override suspend fun finish() = mutex.withLock {
		runInterruptible(Dispatchers.IO) {
			output.use { output ->
				check(output.put(ENTRY_NAME_INDEX, index.toString()))
				output.finish()
			}
		}
		runInterruptible(Dispatchers.IO) { manifest.verifyAndCommit(output.file, rootFile) }
		Unit
	}

	override suspend fun cleanup() = mutex.withLock {
		output.file.deleteAwait()
		Unit
	}

	override fun close() {
		output.close()
	}

	@WorkerThread
	private fun mergeWith(other: File) {
		ZipFile(other).use { zip ->
			val previous = MangaIndex(zip.readText(requireNotNull(zip.getEntry(ENTRY_NAME_INDEX))))
			index.mergeArchiveChapters(previous)
			for (entry in zip.entries()) {
				if (entry.name == ENTRY_NAME_INDEX) continue
				if (output.copyEntryFrom(zip, entry)) {
					if (!entry.isDirectory) manifest.expectCopy(entry)
				} else {
					check(entry.name == index.getCoverEntry()) { "Conflicting saved page in archive" }
				}
			}
		}
	}

	companion object {
		suspend fun filterChapters(file: File, idsToRemove: Set<Long>) =
			runInterruptible(Dispatchers.IO) {
				val temp = File.createTempFile("filter-", SUFFIX_TMP, file.absoluteFile.parentFile)
				val manifest = PageManifest()
				try {
					ZipFile(file).use { zip ->
						val index = MangaIndex(zip.readText(zip.getEntry(ENTRY_NAME_INDEX)))
						val chapters = requireNotNull(index.getMangaInfo()?.chapters)
						val removed = chapters.filter { it.id in idsToRemove }.map(index::getChapterNamesPattern)
						val retained = chapters.filterNot { it.id in idsToRemove }.map(index::getChapterNamesPattern)
						require(removed.size == idsToRemove.size) { "Chapter missing from archive" }
						idsToRemove.forEach { index.removeChapter(it) }
						val missing = retained.toMutableSet()
						ZipOutput(temp).use { output ->
							for (entry in zip.entries()) {
								if (entry.name == ENTRY_NAME_INDEX) continue
								if (entry.isDirectory) {
									output.addDirectory(entry.name)
									continue
								}
								val name = entry.name.substringBeforeLast('.')
								val kept = retained.firstOrNull { it.matches(name) }
								if (kept != null) missing.remove(kept)
								// Preserve the cover, unrecognized metadata, and any page still in use.
								if (kept == null && entry.name != index.getCoverEntry() && removed.any { it.matches(name) }) continue
								manifest.expectCopy(entry)
								check(output.copyEntryFrom(zip, entry))
							}
							check(missing.isEmpty()) { "Missing pages for a retained chapter" }
							check(output.put(ENTRY_NAME_INDEX, index.toString()))
							output.finish()
						}
					}
					manifest.verifyAndCommit(temp, file)
				} finally {
					temp.delete()
				}
				Unit
			}
	}
}
