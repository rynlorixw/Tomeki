package org.koitharu.kotatsu.search.ui.multi

import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.favourites.domain.LibraryVisibility
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

class SearchRegressionTest {
	@Test fun localCopiesRespectVisibilityAndSourceRating() = kotlinx.coroutines.runBlocking {
		val source = ParserMangaSource("catalog", "Catalog", "en", ContentType.MANHWA)
		val book = Manga(id = 1, title = "Test", url = "/1", publicUrl = "", source = source)
		val local = listOf(book.copy(id = 2))
		val hidden = LibraryVisibility(hiddenTitles = setOf(book.id))
		assertEquals(emptyList<Manga>(), local.visibleLocalResults(hidden, false) { book })
		assertEquals(emptyList<Manga>(), local.visibleLocalResults(LibraryVisibility(), true) {
			book.copy(contentRating = ContentRating.ADULT)
		})
		assertEquals(local, local.visibleLocalResults(hidden, true) { null })
		assertEquals(local, local.visibleLocalResults(LibraryVisibility(), false) { error("Unneeded lookup") })
	}

	@Test
	fun pinnedOnlyIntersectsPresetWithoutEditingIt() {
		val preset = linkedSetOf("a", "b")
		fun sources(pins: Set<String>?) = listOf("a", "b", "c").filter { inSearchPreset(it, preset, pins) }
		assertEquals(listOf("b"), sources(setOf("b", "c")))
		assertEquals(emptyList<String>(), sources(emptySet()))
		assertEquals(emptyList<String>(), sources(setOf("c")))
		assertEquals(listOf("a", "b"), sources(null))
		assertEquals(setOf("a", "b"), preset)
	}

	@Test
	fun savedMatchesRespectBothFiltersWithoutMutatingLibrary() {
		val source = ParserMangaSource("catalog", "Catalog", "en", ContentType.MANHWA)
		val title = Manga(id = 1, title = "Test", url = "/1", publicUrl = "", source = source)
		val adult = title.copy(id = 2, contentRating = ContentRating.ADULT)
		val saved = listOf(title, adult, title.copy(id = 3))
		val visibility = LibraryVisibility(emptySet(), setOf(3L))
		assertEquals(listOf(title), saved.visibleInGlobalSearch(visibility, true))
		assertEquals(listOf(title, adult), saved.visibleInGlobalSearch(visibility, false))
		assertEquals(3, saved.size)
	}
}
