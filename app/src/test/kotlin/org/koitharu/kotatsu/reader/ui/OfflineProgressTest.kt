package org.koitharu.kotatsu.reader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

class OfflineProgressTest {
    private val source = ParserMangaSource("catalog", "Catalog", "en", ContentType.MANHWA)
    private fun chapter(id: Long, branch: String? = null) = MangaChapter(
        id = id, title = "Chapter $id", number = id.toFloat(), volume = 0,
        url = "/$id", scanlator = null, uploadDate = 0L, branch = branch, source = source,
    )
    private val local = Manga(id = 1, title = "Book", url = "/1", publicUrl = "", source = source,
        chapters = listOf(chapter(2)))

    @Test fun onlyTheHistoryUsesTheFullBranch() {
        val all = listOf(chapter(1), chapter(2), chapter(3), chapter(4, "other"))
        val history = requireNotNull(offlineProgressFor(local, all))
        assertEquals(all, history.book.chapters)
        assertEquals(listOf(1L, 2L, 3L), history.branches[null]?.map { it.id })
        assertEquals(listOf(2L), local.chapters?.map { it.id })
    }

    @Test fun staleOrAmbiguousCachesDoNotReplaceTheDownload() {
        assertNull(offlineProgressFor(local, null))
        assertNull(offlineProgressFor(local, listOf(chapter(1), chapter(3))))
        assertNull(offlineProgressFor(local, listOf(chapter(1), chapter(2, "other"))))
        assertNull(offlineProgressFor(local, listOf(chapter(2), chapter(2))))
    }
}
