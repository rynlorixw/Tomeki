package org.koitharu.kotatsu.local.data.input

import org.junit.Assert.*
import org.junit.Test

class ComicInfoTest {
	@Test fun seriesIssueAndCreators() {
		val c = requireNotNull(ComicInfo.parse("""<ComicInfo><Series>夜空</Series><Number>2.5</Number>
			<Title>First light</Title><Volume>3</Volume><Writer>A, B; A</Writer>
			<Genre>Fantasy; Drama</Genre><Summary>A &amp; B</Summary></ComicInfo>"""))
		assertEquals("夜空 #2.5", c.displayTitle)
		assertEquals("First light", c.title)
		assertEquals(3, c.volume)
		assertEquals(setOf("A","B"), c.writers)
		assertEquals(setOf("Fantasy","Drama"), c.genres)
		assertEquals("A & B", c.summary)
	}
	@Test fun titleFallbackAndInvalidInput() {
		assertEquals("One", ComicInfo.parse("<ComicInfo><Title>One</Title></ComicInfo>")?.displayTitle)
		assertNull(ComicInfo.parse("<other/>"))
		assertNull(ComicInfo.parse("<ComicInfo>"))
		assertNull(ComicInfo.parse("<!DOCTYPE ComicInfo><ComicInfo/>"))
		assertNull(ComicInfo.parse("<ComicInfo>" + " ".repeat(256 * 1024) + "</ComicInfo>"))
	}
}
