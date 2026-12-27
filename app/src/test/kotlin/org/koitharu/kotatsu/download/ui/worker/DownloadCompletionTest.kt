package org.koitharu.kotatsu.download.ui.worker

import androidx.work.WorkInfo
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koitharu.kotatsu.core.util.ext.successfulWorkQuery
import org.koitharu.kotatsu.download.domain.DownloadState
import org.koitharu.kotatsu.local.data.MangaIndex
import org.koitharu.kotatsu.local.data.output.LocalMangaZipOutput
import org.koitharu.kotatsu.local.data.output.PageManifest
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class DownloadCompletionTest {
	@get:Rule val folder = TemporaryFolder()

	private fun archive(pages: List<Int>, empty: Int? = null) = folder.newFile().also { file ->
		ZipOutputStream(file.outputStream()).use { zip ->
			pages.forEachIndexed { i, page ->
				val extension = if (i == 0) ".webp" else ".jpg"
				zip.putNextEntry(ZipEntry(PageManifest.pageName(0, 1, page) + extension))
				if (page != empty) zip.write(42)
				zip.closeEntry()
			}
		}
	}

	@Test fun rateLimitIsQueuedWithoutFailureAndKeepsSavedPages() {
		val source = ParserMangaSource("catalog", "Catalog", "en", ContentType.MANHWA)
		val manga = Manga(id = 1, title = "Test", url = "/1", publicUrl = "", source = source)
		val waiting = DownloadState(manga, false, totalChapters = 1, totalPages = 18,
			currentPage = 8, isQueued = true, retryAtMillis = 47_000L)
		val data = waiting.toWorkData()
		assertFalse(waiting.isFinalState)
		assertTrue(DownloadState.isQueued(data))
		assertNull(DownloadState.getError(data))
		assertEquals(47_000L, DownloadState.retryAtMillis(data))
		assertEquals(9, DownloadState.savedPages(data))
		assertEquals(0L, waiting.completed(LocalManga(manga, folder.newFile())).retryAtMillis)
	}

	@Test fun recoveredDownloadClearsCaptchaAndReportsFullProgress() {
		val source = ParserMangaSource("catalog", "Catalog", "en", ContentType.MANHWA)
		val manga = Manga(id = 1, title = "Test", url = "/1", publicUrl = "", source = source)
		val state = DownloadState(manga, true, error = IOException("CAPTCHA"), errorMessage = "CAPTCHA",
			totalChapters = 1, totalPages = 255, currentPage = 253, isPaused = true, isStuck = true)
		val file = folder.newFile()
		val manifest = PageManifest()
		manifest.expect(0, 1, 255)
		manifest.verifyAndCommit(archive((254 downTo 0).toList()), file)
		val final = state.completed(LocalManga(manga, file))
		assertNull(final.error)
		assertNull(final.errorMessage)
		assertFalse(final.isPaused || final.isStuck || final.isIndeterminate)
		assertEquals(255, final.progress)
		assertEquals(final.max, final.progress)
	}

	@Test fun missingDuplicateAndEmptyPagesPreserveExistingFile() {
		val target = folder.newFile().apply { writeText("original") }
		val manifest = PageManifest()
		manifest.expect(0, 1, 3)
		for (bad in listOf(archive(listOf(0, 2)), archive(listOf(0, 1, 2, 0)), archive(listOf(0, 1, 2), 1))) {
			assertTrue(runCatching { manifest.verifyAndCommit(bad, target) }.exceptionOrNull() is IOException)
			assertEquals("original", target.readText())
		}
	}

	@Test fun retainedPagesMustSurviveCopyAndRename() {
		val target = archive(listOf(0, 1))
		val before = target.readBytes()
		val manifest = PageManifest()
		ZipFile(target).use { zip -> zip.entries().asSequence().forEach(manifest::expectCopy) }
		val failedRename = object : java.io.File(archive(listOf(0, 1)).path) {
			override fun renameTo(dest: java.io.File) = false
		}
		for (file in listOf(archive(listOf(0)), archive(listOf(0, 1), 1), failedRename)) {
			assertTrue(runCatching { manifest.verifyAndCommit(file, target) }.exceptionOrNull() is IOException)
			assertArrayEquals(before, target.readBytes())
		}
	}

	@Test fun sparseChaptersKeepOriginalPagePatternsAndCover() {
		val old = MangaIndex("""{"chapters":{"42":{"entries":"00000009_0042[0-9]{4}"}},"cover_entry":"cover.jpg"}""")
		val current = MangaIndex("""{"chapters":{"2":{"entries":"00000000_0002[0-9]{4}"}}}""")
		current.mergeArchiveChapters(old)
		val chapters = JSONObject(current.toString()).getJSONObject("chapters")
		assertEquals(2, chapters.length())
		assertEquals("00000009_0042[0-9]{4}", chapters.getJSONObject("42").getString("entries"))
		assertEquals("cover.jpg", current.getCoverEntry())
		val conflict = MangaIndex("""{"chapters":{"99":{"entries":"00000009_0042[0-9]{4}"}}}""")
		assertTrue(runCatching { current.mergeArchiveChapters(conflict) }.isFailure)
	}

	@Test fun filterKeepsCoverAndMetadataAndRejectsUnknownIds() = runBlocking {
		val file = folder.newFile()
		val index = """{"id":1,"source":"catalog","title":"Test","url":"/1","tags":[],"cover_entry":"cover.jpg",
			"chapters":{"1":{"url":"/a","entries":"a"},"2":{"url":"/b","entries":"b"}}}"""
		ZipOutputStream(file.outputStream()).use { zip ->
			for (name in listOf("index.json", "a.jpg", "b.jpg", "cover.jpg", "metadata.xml")) {
				zip.putNextEntry(ZipEntry(name))
				zip.write((if (name == "index.json") index else name).toByteArray())
				zip.closeEntry()
			}
		}
		val before = file.readBytes()
		assertTrue(runCatching { LocalMangaZipOutput.filterChapters(file, setOf(99L)) }.isFailure)
		assertArrayEquals(before, file.readBytes())
		LocalMangaZipOutput.filterChapters(file, setOf(1L))
		ZipFile(file).use { zip ->
			assertEquals(setOf("index.json", "b.jpg", "cover.jpg", "metadata.xml"),
				zip.entries().asSequence().map { it.name }.toSet())
		}
	}

	@Test fun alreadySavedClearsQueueAndCountsExistingChapters() {
		val source = ParserMangaSource("catalog", "Catalog", "en", ContentType.MANHWA)
		val manga = Manga(id = 1, title = "Test", url = "/1", publicUrl = "", source = source)
		val saved = LocalManga(manga, folder.newFile())
		val state = DownloadState(manga, true, isQueued = true).alreadySaved(saved, 2)
		assertFalse(state.isQueued || state.isIndeterminate)
		assertEquals(saved, state.localManga)
		assertEquals(2, state.downloadedChapters)
	}

	@Test fun clearCompletedOnlySelectsSuccessfulJobsForTheRequestedTag() {
		val query = successfulWorkQuery("synthetic-downloads")
		assertEquals(listOf("synthetic-downloads"), query.tags)
		assertEquals(listOf(WorkInfo.State.SUCCEEDED), query.states)
	}

	@Test fun emptyChapterFails() {
		assertTrue(runCatching { PageManifest().expect(0, 1, 0) }.exceptionOrNull() is IOException)
	}
}
