package org.koitharu.kotatsu.favourites.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

class LibraryVisibilityTest {
	private val source = ParserMangaSource("catalog", "Catalog", "en", ContentType.MANHWA)
	private val title = Manga(id = 1, title = "Title", url = "/title", publicUrl = "", source = source)

	@Test
	fun transientFiltersCannotUnhideAnything() {
		val hidden = LibraryVisibility(setOf(LibraryType.ADULT_MANHWA), setOf(1L))
		val onlyManhwa = ShelfSelection(type = LibraryType.MANHWA).applyTo(hidden)
		assertTrue(onlyManhwa.isHidden(title))
		assertFalse(onlyManhwa.isHidden(title.copy(id = 2L)))
		assertTrue(ShelfSelection(type = LibraryType.ADULT_MANHWA).applyTo(hidden)
			.isHidden(title.copy(id = 2L, contentRating = ContentRating.ADULT)))
		assertTrue(ShelfSelection().applyTo(hidden) == hidden)
	}

	@Test
	fun adultManhwaCanBeHiddenIndependently() {
		val visibility = LibraryVisibility(hiddenTypes = setOf(LibraryType.ADULT_MANHWA))
		assertFalse(visibility.isHidden(title))
		assertTrue(visibility.isHidden(title.copy(contentRating = ContentRating.ADULT)))
	}

	@Test
	fun doujinshiTagOverridesSourceType() {
		val tagged = title.copy(tags = setOf(MangaTag("Doujinshi", "doujinshi", source)))
		assertTrue(LibraryVisibility(setOf(LibraryType.DOUJINSHI)).isHidden(tagged))
		assertFalse(LibraryVisibility(setOf(LibraryType.MANHWA)).isHidden(tagged))
	}

	@Test
	fun titleTagsOverrideGenericMangaCatalog() {
		val catalog = ParserMangaSource("mixed", "Mixed", "en", ContentType.MANGA)
		val mangaOnly = LibraryVisibility(LibraryType.entries.toSet() - LibraryType.MANGA)
		for (tag in listOf("Manhwa", "Manhua", "Webtoon", "Adult manhwa", "Doujinshi")) {
			val item = title.copy(source = catalog, tags = setOf(MangaTag(tag, tag.lowercase(), catalog)))
			assertTrue(tag, mangaOnly.isHidden(item))
		}
		val webtoon = title.copy(
			source = catalog,
			tags = setOf(MangaTag("Webtoon", "webtoon", catalog)),
			contentRating = ContentRating.ADULT,
		)
		assertFalse(LibraryVisibility(setOf(LibraryType.MANHWA)).isHidden(webtoon))
		assertTrue(LibraryVisibility(setOf(LibraryType.ADULT_MANHWA)).isHidden(webtoon))
		assertFalse(mangaOnly.isHidden(title.copy(source = catalog)))
	}
}
