package org.koitharu.kotatsu.favourites.domain

import org.koitharu.kotatsu.parsers.model.MangaSource

/** A temporary lens. Never write these exclusions to the user's hidden books. */
data class ShelfSelection(
	val type: LibraryType? = null,
	val source: MangaSource? = null,
	val group: Boolean = false,
	val rules: ShelfRules = ShelfRules(),
) {
	val count get() = listOfNotNull(type, source).size + rules.excluded.size + if (rules.range != null) 1 else 0
	fun applyTo(visibility: LibraryVisibility): LibraryVisibility =
		if (type == null) visibility else visibility.copy(
			hiddenTypes = visibility.hiddenTypes + LibraryType.entries.filterNot { it == type },
		)
}
