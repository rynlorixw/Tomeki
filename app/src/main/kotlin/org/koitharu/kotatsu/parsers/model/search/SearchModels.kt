package org.koitharu.kotatsu.parsers.model.search

import org.koitharu.kotatsu.parsers.model.SortOrder

enum class SearchableField {
	TAG,
	STATE,
	CONTENT_RATING,
	CONTENT_TYPE,
	DEMOGRAPHIC,
	LANGUAGE,
	ORIGINAL_LANGUAGE,
	PUBLICATION_YEAR,
	AUTHOR,
	TITLE_NAME,
}

sealed interface QueryCriteria<T> {
	val field: SearchableField

	data class Include<T>(override val field: SearchableField, val values: Set<T>) : QueryCriteria<T>
	data class Exclude<T>(override val field: SearchableField, val values: Set<T>) : QueryCriteria<T>
	data class Match<T>(override val field: SearchableField, val value: T) : QueryCriteria<T>
	data class Range<T : Comparable<T>>(override val field: SearchableField, val from: T, val to: T) : QueryCriteria<T>
}

data class SearchCapability(
	val field: SearchableField,
	val criteriaTypes: Set<kotlin.reflect.KClass<out QueryCriteria<*>>> = emptySet(),
	val isMultiple: Boolean = false,
	val isExclusive: Boolean = false,
)

data class MangaSearchQueryCapabilities(
	val capabilities: Set<SearchCapability> = emptySet(),
) {
	constructor(vararg capabilities: SearchCapability) : this(capabilities.toSet())

	fun validate(query: MangaSearchQuery) = Unit
}

data class MangaSearchQuery internal constructor(
	@JvmField val criteria: Set<QueryCriteria<*>>,
	@JvmField val order: SortOrder?,
	@JvmField val offset: Int,
	@JvmField val skipValidation: Boolean,
) {
	fun newBuilder(): Builder = Builder().also {
		it.criteria.addAll(criteria)
		it.order = order
		it.offset = offset
		it.skipValidation = skipValidation
	}

	class Builder {
		internal val criteria = LinkedHashSet<QueryCriteria<*>>()
		internal var order: SortOrder? = null
		internal var offset: Int = 0
		internal var skipValidation: Boolean = false

		fun criterion(c: QueryCriteria<*>) = apply { criteria.add(c) }
		fun order(order: SortOrder?) = apply { this.order = order }
		fun offset(offset: Int) = apply { this.offset = offset }
		fun skipValidation(skip: Boolean) = apply { this.skipValidation = skip }

		fun build(): MangaSearchQuery = MangaSearchQuery(criteria.toSet(), order, offset, skipValidation)
	}

	companion object {
		val EMPTY = MangaSearchQuery(emptySet(), null, 0, false)
	}
}
