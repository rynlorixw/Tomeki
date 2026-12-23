package org.koitharu.kotatsu.download.ui.worker

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koitharu.kotatsu.download.domain.DownloadState
import org.koitharu.kotatsu.local.data.output.PageManifest
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.io.IOException
import java.util.zip.ZipEntry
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

	@Test fun emptyChapterFails() {
		assertTrue(runCatching { PageManifest().expect(0, 1, 0) }.exceptionOrNull() is IOException)
	}
}
