package org.koitharu.kotatsu.favourites.domain

import org.koitharu.kotatsu.parsers.model.MangaSource

/** A temporary lens. Never write these exclusions to the user's hidden books. */
data class ShelfSelection(val type: LibraryType? = null, val source: MangaSource? = null, val group: Boolean = false) {
	val count get() = listOfNotNull(type, source).size
	fun applyTo(visibility: LibraryVisibility): LibraryVisibility =
		if (type == null) visibility else visibility.copy(
			hiddenTypes = visibility.hiddenTypes + LibraryType.entries.filterNot { it == type },
		)
}
