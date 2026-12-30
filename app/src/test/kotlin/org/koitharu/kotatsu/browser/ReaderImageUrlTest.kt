package org.koitharu.kotatsu.browser

import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.browser.cloudflare.ReaderImage

class ReaderImageUrlTest {
	@Test fun restrictToDirectToonTopImageUrls() {
		assertTrue(ReaderImage.matches("https://tb.ttfiles.site/images/2.webp?part=12"))
		for (url in listOf(
			"http://tb.ttfiles.site/1.webp",
			"https://user@tb.ttfiles.site/1.webp",
			"https://tb.ttfiles.site.example.org/1.webp",
			"https://tb.ttfiles.site:9000/1.webp",
			"https://tb.ttfiles.site/1.webp#another",
			"https://tb.ttfiles.site/verify?file=1.webp",
			"https://toontop.io/chapter/12",
		)) assertFalse(url, ReaderImage.matches(url))
	}
}
