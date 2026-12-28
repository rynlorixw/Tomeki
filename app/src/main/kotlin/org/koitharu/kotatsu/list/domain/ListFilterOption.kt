package org.koitharu.kotatsu.list.domain

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.entity.toEntity
import org.koitharu.kotatsu.core.model.FavouriteCategory
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.model.titleResId
import org.koitharu.kotatsu.core.model.unwrap
import org.koitharu.kotatsu.core.parser.external.ExternalMangaSource
import org.koitharu.kotatsu.favourites.domain.LibraryVisibility
import org.koitharu.kotatsu.core.parser.favicon.faviconUri
import org.koitharu.kotatsu.parsers.model.ContentType as MangaContentType
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

sealed interface ListFilterOption {

	@get:StringRes
	val titleResId: Int

	@get:DrawableRes
	val iconResId: Int

	val titleText: CharSequence?

	val groupKey: String

	fun getIconData(): Any? = null

	data object All : ListFilterOption {

		override val titleResId: Int
			get() = R.string.download_filter_all

		override val iconResId: Int
			get() = 0

		override val titleText: CharSequence?
			get() = null

		override val groupKey: String
			get() = "_all"
	}

	data object Downloaded : ListFilterOption {

		override val titleResId: Int
			get() = R.string.on_device

		override val iconResId: Int
			get() = R.drawable.ic_storage

		override val titleText: CharSequence?
			get() = null

		override val groupKey: String
			get() = "_downloaded"
	}

	enum class Macro(
		@StringRes override val titleResId: Int,
		@DrawableRes override val iconResId: Int,
	) : ListFilterOption {

		COMPLETED(R.string.status_completed, R.drawable.ic_state_finished),
		ONGOING(R.string.state_ongoing, R.drawable.ic_state_ongoing),
		UNREAD(R.string.unread, R.drawable.ic_unread),
		NEW_CHAPTERS(R.string.new_chapters, R.drawable.ic_updated),
		FAVORITE(R.string.favourites, R.drawable.ic_heart_outline),
		NSFW(R.string.nsfw, R.drawable.ic_nsfw),
		;

		override val titleText: CharSequence?
			get() = null

		override val groupKey: String
			get() = name
	}

	data class Branch(
		override val titleText: String?,
		val chaptersCount: Int,
	) : ListFilterOption {

		override val titleResId: Int
			get() = if (titleText == null) R.string.system_default else 0

		override val iconResId: Int
			get() = R.drawable.ic_language

		override val groupKey: String
			get() = "_branch"
	}

	data class Tag(
		val tag: MangaTag
	) : ListFilterOption {

		val tagId: Long = tag.toEntity().id

		override val titleResId: Int
			get() = 0

		override val iconResId: Int
			get() = R.drawable.ic_tag

		override val titleText: String
			get() = tag.title

		override val groupKey: String
			get() = "_tag"
	}

	data class TagTitle(
		override val titleText: String,
	) : ListFilterOption {

		override val titleResId: Int
			get() = 0

		override val iconResId: Int
			get() = R.drawable.ic_tag

		override val groupKey: String
			get() = "_tag"
	}

	data class Favorite(
		val category: FavouriteCategory
	) : ListFilterOption {

		override val titleResId: Int
			get() = 0

		override val iconResId: Int
			get() = R.drawable.ic_heart_outline

		override val titleText: String
			get() = category.title

		override val groupKey: String
			get() = "_favcat"
	}

	data class Source(
		val mangaSource: MangaSource
	) : ListFilterOption {
		override val titleResId: Int
			get() = when (mangaSource.unwrap()) {
				is ExternalMangaSource -> R.string.external_source
				LocalMangaSource -> R.string.local_storage
				else -> 0
			}

		override val iconResId: Int
			get() = R.drawable.ic_web

		override val titleText: CharSequence?
			get() = when (val source = mangaSource.unwrap()) {
				is ParserMangaSource -> source.title
				else -> null
			}

		override val groupKey: String
			get() = "_source"

		override fun getIconData() = mangaSource.faviconUri()
	}

	data class ContentType(
		val contentType: MangaContentType,
	) : ListFilterOption {

		override val titleResId: Int
			get() = contentType.titleResId

		override val iconResId: Int
			get() = R.drawable.ic_book_page

		override val titleText: CharSequence?
			get() = null

		override val groupKey: String
			get() = "_content_type"
	}

	data class Visibility(
		val visibility: LibraryVisibility,
		val showHidden: Boolean = false,
		val shelfRules: org.koitharu.kotatsu.favourites.domain.ShelfRules = org.koitharu.kotatsu.favourites.domain.ShelfRules(),
	) : ListFilterOption {
		override val titleResId: Int get() = R.string.tomeki_hidden_titles
		override val iconResId: Int get() = 0
		override val titleText: CharSequence? get() = null
		override val groupKey: String get() = "_visibility"
	}

	data class TrackingStatus(
		val status: ScrobblingStatus,
	) : ListFilterOption {

		override val titleResId: Int
			get() = when (status) {
				ScrobblingStatus.PLANNED -> R.string.tomeki_plan_to_read
				ScrobblingStatus.READING -> R.string.status_reading
				ScrobblingStatus.RE_READING -> R.string.status_re_reading
				ScrobblingStatus.COMPLETED -> R.string.status_completed
				ScrobblingStatus.ON_HOLD -> R.string.status_on_hold
				ScrobblingStatus.DROPPED -> R.string.status_dropped
			}

		override val iconResId: Int
			get() = R.drawable.ic_eye_tracking

		override val titleText: CharSequence?
			get() = null

		override val groupKey: String
			get() = "_tracking_status"
	}

	data class Inverted(
		val option: ListFilterOption,
		override val iconResId: Int,
		override val titleResId: Int,
		override val titleText: CharSequence?,
	) : ListFilterOption {

		override val groupKey: String
			get() = "_inv" + option.groupKey
	}

	companion object {

		val SFW
			get() = Inverted(
				option = Macro.NSFW,
				iconResId = R.drawable.ic_sfw,
				titleResId = R.string.sfw,
				titleText = null,
			)

		val NOT_FAVORITE
			get() = Inverted(
				option = Macro.FAVORITE,
				iconResId = R.drawable.ic_heart_off,
				titleResId = R.string.not_in_favorites,
				titleText = null,
			)
	}
}
