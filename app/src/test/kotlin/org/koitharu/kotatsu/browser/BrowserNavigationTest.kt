package org.koitharu.kotatsu.browser

import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.*
import org.junit.Test

class BrowserNavigationTest {
    @Test fun checkpointRecoversOnlyTheMatchingPublicPageAndNeverPrivateHistory() {
        val url = "https://books.example/list"
        val state = SavedStateHandle()
        var disk: String? = null
        val first = BrowserTabs(state)
        first.connect(false, null) { disk = it }
        first.visit(url)
        val previous = BrowserTabs.Position("https://books.example/first", 12)
        first.rememberPosition(url, 834, listOf(previous))
        first.checkpoint(true)
        val second = BrowserTabs(state)
        second.connect(false, disk) {}
        assertEquals(834, second.restoredScroll(url))
        assertEquals(listOf(previous), second.previousPages())
        second.checkpoint(true)
        val privateTabs = BrowserTabs(state)
        privateTabs.connect(true, disk) { fail("private state persisted") }
        assertNull(privateTabs.restoredScroll(url))
        privateTabs.visit(url)
        privateTabs.rememberPosition(url, 999, listOf(previous))
        privateTabs.checkpoint(true)
        assertFalse(state.contains("visiblePage"))
        second.checkpoint(true)
        second.checkpoint(false)
        assertFalse(state.contains("visiblePage"))
        second.checkpoint(true)
        val unrelated = BrowserTabs(state)
        unrelated.connect(false, disk?.replace("/list", "/other")) {}
        assertNull(unrelated.restoredScroll(url))
        assertTrue(unrelated.previousPages().isEmpty())
    }

    @Test fun earlyErrorSurvivesStartButNotARetry() {
        val frame = MainFrameFailure()
        val url = "https://books.example/b"
        frame.record(url, 404)
        frame.started("$url#title")
        assertTrue(frame.failed)
        assertEquals(404, frame.finish(url))
        assertEquals(0, frame.finish(url))
        frame.started(url)
        assertFalse(frame.failed)
        assertNull(frame.finish(url))
    }

    @Test fun lateOrRateLimitedFailuresDoNotPoisonTheNextPage() {
        val frame = MainFrameFailure()
        val url = "https://books.example/one"
        frame.started(url)
        frame.record(url, 0)
        assertEquals(0, frame.finish(url))
        assertTrue(frame.failed)
        frame.record(url, 403)
        frame.started("https://books.example/two")
        assertFalse(frame.failed)
        assertNull(frame.finish("https://books.example/two"))
    }

    private fun page(value: String) = requireNotNull(BrowserRules.page(value))

    @Test fun goIsAlwaysTitleSearchUnlessThereIsAnAddress() {
        for (title in listOf("A volume", "12345", "#12345", "美しい物語", "Part 1 & 2")) {
            assertEquals(BrowserRules.Input.Titles(title), BrowserRules.classify("  $title  "))
        }
        assertEquals(BrowserRules.Input.Page("https://books.example/series/a"), BrowserRules.classify("books.example/series/a"))
        val pasted = "https://books.example/1\nhttps://books.example/2"
        assertEquals(BrowserRules.Input.Links(pasted), BrowserRules.classify(pasted))
        assertNull(BrowserRules.classify("https://books.example/1\nhttps://guest:secret@books.example/2"))
    }

    @Test fun invalidPageNeverFallsThroughToSearch() {
        for (bad in listOf("//books.example", "https:///books.example", "mailto:a@example.org",
            "https://@books.example", "https://a:b@books.example", "javascript:alert(1)", "file:///page",
            "https://books..example/x", "https://books.example:/x", "https://books.example/\\invalid")) {
            assertNull(bad, BrowserRules.page(bad))
            assertNull(bad, BrowserRules.classify(bad))
        }
        assertNull(BrowserRules.page("books.example"))
        assertEquals("http://books.example:8000/", page("http://books.example:8000").toString())
    }

    @Test fun onlyDetailCandidatesCanShowAutomaticLibraryActions() {
        for (path in listOf("https://books.example/serie/alpha", "https://books.example/webtoon/alpha/",
            "https://www.toongod.org/manhwa/test/", "https://nhentai.net/g/4321/")) {
            assertTrue(path, BrowserRules.detailsCandidate(page(path)))
        }
        for (path in listOf("https://books.example/", "https://books.example/manga/search?q=alpha",
            "https://books.example/series/alpha/chapter-1/", "https://nhentai.net/g/4321/10/",
            "https://books.example/search?q=alpha", "http://books.example/series/alpha")) {
            assertFalse(path, BrowserRules.detailsCandidate(page(path)))
        }
    }

    @Test fun canonicalAliasesDoNotMergeDifferentGalleriesOrQueryIds() {
        val galleries = BrowserRules.identityUrls(page("https://www.nhentai.net/g/4321/10/"))
        assertTrue("https://nhentai.net/g/4321/" in galleries)
        assertTrue("https://www.nhentai.net/g/4321" in galleries)
        assertFalse("https://nhentai.net/g/4322/" in galleries)
        val series = BrowserRules.identityUrls(page("https://books.example/series/a/?id=123#bio"))
        assertTrue("https://books.example/series/a?id=123" in series)
        assertFalse("https://books.example/series/a?id=124" in series)
    }

    @Test fun tabPositionsStayInMemoryAndFollowTheRightTabOnClose() {
        val a = "https://books.example/a"
        val b = "https://books.example/b"
        val session = BrowserTabs(SavedStateHandle())
        var disk: String? = null
        session.connect(false, null) { disk = it }
        session.visit(a)
        session.rememberPosition(a, 135, emptyList())
        session.visit(b, true)
        session.rememberPosition(b, 456, List(15) { BrowserTabs.Position(a, it) })
        assertEquals(12, session.previousPages().size)
        assertNull(session.restoredScroll(a))
        assertEquals(135, session.restoredScroll(session.select(0)))
        session.close(0)
        assertEquals(456, session.restoredScroll(b))
        val relaunched = BrowserTabs(SavedStateHandle())
        relaunched.connect(false, disk) {}
        assertNull(relaunched.restoredScroll(b))
        assertTrue(relaunched.previousPages().isEmpty())
    }

    @Test fun recentSearchesAreBoundedRemovableAndPrivateModeStaysSeparate() {
        var disk: String? = null
        val tabs = BrowserTabs(SavedStateHandle())
        tabs.connect(false, null) { disk = it }
        repeat(12) { tabs.searched("Title $it") }
        tabs.searched("Title 10")
        tabs.searched("https://books.example/")
        assertEquals(8, tabs.state.value.queries.size)
        assertEquals("Title 10", tabs.state.value.queries.first())
        tabs.forgetQuery("Title 10")
        assertFalse("Title 10" in tabs.state.value.queries)
        val secret = BrowserTabs(SavedStateHandle())
        secret.connect(true, disk) { fail("private query persisted") }
        secret.searched("Private title")
        assertTrue(secret.state.value.queries.isEmpty())
        tabs.clearQueries()
        assertTrue(tabs.state.value.queries.isEmpty())
    }
}
