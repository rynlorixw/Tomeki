package org.koitharu.kotatsu.favourites.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.core.model.MissingMangaSource
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.SourceVariant
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

class LibraryVisibilityTest {
	private val source = ParserMangaSource("catalog", "Catalog", "en", ContentType.MANHWA)
	private val title = Manga(id = 1, title = "Title", url = "/title", publicUrl = "", source = source)

	@Test fun untaggedAdultManhwaUsesTheCatalogEvenWhenUnavailable() {
		val visibility = LibraryVisibility()
		for (id in listOf("ny_toontop_io_en", "ky_revivalscans_com_en")) {
			val catalog = ParserMangaSource(id, "Catalog", "en", ContentType.HENTAI)
			val book = title.copy(source = catalog, contentRating = ContentRating.ADULT)
			assertEquals(LibraryType.ADULT_MANHWA, visibility.typeOf(book))
			assertEquals(LibraryType.ADULT_MANHWA, visibility.typeOf(book.copy(source = MissingMangaSource(id))))
			assertEquals(LibraryType.ADULT_MANHWA, visibility.typeOf(book.copy(
				tags = setOf(MangaTag("Mature", "mature", catalog)))))
			assertEquals(LibraryType.MANHUA, visibility.typeOf(book.copy(
				tags = setOf(MangaTag("Manhua", "manhua", catalog)))))
			assertEquals(LibraryType.MANHWA, visibility.typeOf(book.copy(
				source = MissingMangaSource(id), contentRating = ContentRating.SAFE)))
		}
	}

	@Test fun sourceVariantsMatchWithoutTreatingEveryAdultCatalogAsManhwa() {
		val grouped = ParserMangaSource("brand", "Brand", "en", ContentType.HENTAI,
			variants = listOf(SourceVariant("ny_toontop_io_en", "en", "https://toontop.io", "toontop.io", true)))
		val other = ParserMangaSource("other", "Unrelated", "en", ContentType.HENTAI)
		val visibility = LibraryVisibility()
		assertEquals(LibraryType.ADULT_MANHWA, visibility.typeOf(title.copy(source = grouped)))
		assertEquals(LibraryType.OTHER, visibility.typeOf(title.copy(source = other, contentRating = ContentRating.ADULT)))
	}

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
