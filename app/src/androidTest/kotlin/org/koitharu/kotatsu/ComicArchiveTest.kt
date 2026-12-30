package org.koitharu.kotatsu

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.local.data.input.LocalMangaParser
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ComicArchiveTest {
	@Test fun comicInfoInArchiveKeepsPageOrderAndIdentity() = runBlocking {
		val context = InstrumentationRegistry.getInstrumentation().targetContext
		val file = File.createTempFile("metadata", ".cbz", context.cacheDir)
		try {
			ZipOutputStream(file.outputStream()).use { zip ->
				fun entry(name: String, body: String) {
					zip.putNextEntry(ZipEntry(name))
					zip.write(body.toByteArray())
					zip.closeEntry()
				}
				entry("COMICINFO.xml", """<ComicInfo><Series>夜空</Series><Number>2.5</Number>
					<Writer>A, B; A</Writer><Genre>Fantasy; Drama</Genre></ComicInfo>""")
				entry("10.png", "ten")
				entry("2.png", "two")
			}
			val parser = LocalMangaParser(file)
			val book = parser.getManga(true).manga
			assertEquals(parser.getManga(false).manga.id, book.id)
			assertEquals("夜空 #2.5", book.title)
			assertEquals(setOf("A", "B"), book.authors)
			assertEquals(setOf("Fantasy", "Drama"), book.tags.map { it.title }.toSet())
			val chapter = requireNotNull(book.chapters).single()
			assertEquals(2.5f, chapter.number, 0f)
			assertEquals(listOf("2.png", "10.png"), parser.getPages(chapter).map { android.net.Uri.parse(it.url).fragment })
		} finally {
			file.delete()
		}
	}
}
