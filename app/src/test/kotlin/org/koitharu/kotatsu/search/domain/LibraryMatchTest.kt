package org.koitharu.kotatsu.search.domain

import org.junit.Assert.*
import org.junit.Test

class LibraryMatchTest {
	private val book = LibraryText("Solo-Leveling", listOf("나 혼자만 레벨업"), sequenceOf("Chugong", "Fantasy", "Site A"))

	@Test fun normalizeAndRank() {
		assertEquals(1, LibraryMatch(" SOLO  LEVELING ").score(book))
		assertEquals(2, LibraryMatch("나 혼자만 레벨업").score(book))
		assertEquals(3, LibraryMatch("solo lev").score(book))
		assertEquals(4, LibraryMatch("level").score(book))
		assertEquals(5, LibraryMatch("Chugong fantasy site").score(book))
		assertEquals(searchKey("Café"), searchKey("Cafe\u0301"))
		assertNotEquals(searchKey("50.5"), searchKey("505"))
		assertNull(LibraryMatch("...").score(book))
	}

	@Test fun numbersAreSiteScopedOnlyWhenQualified() {
		val url = LibraryMatch("https://www.example.com/g/0042/3/")
		assertTrue(url.matchesGallery("example.com · #42"))
		assertFalse(url.matchesGallery("other.com · #42"))
		assertTrue(LibraryMatch("#0042").matchesGallery("other.com · #42"))
		assertFalse(LibraryMatch("42").matchesGallery("example.com · #421"))
	}

	@Test fun fallbackIsBounded() {
		for (text in listOf("Solo levelign", "Solo levelin", "solo leveliing", "solo levelling", "solo levoling")) {
			assertTrue(text, LibraryMatch(text).near(book.title))
		}
		assertFalse(LibraryMatch("Solo leaking").near(book.title))
		assertFalse(LibraryMatch("4600").near("4601"))
		assertFalse(LibraryMatch("a".repeat(65)).near("a".repeat(64)))
	}
}
