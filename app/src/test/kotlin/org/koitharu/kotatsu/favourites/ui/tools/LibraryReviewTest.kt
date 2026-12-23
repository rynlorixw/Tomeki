package org.koitharu.kotatsu.favourites.ui.tools

import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.core.db.entity.MangaEntity

class LibraryReviewTest {
    private fun entry(id: Long = 1L, address: String = "https://nhentai.net/g/42/") = LibraryEntry(
        MangaEntity(
            id = id, title = "Book $id", altTitles = null, url = address, publicUrl = address,
            rating = -1f, isNsfw = false, contentRating = null, coverUrl = "", largeCoverUrl = null,
            state = null, authors = null, source = "ny_nhentai_net_all",
        ), setOf(3, 7), setOf("Reading"),
    )

    @Test fun canonicalGalleryGroupsAreSiteSpecific() {
        val first = entry()
        val second = entry(2, "https://www.nhentai.net/g/00042/7/?page=9#mark")
        val other = entry(3, "https://example.org/g/42/")
        val unrelated = entry(4, "https://example.org/series/42/")
        val groups = duplicateGroups(listOf(first, first, second, other, unrelated))
        assertEquals(listOf(first, second), groups["nhentai.net · #42"])
        assertEquals(1, groups.size)
        assertNull(unrelated.gallery)
        assertTrue(duplicateGroups(listOf(first, first)).isEmpty())
        assertEquals(first.gallery, entry(5, "/g/42/").gallery)
        assertNull(galleryKey("https://nhentai.net/g/42/nope"))
        assertNull(galleryKey("https://nhentai.net/g/0/"))
    }

    @Test fun selectionCombinesGroupsWithoutCountingMembershipsTwice() {
        val item = entry()
        val s = Selection(setOf("x", item.manga.source), setOf(1, 3), setOf("Completed", "Reading"))
        assertTrue(s.includes(item))
        assertFalse(s.copy(sources = setOf("other")).includes(item))
        assertFalse(s.copy(categories = setOf(2)).includes(item))
        assertFalse(s.copy(statuses = setOf("Dropped")).includes(item))
        assertTrue(Selection().includes(item))
        assertEquals("Plan to read", readingLabel("planned"))
        assertEquals("Reading", readingLabel("CURRENT"))
        assertEquals("Re-reading", readingLabel("repeating"))
        assertNull(readingLabel(null))
    }

    @Test fun coverFallbackAndPlaceholders() {
        val book = entry()
        assertTrue(book.missingCover)
        assertTrue(book.copy(manga = book.manga.copy(coverUrl = "https://img.example/placeholder.png")).missingCover)
        assertFalse(book.copy(manga = book.manga.copy(largeCoverUrl = "https://img.example/42.jpg")).missingCover)
        assertFalse(book.copy(manga = book.manga.copy(coverUrl = "content://media/1")).missingCover)
    }

    @Test fun linkChecksDontCallTemporaryFailuresBroken() {
        assertEquals(Verdict.BROKEN, verdict(404))
        assertEquals(Verdict.BROKEN, verdict(410))
        assertEquals(Verdict.OK, verdict(206))
        assertEquals(Verdict.LIMITED, verdict(429))
        for (code in listOf(301, 401, 403, 405, 500, 503)) assertEquals(Verdict.UNKNOWN, verdict(code))
        for (url in listOf("", "example", "file:///local", "http://localhost", "https://x:y@example.com"))
            assertNull(webUrl(url))
    }

    @Test fun invalidEmbeddedCoversUseTheLargeFallbackAndDoNotExposeImageData() {
        val original = entry()
        for (url in listOf("data:image/png", "data:image/png;base64,", "data:image/webp;base64,??")) {
            val bad = original.copy(manga = original.manga.copy(coverUrl = url))
            assertTrue(bad.missingCover)
            assertEquals("Invalid embedded cover", bad.displayValue(Field.COVER))
            val fallback = bad.copy(manga = bad.manga.copy(largeCoverUrl = "https://example.org/image.jpg"))
            assertFalse(fallback.missingCover)
            assertEquals("https://example.org/image.jpg", fallback.value(Field.COVER))
        }
    }

    @Test fun literalPreviewSkipsUnmatchedAndRejectsStaleEdits() {
        val a = entry()
        val b = entry(2)
        val batch = listOf(a, b)
        assertTrue(previewChanges(batch, Field.TITLE, "", "x").isEmpty())
        val changes = previewChanges(batch, Field.TITLE, "Book", "Title")
        assertEquals(2, changes.size)
        assertEquals("Book 1", a.manga.title)
        assertEquals("Title 1", changes.first().applyTo(a.manga).title)
        assertTrue(runCatching { changes.first().applyTo(a.manga.copy(title = "Newer")) }.isFailure)
        assertEquals(1, previewChanges(batch, Field.TITLE, "Book 2", "One").size)
        assertTrue(previewChanges(batch, Field.LINK, ".", "x", single = true).isEmpty())
    }

    @Test fun linkReplacementsProtectIdentityAndHandleRelativePaths() {
        val original = entry()
        val rows = listOf(original)
        val wrong = previewChanges(rows, Field.LINK, "/42/", "/43/").single()
        assertNotNull(wrong.warning)
        assertTrue(runCatching { wrong.applyTo(original.manga) }.isFailure)
        assertNotNull(previewChanges(rows, Field.LINK, "nhentai.net", "example.org").single().warning)
        val relative = original.copy(manga = original.manga.copy(url = "/g/42/"))
        val good = previewChanges(listOf(relative), Field.LINK, "/42/", "/42").single()
        assertEquals("/g/42", good.applyTo(relative.manga).url)
        assertEquals("https://nhentai.net/g/42", good.applyTo(relative.manga).publicUrl)
        assertEquals(relative.id, good.applyTo(relative.manga).id)
    }

    @Test fun singleCoverRepairDoesNotAffectTitleOrLink() {
        val book = entry()
        val change = previewChanges(listOf(book), Field.COVER, "", "https://img.example/42.jpg", true).single()
        assertEquals(book.manga.copy(coverUrl = "https://img.example/42.jpg"), change.applyTo(book.manga))
    }
}
