package org.koitharu.kotatsu.favourites.domain

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.unwrap
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource

enum class LibraryType(@StringRes val label: Int) {
	MANGA(R.string.tomeki_type_manga),
	MANHWA(R.string.tomeki_type_manhwa),
	MANHUA(R.string.tomeki_type_manhua),
	DOUJINSHI(R.string.content_type_doujinshi),
	ADULT_MANHWA(R.string.tomeki_type_adult_manhwa),
	OTHER(R.string.tomeki_type_other);

	companion object {
		// These catalogs often supply a rating and genres but omit the format.
		// Keep the stored IDs usable even before the parser catalog has loaded.
		internal val manhwaSourceIds = setOf("ny_toontop_io_en", "ky_revivalscans_com_en")

		fun forSource(source: ParserMangaSource?): LibraryType {
			if (source == null) return OTHER
			return when {
				source.contentType == ContentType.DOUJINSHI || source.title.contains("doujin", true) ||
					source.title.equals("NHentai.net", true) -> DOUJINSHI
				source.title.equals("ToonGod", true) -> ADULT_MANHWA
				source.name in manhwaSourceIds || source.variants.any { it.id in manhwaSourceIds } -> MANHWA
				source.title.equals("Toonily", true) || source.title.equals("Asura Scans", true) -> MANHWA
				source.contentType == ContentType.HENTAI && source.title.contains("manhwa", true) -> ADULT_MANHWA
				source.contentType == ContentType.MANHWA -> MANHWA
				source.contentType == ContentType.MANGA -> MANGA
				source.contentType == ContentType.MANHUA -> MANHUA
				else -> OTHER
			}
		}
	}
}

data class LibraryVisibility(
	val hiddenTypes: Set<LibraryType> = emptySet(),
	val hiddenTitles: Set<Long> = emptySet(),
) {
	fun isHidden(manga: Manga): Boolean = manga.id in hiddenTitles || typeOf(manga) in hiddenTypes

	internal fun typeOf(manga: Manga, fallback: LibraryType = LibraryType.OTHER): LibraryType {
		val original = manga.source.unwrap()
		val source = original as? ParserMangaSource
		val sourceType = when {
			source != null -> LibraryType.forSource(source)
			original.name in LibraryType.manhwaSourceIds -> LibraryType.MANHWA
			else -> fallback
		}
		val adult = manga.contentRating == ContentRating.ADULT || source?.contentType == ContentType.HENTAI
		fun tagged(name: String) = manga.tags.any { it.title.equals(name, ignoreCase = true) }
		return when {
			tagged("doujinshi") -> LibraryType.DOUJINSHI
			tagged("adult manhwa") -> LibraryType.ADULT_MANHWA
			tagged("manhua") -> LibraryType.MANHUA
			tagged("manhwa") -> if (adult || sourceType == LibraryType.ADULT_MANHWA) LibraryType.ADULT_MANHWA else LibraryType.MANHWA
			tagged("manga") -> LibraryType.MANGA
			tagged("webtoon") -> if (adult || sourceType == LibraryType.ADULT_MANHWA) LibraryType.ADULT_MANHWA else LibraryType.MANHWA
			tagged("other") -> LibraryType.OTHER
			adult && sourceType == LibraryType.MANHWA -> LibraryType.ADULT_MANHWA
			else -> sourceType
		}
	}
}


fun AppSettings.observeLibraryVisibility() = observe(
	AppSettings.KEY_LIBRARY_HIDDEN_TYPES,
	AppSettings.KEY_LIBRARY_HIDDEN_TITLES,
).map { libraryVisibility }.distinctUntilChanged()
