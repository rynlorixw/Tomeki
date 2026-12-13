package org.koitharu.kotatsu.parsers.model

import org.koitharu.kotatsu.parsers.util.format
import java.io.Serializable
import java.util.Locale

const val RATING_UNKNOWN: Float = -1f
const val YEAR_UNKNOWN: Int = 0
const val YEAR_MIN: Int = 1900

interface MangaSource {
	val name: String
}

data class SourceVariant(
	val id: String,
	val lang: String,
	val baseUrl: String,
	val domain: String,
	val nsfw: Boolean = false,
	val requiresWebview: Boolean = false,
	val engine: String? = null,
	val headers: Map<String, String> = emptyMap(),
) : Serializable {
	companion object {
		private const val serialVersionUID: Long = 1L
	}
}

open class ParserMangaSource(
	override val name: String,
	val title: String,
	val locale: String,
	val contentType: ContentType,
	val isBroken: Boolean = false,
	val baseUrl: String = "",
	val requiresWebview: Boolean = false,
	val engine: String? = null,
	val headers: Map<String, String> = emptyMap(),
	val variants: List<SourceVariant> = emptyList(),
) : MangaSource, Serializable {

	val availableLanguages: List<String>
		get() = variants.map { it.lang }.filter { it.isNotEmpty() }.distinct()

	val availableDomains: List<String>
		get() = variants.map { it.domain }.filter { it.isNotEmpty() }.distinct()

	val isMultiLanguage: Boolean
		get() = availableLanguages.size > 1

	override fun equals(other: Any?): Boolean {
		if (this === other) return true
		if (other !is ParserMangaSource) return false
		return name == other.name
	}

	override fun hashCode(): Int = name.hashCode()

	override fun toString(): String = name

	companion object {
		private const val serialVersionUID: Long = 1L
	}
}

enum class ContentType {
	MANGA,
	MANHWA,
	MANHUA,
	HENTAI,
	COMICS,
	NOVEL,
	ONE_SHOT,
	DOUJINSHI,
	IMAGE_SET,
	ARTIST_CG,
	GAME_CG,
	OTHER,
}

enum class ContentRating {
	SAFE,
	SUGGESTIVE,
	ADULT,
}

enum class Demographic {
	SHOUNEN,
	SHOUJO,
	SEINEN,
	JOSEI,
	KODOMO,
	NONE,
}

enum class MangaState {
	ONGOING,
	FINISHED,
	ABANDONED,
	PAUSED,
	UPCOMING,
	RESTRICTED,
}

enum class SortOrder {
	UPDATED,
	UPDATED_ASC,
	POPULARITY,
	POPULARITY_ASC,
	RATING,
	RATING_ASC,
	NEWEST,
	NEWEST_ASC,
	ALPHABETICAL,
	ALPHABETICAL_DESC,
	ADDED,
	ADDED_ASC,
	RELEVANCE,
	POPULARITY_HOUR,
	POPULARITY_TODAY,
	POPULARITY_WEEK,
	POPULARITY_MONTH,
	POPULARITY_YEAR,
}

data class MangaTag(
	@JvmField val title: String,
	@JvmField val key: String,
	@JvmField val source: MangaSource,
)

data class MangaPage(
	@JvmField val id: Long,
	@JvmField val url: String,
	@JvmField val preview: String?,
	@JvmField val source: MangaSource,
)

data class MangaChapter(
	@JvmField val id: Long,
	@JvmField val title: String?,
	@JvmField val number: Float,
	@JvmField val volume: Int,
	@JvmField val url: String,
	@JvmField val scanlator: String?,
	@JvmField val uploadDate: Long,
	@JvmField val branch: String?,
	@JvmField val source: MangaSource,
) {
	@Deprecated("Use title instead", ReplaceWith("title"))
	val name: String
		get() = title.orEmpty()

	fun numberString(): String? = if (number > 0f) number.format(2) else null

	fun volumeString(): String? = if (volume > 0) volume.toString() else null
}

data class Manga(
	@JvmField val id: Long,
	@JvmField val title: String,
	@JvmField val altTitles: Set<String> = emptySet(),
	@JvmField val url: String,
	@JvmField val publicUrl: String,
	@JvmField val rating: Float = RATING_UNKNOWN,
	@JvmField val contentRating: ContentRating? = null,
	@JvmField val coverUrl: String? = null,
	@JvmField val tags: Set<MangaTag> = emptySet(),
	@JvmField val state: MangaState? = null,
	@JvmField val authors: Set<String> = emptySet(),
	@JvmField val largeCoverUrl: String? = null,
	@JvmField val description: String? = null,
	@JvmField val chapters: List<MangaChapter>? = null,
	@JvmField val source: MangaSource,
) {
	@Deprecated("Use primary constructor with ContentRating and Set<String>")
	constructor(
		id: Long,
		title: String,
		altTitle: String?,
		url: String,
		publicUrl: String,
		rating: Float,
		isNsfw: Boolean,
		coverUrl: String?,
		tags: Set<MangaTag>,
		state: MangaState?,
		author: String?,
		largeCoverUrl: String? = null,
		description: String? = null,
		chapters: List<MangaChapter>? = null,
		source: MangaSource,
	) : this(
		id = id,
		title = title,
		altTitles = if (altTitle.isNullOrEmpty()) emptySet() else setOf(altTitle),
		url = url,
		publicUrl = publicUrl,
		rating = rating,
		contentRating = if (isNsfw) ContentRating.ADULT else ContentRating.SAFE,
		coverUrl = coverUrl,
		tags = tags,
		state = state,
		authors = if (author.isNullOrEmpty()) emptySet() else setOf(author),
		largeCoverUrl = largeCoverUrl,
		description = description,
		chapters = chapters,
		source = source,
	)

	@Deprecated("Use authors")
	val author: String?
		get() = authors.firstOrNull()

	@Deprecated("Use altTitles")
	val altTitle: String?
		get() = altTitles.firstOrNull()

	val hasRating: Boolean
		get() = rating > 0f && rating <= 1f

	@Deprecated("Use contentRating")
	val isNsfw: Boolean
		get() = contentRating == ContentRating.ADULT

	fun getChapters(branch: String?): List<MangaChapter> {
		val list = chapters ?: return emptyList()
		return list.filter { it.branch == branch }
	}

	fun findChapterById(id: Long): MangaChapter? = chapters?.find { it.id == id }

	fun requireChapterById(id: Long): MangaChapter =
		findChapterById(id) ?: throw NoSuchElementException("Chapter $id not found")

	fun getBranches(): Map<String?, Int> {
		val list = chapters ?: return emptyMap()
		val result = LinkedHashMap<String?, Int>()
		for (ch in list) {
			result[ch.branch] = (result[ch.branch] ?: 0) + 1
		}
		return result
	}
}

data class Favicon(
	@JvmField val url: String,
	@JvmField val size: Int,
	@JvmField val rel: String?,
) : Comparable<Favicon> {
	@JvmField
	val type: String = url.substringBefore('?').substringAfterLast('.', "").lowercase(Locale.ROOT)

	override fun compareTo(other: Favicon): Int {
		return size.compareTo(other.size)
	}
}

class Favicons(
	private val favicons: Collection<Favicon>,
	@JvmField val referer: String,
) : Collection<Favicon> by favicons {

	operator fun minus(favicon: Favicon): Favicons = Favicons(favicons - favicon, referer)

	fun find(size: Int, types: Set<String>? = null): Favicon? {
		if (favicons.isEmpty()) return null
		val filtered = if (types.isNullOrEmpty()) favicons else favicons.filter { it.type in types }
		val candidates = filtered.ifEmpty { favicons }
		return candidates.minByOrNull { kotlin.math.abs(it.size - size) }
	}

	companion object {
		@JvmStatic
		val EMPTY = Favicons(emptyList(), "")

		@JvmStatic
		fun single(url: String): Favicons = Favicons(listOf(Favicon(url, 0, null)), url)
	}
}

data class MangaListFilter(
	@JvmField val query: String? = null,
	@JvmField val tags: Set<MangaTag> = emptySet(),
	@JvmField val tagsExclude: Set<MangaTag> = emptySet(),
	@JvmField val locale: Locale? = null,
	@JvmField val originalLocale: Locale? = null,
	@JvmField val states: Set<MangaState> = emptySet(),
	@JvmField val contentRating: Set<ContentRating> = emptySet(),
	@JvmField val types: Set<ContentType> = emptySet(),
	@JvmField val demographics: Set<Demographic> = emptySet(),
	@JvmField val year: Int = YEAR_UNKNOWN,
	@JvmField val yearFrom: Int = YEAR_UNKNOWN,
	@JvmField val yearTo: Int = YEAR_UNKNOWN,
	@JvmField val author: String? = null,
) {
	fun isEmpty(): Boolean = query.isNullOrEmpty() && !hasNonSearchOptions()

	fun isNotEmpty(): Boolean = !isEmpty()

	fun hasNonSearchOptions(): Boolean = tags.isNotEmpty() ||
		tagsExclude.isNotEmpty() ||
		locale != null ||
		originalLocale != null ||
		states.isNotEmpty() ||
		contentRating.isNotEmpty() ||
		types.isNotEmpty() ||
		demographics.isNotEmpty() ||
		year != YEAR_UNKNOWN ||
		yearFrom != YEAR_UNKNOWN ||
		yearTo != YEAR_UNKNOWN ||
		!author.isNullOrEmpty()

	companion object {
		@JvmStatic
		val EMPTY = MangaListFilter()
	}
}

data class MangaListFilterCapabilities(
	val isMultipleTagsSupported: Boolean = false,
	val isTagsExclusionSupported: Boolean = false,
	val isSearchSupported: Boolean = false,
	val isSearchWithFiltersSupported: Boolean = false,
	val isYearSupported: Boolean = false,
	val isYearRangeSupported: Boolean = false,
	val isOriginalLocaleSupported: Boolean = false,
	val isAuthorSearchSupported: Boolean = false,
)

data class MangaListFilterOptions(
	val availableTags: Set<MangaTag> = emptySet(),
	val availableStates: Set<MangaState> = emptySet(),
	val availableContentRating: Set<ContentRating> = emptySet(),
	val availableContentTypes: Set<ContentType> = emptySet(),
	val availableDemographics: Set<Demographic> = emptySet(),
	val availableLocales: Set<Locale> = emptySet(),
)
