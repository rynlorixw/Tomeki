package org.koitharu.kotatsu.browser

import org.junit.Assert.*
import org.junit.Test

class SharedDraftTest {
	@Test fun keepTextEditableWithoutOpeningAPage() {
		assertEquals("Example title", sharedDraft(" Example  title "))
		assertEquals("https://example.org/title/12?a=b", sharedDraft("Sample\nhttps://example.org/title/12?a=b"))
		assertEquals("https://a.test https://b.test", sharedDraft("https://a.test https://b.test"))
		assertNull(sharedDraft("  "))
		assertNull(sharedDraft("x".repeat(8193)))
		assertNull(sharedDraft("https://ex\u202eample.org"))
	}
}
