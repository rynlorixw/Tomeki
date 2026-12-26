package org.koitharu.kotatsu.favourites.domain

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ShelfPresetsTest {
	@Test fun downloadedSurvivesSavingAndRequiresACompatibleShelf() {
		val onlyDownloads = ShelfPreset("Offline", downloaded = true)
		val restored = Json.decodeFromString<ShelfPreset>(Json.encodeToString(onlyDownloads))
		assertTrue(restored.downloaded)
		assertTrue(restored.isAvailable(emptySet(), emptySet(), setOf("READING")))
		assertFalse(restored.isAvailable(emptySet(), emptySet(), emptySet()))
		assertFalse(restored.copy(status = "READING").isAvailable(emptySet(), emptySet(), setOf("READING")))
	}

	private val first = ShelfPreset("Café", setOf("Sci-fi", "Drama"), "MANGA", "test", true, "READING")

	@Test fun roundTripAndDefaults() {
		assertEquals(first, Json.decodeFromString<ShelfPreset>(Json.encodeToString(first)))
		assertEquals(ShelfPreset("A"), Json.decodeFromString<ShelfPreset>("""{"name":"A"}"""))
	}

	@Test fun namesAreIndependentOfCaseSpacingAndComposition() {
		val saved = mapOf("a" to first, "b" to first.copy(name = "Weekend"))
		assertTrue(saved.nameInUse("  CAFE\u0301  "))
		assertTrue(saved.nameInUse("WEEKEND", except = "a"))
		assertFalse(saved.nameInUse("café", except = "a"))
		assertFalse(saved.nameInUse("Daily"))
	}

	@Test fun missingOptionsCannotSilentlyWidenTheShelf() {
		assertTrue(first.isAvailable(setOf("MANGA"), setOf("test"), setOf("READING")))
		assertFalse(first.isAvailable(emptySet(), setOf("test"), setOf("READING")))
		assertFalse(first.isAvailable(setOf("MANGA"), emptySet(), setOf("READING")))
		assertFalse(first.isAvailable(setOf("MANGA"), setOf("test"), emptySet()))
		assertTrue(ShelfPreset("Old").isAvailable(emptySet(), emptySet(), emptySet()))
	}
}
