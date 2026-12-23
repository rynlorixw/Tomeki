package org.koitharu.kotatsu.browser

import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.*
import org.junit.Test

class BrowserRulesTest {
    private fun url(input: String) = requireNotNull(BrowserRules.address(input))

    @Test fun headerUsesTheActualHostAndNonDefaultPort() {
        assertEquals("example.org", BrowserRules.siteLabel("https://example.org:443/book?token=abc#title"))
        assertEquals("127.0.0.1:8090", BrowserRules.siteLabel("http://127.0.0.1:8090/"))
        assertEquals("other.example", BrowserRules.siteLabel("https://example.org@other.example/"))
        assertEquals("[::1]:8080", BrowserRules.siteLabel("http://[::1]:8080/"))
        assertNull(BrowserRules.siteLabel("about:blank"))
    }

    @Test fun directReaderRequiresSecureGalleryOrChapter() {
        assertTrue(BrowserRules.canOpenDirectly(url("https://nhentai.net/g/123456/")))
        assertTrue(BrowserRules.canOpenDirectly(url("example.org/book/chapter-13/")))
        assertFalse(BrowserRules.canOpenDirectly(url("http://example.org/book/chapter-13/")))
        assertFalse(BrowserRules.canOpenDirectly(url("nhentai.net.example.org/g/1234/")))
        assertFalse(BrowserRules.canOpenDirectly(url("example.org/book/")))
    }

    @Test fun numericInputAndBareDomains() {
        assertEquals("https://nhentai.net/g/123456/", BrowserRules.explicitGallery(" 123456 ").toString())
        assertEquals("https://example.org/book", url("example.org/book").toString())
        assertEquals("http://127.0.0.1:8090/", url("http://127.0.0.1:8090").toString())
    }

    @Test fun rejectsOtherSchemesAndCredentials() {
        listOf("", "javascript:alert(1)", "file:///sdcard/x", "data:text/html,hi",
            "intent://example.org", "https://user:pass@example.org", "not a website", "0",
            "https://example.org\\@example.com", "//example.org").forEach {
            assertNull(it, BrowserRules.address(it))
        }
    }

    @Test fun galleryPageNumberAndHostBoundary() {
        val target = BrowserRules.gallery(url("https://www.nhentai.net/g/12345/7/?ref=example"))
        assertEquals("https://nhentai.net/g/12345/", target?.url)
        assertEquals(7, target?.page)
        assertNull(BrowserRules.gallery(url("https://nhentai.net.example.org/g/123/")))
        assertNull(BrowserRules.gallery(url("https://nhentai.net/g/123/0/")))
        assertNull(BrowserRules.gallery(url("https://nhentai.net/search/?q=123")))
    }

    @Test fun noAutomaticMatchForSeriesAndLists() {
        assertNull(BrowserRules.chapterParent(url("example.org/manga/series/")))
        assertNull(BrowserRules.chapterParent(url("example.org/latest/chapters/")))
        assertNull(BrowserRules.chapterParent(url("example.org/")))
    }

    @Test fun onlyMatchesTheExactChapter() {
        val page = url("example.org/series/book/chapter-24/#top")
        assertEquals("https://example.org/series/book/", BrowserRules.chapterParent(page).toString())
        assertTrue(BrowserRules.matches(page, "/series/book/chapter-24"))
        assertFalse(BrowserRules.matches(page, "/series/book/chapter-2"))
        assertFalse(BrowserRules.matches(page, "https://other.org/series/book/chapter-24"))
        assertFalse(BrowserRules.matches(page, "/series/book/chapter-24?chapter=3"))
    }

    @Test fun adHostsMatchOnDomainBoundaries() {
        assertTrue(BrowserRules.blocked("doubleclick.net"))
        assertTrue(BrowserRules.blocked("Ads.DoubleClick.NET."))
        assertFalse(BrowserRules.blocked("notdoubleclick.net"))
        assertFalse(BrowserRules.blocked("doubleclick.net.example.org"))
        assertFalse(BrowserRules.blocked("images.example.org"))
    }

    @Test fun tabSelectionSurvivesStateRestoreAndClosing() {
        val state = SavedStateHandle()
        val tabs = BrowserTabs(state)
        tabs.visit("https://example.org/")
        tabs.visit("https://example.com/", true)
        tabs.visit("https://example.com/book")
        val restored = BrowserTabs(state)
        assertEquals(1, restored.current)
        assertEquals("https://example.com/book", restored.close(0))
        assertEquals(0, restored.current)
        assertNull(restored.close(0))
        assertTrue(restored.state.value.urls.isEmpty())
    }

    @Test fun searchKeepsLinksAndGalleryCodesAndEncodesKeywords() {
        assertEquals("https://example.org/book", BrowserRules.destination("example.org/book"))
        assertNull(BrowserRules.destination("123456"))
        assertNull(BrowserRules.address("1984"))
        assertNull(BrowserRules.destination("#1984"))
        assertEquals("https://nhentai.net/g/1984/", BrowserRules.explicitGallery("1984").toString())
        val search = url(requireNotNull(BrowserRules.destination("Volume 1 & 2 + café")))
        assertEquals("duckduckgo.com", search.host)
        assertEquals("Volume 1 & 2 + café", search.queryParameter("q"))
        for (invalid in listOf(" ", "javascript:alert(1)", "file:///tmp/a", "https://user:secret@host.com")) {
            assertNull(BrowserRules.destination(invalid))
        }
    }

    @Test fun freshSessionAndOlderStateWithoutPinsStartEmpty() {
        for (privateMode in listOf(false, true)) {
            for (stored in listOf(null, "{}")) {
                val tabs = BrowserTabs(SavedStateHandle())
                assertTrue(tabs.state.value.favorites.isEmpty())
                tabs.connect(privateMode, stored) { fail("Loading should not persist a session") }
                assertEquals(BrowserSnapshot(), tabs.state.value)
            }
        }
    }

    @Test fun regularSessionSurvivesRelaunchAndKeepsCloseAndFavoriteEdits() {
        var disk: String? = null
        fun launch() = BrowserTabs(SavedStateHandle()).apply { connect(false, disk) { disk = it } }
        val first = launch()
        assertTrue(first.state.value.favorites.isEmpty())
        val a = "https://example.org/a"
        val b = "https://example.org/b"
        first.visit(a)
        first.visit(b, true)
        first.select(0)
        first.record(a)
        first.record(b)
        first.record(a)
        first.toggleFavorite(a)
        val second = launch()
        assertEquals(0, second.current)
        assertEquals(listOf(a,b), second.state.value.urls)
        assertEquals(listOf(a,b), second.state.value.recent)
        assertEquals(listOf(a), second.state.value.favorites)
        second.close(0)
        second.forget(b)
        second.toggleFavorite(a)
        val third = launch()
        assertEquals(listOf(b), third.state.value.urls)
        assertEquals(listOf(a), third.state.value.recent)
        assertTrue(third.state.value.favorites.isEmpty())
        third.clearRecent()
        assertTrue(launch().state.value.recent.isEmpty())
    }

    @Test fun privateSessionDoesNotReadNormalTabsOrSaveBrowsing() {
        var disk: String? = null
        val normal = BrowserTabs(SavedStateHandle())
        normal.connect(false, null) { disk = it }
        normal.visit("https://example.org/book")
        normal.record("https://example.org/book")
        val saved = SavedStateHandle()
        val secret = BrowserTabs(saved)
        secret.connect(true, disk) { fail("private data persisted") }
        assertTrue(secret.state.value.urls.isEmpty())
        secret.visit("https://example.com/private")
        secret.record("https://example.com/private")
        assertTrue(secret.state.value.recent.isEmpty())
        assertTrue(saved.keys().isEmpty())
        assertTrue(BrowserTabs(saved).state.value.urls.isEmpty())
    }

    @Test fun damagedStateAndBoundedRecentPages() {
        val tabs = BrowserTabs(SavedStateHandle())
        tabs.connect(false, "broken") {}
        assertTrue(tabs.state.value.favorites.isEmpty())
        repeat(16) { tabs.record("https://example.com/$it") }
        assertEquals(12, tabs.state.value.recent.size)
        assertEquals("https://example.com/15", tabs.state.value.recent.first())
    }
}
