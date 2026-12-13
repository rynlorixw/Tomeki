package org.koitharu.kotatsu.core.parser.rust

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class RustParsersBundleTest {

	@Test
	fun `index variants remain reachable by their original source ids`() {
		val french = RustSourceSummary("catalog-fr", "Catalog", "fr", "https://fr.example.org")
		val english = RustSourceSummary("catalog-en", "Catalog", "en-US", "https://en.example.org")
		val bundle = RustParsersBundle(listOf(french, english), version = 12L)

		val source = bundle.sources.single()
		assertEquals(english.baseUrl, source.baseUrl)
		assertEquals(listOf("en", "fr"), source.variants.map { it.lang })
		assertSame(source, bundle.findSource(french.id))
		assertSame(source, bundle.findSource(english.id))
		assertSame(source, bundle.findSource(source.name))
		assertNull(bundle.findSource("missing"))
	}
}
