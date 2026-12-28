package org.koitharu.kotatsu.favourites.domain

import kotlinx.serialization.Serializable

@Serializable
data class ShelfRules(
	val excluded: Set<String> = emptySet(),
	val range: ChapterRange? = null,
)

/** Counts cached chapters, never the printed number of the last chapter. Zero means unknown. */
@Serializable
data class ChapterRange(val min: Int? = null, val max: Int? = null, val includeUnknown: Boolean = false) {
	init {
		require(min == null || min > 0)
		require(max == null || max > 0)
		require(min == null || max == null || min <= max)
	}

	internal fun condition(count: String): String =
		"($count BETWEEN ${if (includeUnknown && min == null) 0 else min ?: 1} AND ${max ?: Int.MAX_VALUE}" +
			(if (includeUnknown && min != null) " OR $count = 0" else "") + ")"
}
