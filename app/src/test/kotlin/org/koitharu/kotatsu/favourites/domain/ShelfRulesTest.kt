package org.koitharu.kotatsu.favourites.domain

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ShelfRulesTest {
	@Test fun olderPresetsHaveNoNewRestrictions() {
		assertEquals(ShelfRules(), Json.decodeFromString<ShelfPreset>("""{"name":"Older","group":true}""").rules)
	}
	@Test fun rangesAndExclusionsRoundTrip() {
		val item = ShelfPreset("Short", setOf("Action"), rules = ShelfRules(setOf("Horror"), ChapterRange(1, 50, true)))
		assertEquals(item, Json.decodeFromString<ShelfPreset>(Json.encodeToString(item)))
		assertEquals(2, ShelfSelection(rules = item.rules).count)
	}
	@Test fun invalidBoundsAreRejected() {
		assertTrue(runCatching { ChapterRange(50, 49) }.isFailure)
		assertTrue(runCatching { ChapterRange(0) }.isFailure)
	}
}
