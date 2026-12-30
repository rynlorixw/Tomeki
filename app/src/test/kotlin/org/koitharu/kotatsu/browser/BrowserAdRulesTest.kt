package org.koitharu.kotatsu.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAdRulesTest {
    @Test fun blocksAdServersButDoesNotMatchLookalikes() {
        assertTrue(BrowserRules.blockRequest("ropsumemu.com", "/rotation", false))
        assertTrue(BrowserRules.blockRequest("cdn.ropsumemu.com", "/frame", false))
        assertFalse(BrowserRules.blockRequest("ropsumemu.com.reader.org", "/cover", false))
        assertTrue(BrowserRules.blockRequest("cdn.HighPerformanceFormat.com.", "/a", false))
        assertTrue(BrowserRules.blockRequest("track.exoclick.com", "/redirect", true))
        assertFalse(BrowserRules.blockRequest("notexoclick.com", "/chapter/ads", false))
        assertFalse(BrowserRules.blockRequest("doubleclick.net.reader.org", "/read", false))
    }

    @Test fun scopedResourceRulesKeepContentIntact() {
        for (path in listOf("/ads/serve", "/js/ads.min.js", "/PopUnder.js", "/adserver/show")) {
            assertTrue(path, BrowserRules.blockRequest("reader.org", path, false))
            assertFalse(path, BrowserRules.blockRequest("reader.org", path, true))
        }
        for (path in listOf("/downloads.js", "/uploads/page.jpg", "/manga/ads/chapter-1", "/comments")) {
            assertFalse(path, BrowserRules.blockRequest("reader.org", path, false))
        }
        assertFalse(BrowserRules.blockRequest("challenges.cloudflare.com", "/turnstile/v0/api.js", false))
    }

    @Test fun versionedAdScriptsAreLimitedToExactResourceNames() {
        for (path in listOf("/cdn/ad-loader.min.js", "/assets/ad-inserter.v2.3.js", "/ads-12.mjs", "/ads.min.23.js")) {
            assertTrue(path, BrowserRules.blockRequest("reader.org", path, false))
            assertFalse(path, BrowserRules.blockRequest("reader.org", path, true))
        }
        for (path in listOf("/reader/chapter-loader.v2.3.js", "/downloads.min.js", "/covers/ads-12.webp",
            "/captcha/loader.js", "/auth/ad-loader.js.map", "/manga/ad-inserter.v2/7")) {
            assertFalse(path, BrowserRules.blockRequest("reader.org", path, false))
        }
    }

    @Test fun unsolicitedJumpRequiresUnrelatedSite() {
        val from = "https://www.reader.org/series"
        assertTrue(BrowserRules.unsolicitedNavigation(from, "https://unrelated.org/"))
        assertTrue(BrowserRules.unsolicitedNavigation(from, "https://reader.org.example.com/"))
        assertFalse(BrowserRules.unsolicitedNavigation(from, "https://cdn.reader.org/chapter-2"))
        assertFalse(BrowserRules.unsolicitedNavigation(null, "https://reader.org/"))
        assertFalse(BrowserRules.unsolicitedNavigation("about:blank", "https://reader.org/"))
    }

    @Test fun adSpecificPopupAssetsDoNotBlockReaderOrCommentDialogs() {
        for (path in listOf("/assets/popup-ad.min.js", "/video-ads.js", "/ad-popup/overlay", "/js/interstitial-ad.js")) {
            assertTrue(path, BrowserRules.blockRequest("reader.org", path, false))
            assertFalse(path, BrowserRules.blockRequest("reader.org", path, true))
        }
        for (path in listOf("/popup.js", "/reader/video.js", "/comments/dialog.js", "/manga/ad-popup/page1.jpg")) {
            assertFalse(path, BrowserRules.blockRequest("reader.org", path, false))
        }
    }
}
