package org.koitharu.kotatsu.discover.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.koitharu.kotatsu.discover.domain.DiscoverFilter
import org.koitharu.kotatsu.discover.domain.DiscoverWindow
import org.koitharu.kotatsu.parsers.model.ContentType

class DiscoverSelectionTest {
	@Test
	fun topPeriodAloneCanBeReset() {
		val current = DiscoverSelection(window = DiscoverWindow.MONTH)
		assertEquals(DiscoverSelection(), current.reset(DiscoverTab.TOP))
		assertEquals(DiscoverWindow.WEEK, current.reset(DiscoverTab.TOP).window)
	}

	@Test
	fun editsNeverMutateCommittedSelection() {
		val current = DiscoverSelection(DiscoverFilter(ContentType.MANGA, "Drama"), DiscoverWindow.DAY)
		val draft = current.withGenre("Mystery").withType(ContentType.MANHWA)
		assertEquals(DiscoverFilter(ContentType.MANGA, "Drama"), current.filter)
		assertEquals(DiscoverFilter(ContentType.MANHWA, "Mystery"), draft.filter)
		assertEquals(DiscoverWindow.DAY, draft.window)
		assertEquals(DiscoverSelection(), draft.reset(DiscoverTab.TOP))
	}

	@Test
	fun forYouResetPreservesTheInvisibleTopPeriod() {
		val current = DiscoverSelection(window = DiscoverWindow.DAY).withGenre("Drama")
		assertEquals(DiscoverSelection(window = DiscoverWindow.DAY), current.reset(DiscoverTab.FOR_YOU))
	}

	@Test
	fun deselectionAffectsOnlyTheTappedChoice() {
		val current = DiscoverSelection().withGenre("Mystery").withType(ContentType.MANGA)
		assertNull(current.withGenre("Mystery").filter.genre)
		assertEquals(ContentType.MANGA, current.withGenre("Mystery").filter.type)
		assertNull(current.withType(ContentType.MANGA).filter.type)
		assertEquals("Mystery", current.withType(ContentType.MANGA).filter.genre)
	}
}
