package org.koitharu.kotatsu.browser

import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.discover.data.testManga

class BrowserCoverTest {
    private val page = "https://www.toongod.org/webtoon/fixture/"

    @Test fun acceptsOnlySameSeriesAndSiteArtwork() {
        assertTrue(ToonGodCover.matches(page, "https://toongod.org/webtoon/fixture"))
        assertFalse(ToonGodCover.matches(page, page + "chapter-1/"))
        assertFalse(ToonGodCover.matches(page, page.replace("fixture", "other")))
        assertFalse(ToonGodCover.matches(page, page.replace("org", "org.example")))
        assertEquals("https://www.toongod.org/uploads/cover.jpg?v=1",
            ToonGodCover.imageUrl(page, "/uploads/cover.jpg?v=1"))
        for (value in listOf("file:///a.jpg", "https://toongod.org.example/a.jpg",
            "data:image/jpeg,xyz", "/img/placeholder.png", "//other.example/test.png", "/chapter/")) {
            assertNull(ToonGodCover.imageUrl(page, value))
        }
    }

    @Test fun onlyMissingCoverChanges() {
        val book = testManga("Saved").copy(coverUrl = "")
        val details = book.copy(title = "Remote", coverUrl = "small", largeCoverUrl = "large")
        assertEquals(book.copy(coverUrl = "small", largeCoverUrl = "large"), book.withMissingCoverFrom(details))
        assertEquals("large", book.withMissingCoverFrom(details.copy(coverUrl = null)).coverUrl)
        assertSame(details, details.withMissingCoverFrom(book.copy(coverUrl = "other")))
    }
}
