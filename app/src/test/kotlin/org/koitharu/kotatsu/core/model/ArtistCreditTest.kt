package org.koitharu.kotatsu.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistCreditTest {
	@Test fun preferArtistLinks() {
		assertEquals(setOf("Aria", "Nova"), galleryArtists("Aria\nNova\nAria", "[Circle (Other)] Book"))
	}
	@Test fun recoverExplicitByline() {
		assertEquals(setOf("Aria"), galleryArtists("group 127.9k", "(C102) [Studio (Aria)] Book"))
	}
	@Test fun avoidGuessingAmbiguousCredits() {
		assertTrue(galleryArtists("Group 127.7k", "[Studio] Book").isEmpty())
		assertTrue(galleryArtists("group", "Title [English]").isEmpty())
		assertEquals(setOf("Group Therapy"), galleryArtists("Group Therapy", "Book"))
	}
}
