package org.koitharu.kotatsu.favourites.data

import android.database.DatabaseUtils.sqlEscapeString
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import org.intellij.lang.annotations.Language
import org.koitharu.kotatsu.core.db.MangaQueryBuilder
import org.koitharu.kotatsu.core.db.sourceCondition
import org.koitharu.kotatsu.core.db.storedNames
import org.koitharu.kotatsu.core.db.TABLE_FAVOURITES
import org.koitharu.kotatsu.core.db.entity.ChapterEntity
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.core.db.entity.MangaWithTags
import org.koitharu.kotatsu.core.parser.bundle.ActiveParsers
import org.koitharu.kotatsu.favourites.domain.model.Cover
import org.koitharu.kotatsu.history.data.HistoryEntity
import org.koitharu.kotatsu.favourites.domain.LibraryType
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.domain.ReadingProgress.Companion.PROGRESS_COMPLETED
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import org.koitharu.kotatsu.tracker.data.TrackEntity

data class ShelfStatusCount(val statusIndex: Int, val total: Int)

data class ShelfChapter(
    val mangaId: Long, val latest: Float?, val progress: Int?, val finished: Boolean,
    val newCount: Int, val score: Float?, val status: String?,
    val historyChapter: Float? = null, val downloaded: Boolean = false,
) {
    val lastRead: Float? get() = historyChapter?.takeIf { it > 0f } ?: progress?.takeIf { it > 0 }?.toFloat()
    fun chapterLabel(gallery: Boolean = false): String? {
        fun Float.label() = toString().removeSuffix(".0")
        val end = latest?.takeIf { it > 0f }
        if (gallery) return end?.let { "Ch. ${it.label()}" }
        val current = lastRead ?: end?.let { if (finished) it else 1f } ?: return null
        return "Ch. ${current.label()}" + (end?.let { "/${it.label()}" } ?: "")
    }
    val unread: Boolean get() = newCount > 0 || (!finished && latest != null && latest > (lastRead ?: 0f))
}

@Dao
abstract class FavouritesDao : MangaQueryBuilder.ConditionCallback {

	/** SELECT **/
	@Query("""
        SELECT f.manga_id AS mangaId, c.number AS latest, s.chapter AS progress, r.number AS historyChapter,
          EXISTS(SELECT 1 FROM local_index l WHERE l.manga_id = f.manga_id) AS downloaded,
          CASE WHEN (h.percent >= 0.999 AND h.chapter_id=c.chapter_id)
                OR (s.status='completed' AND (s.chapter=0 OR s.chapter>=c.number OR c.number IS NULL))
               THEN 1 ELSE 0 END AS finished,
          IFNULL(t.chapters_new,0) AS newCount, s.rating AS score, s.status AS status
        FROM (SELECT DISTINCT manga_id FROM favourites WHERE deleted_at=0 AND manga_id IN (:ids)) f
        LEFT JOIN scrobblings s ON s.manga_id=f.manga_id AND s.scrobbler=0 AND s.id=0
        LEFT JOIN history h ON h.manga_id=f.manga_id AND h.deleted_at=0
        LEFT JOIN chapters r ON r.manga_id=h.manga_id AND r.chapter_id=h.chapter_id
        LEFT JOIN tracks t ON t.manga_id=f.manga_id
        LEFT JOIN chapters c ON c.manga_id=f.manga_id AND c.chapter_id=(
          SELECT x.chapter_id FROM chapters x WHERE x.manga_id=f.manga_id
          ORDER BY x.`index` DESC LIMIT 1)
    """)
	abstract fun observeShelf(ids: List<Long>): Flow<List<ShelfChapter>>

	@Query("SELECT DISTINCT manga_id FROM favourites WHERE deleted_at=0")
	abstract suspend fun activeLibraryIds(): LongArray


	@Transaction
	@Query("SELECT * FROM favourites WHERE deleted_at = 0 GROUP BY manga_id ORDER BY created_at DESC")
	abstract suspend fun findAll(): List<FavouriteManga>

	@Query("SELECT * FROM favourites WHERE deleted_at = 0")
	abstract suspend fun activeMemberships(): List<FavouriteEntity>

	@Transaction
	@Query("SELECT * FROM favourites WHERE deleted_at = 0 GROUP BY manga_id ORDER BY created_at DESC LIMIT :limit")
	abstract suspend fun findLast(limit: Int): List<FavouriteManga>

	/** Changes whenever anything is added or removed. */
	@Query("SELECT count(*) || ':' || ifnull(max(created_at), 0) FROM favourites WHERE deleted_at = 0")
	abstract suspend fun getLibraryVersion(): String

	/** See [LibraryRow]. */
	@Query(
		"""SELECT m.manga_id AS id, m.title AS title, m.alt_title AS altTitles, m.source AS source, m.url AS url,
		NULL AS percent, NULL AS updatedAt, NULL AS chapters,
		(SELECT group_concat(t.title, '|') FROM manga_tags mt JOIN tags t ON t.tag_id = mt.tag_id WHERE mt.manga_id = m.manga_id) AS tags
		FROM manga m WHERE m.manga_id IN (SELECT manga_id FROM favourites WHERE deleted_at = 0)""",
	)
	abstract suspend fun findLibraryRows(): List<org.koitharu.kotatsu.history.data.LibraryRow>

	@Transaction
	@Query("SELECT manga.* FROM favourites LEFT JOIN manga ON manga.manga_id = favourites.manga_id WHERE favourites.deleted_at = 0 AND (manga.title LIKE :query OR manga.alt_title LIKE :query) LIMIT :limit")
	abstract suspend fun searchByTitle(query: String, limit: Int): List<MangaWithTags>

	/**
	 * Free-text match over everything that identifies an entry on the Favourites screen: its title, the
	 * source it came from, and the category (list) it is filed under.
	 */
	@Transaction
	@Query(
		"SELECT manga.* FROM favourites LEFT JOIN manga ON manga.manga_id = favourites.manga_id " +
			"WHERE favourites.deleted_at = 0 AND (" +
			"manga.title LIKE :query OR manga.alt_title LIKE :query OR manga.source LIKE :query " +
			"OR EXISTS(SELECT 1 FROM favourite_categories c WHERE c.category_id = favourites.category_id " +
			"AND c.deleted_at = 0 AND c.title LIKE :query)" +
			") GROUP BY favourites.manga_id ORDER BY favourites.created_at DESC LIMIT :limit",
	)
	abstract suspend fun filter(query: String, limit: Int): List<MangaWithTags>

	@Transaction
	@Query("SELECT manga.* FROM favourites LEFT JOIN manga ON manga.manga_id = favourites.manga_id WHERE favourites.deleted_at = 0 AND (manga.author LIKE :query) LIMIT :limit")
	abstract suspend fun searchByAuthor(query: String, limit: Int): List<MangaWithTags>

	@Transaction
	@Query("SELECT manga.* FROM favourites LEFT JOIN manga ON manga.manga_id = favourites.manga_id WHERE favourites.deleted_at = 0 AND EXISTS(SELECT 1 FROM tags LEFT JOIN manga_tags ON manga_tags.tag_id = tags.tag_id WHERE manga_tags.manga_id = manga.manga_id AND tags.title LIKE :query) LIMIT :limit")
	abstract suspend fun searchByTag(query: String, limit: Int): List<MangaWithTags>

	fun observeAll(
		order: ListSortOrder,
		filterOptions: Set<ListFilterOption>,
		limit: Int,
		searchQuery: String = "",
	): Flow<List<FavouriteManga>> = observeAll(0L, order, filterOptions, limit, searchQuery)

	@Transaction
	@Query("SELECT * FROM favourites WHERE deleted_at = 0 ORDER BY created_at DESC LIMIT :limit OFFSET :offset")
	abstract suspend fun findAllRaw(offset: Int, limit: Int): List<FavouriteManga>

	@Query("SELECT DISTINCT manga_id FROM favourites WHERE deleted_at = 0 AND category_id IN (SELECT category_id FROM favourite_categories WHERE track = 1 AND deleted_at = 0)")
	abstract suspend fun findIdsWithTrack(): LongArray

	@Transaction
	@Query(
		"SELECT * FROM favourites WHERE category_id = :categoryId AND deleted_at = 0 " +
			"GROUP BY manga_id ORDER BY created_at DESC",
	)
	abstract suspend fun findAll(categoryId: Long): List<FavouriteManga>

	fun observeAll(
		categoryId: Long,
		order: ListSortOrder,
		filterOptions: Set<ListFilterOption>,
		limit: Int,
		searchQuery: String = "",
	): Flow<List<FavouriteManga>> = observeAllImpl(
		MangaQueryBuilder(TABLE_FAVOURITES, this)
			.join("LEFT JOIN manga ON favourites.manga_id = manga.manga_id")
			.where("deleted_at = 0")
			.let { if (searchQuery.isEmpty()) it else it.where(searchCondition(searchQuery)) }
			.where(
				when (categoryId) {
					0L -> "favourites.category_id IN (SELECT category_id FROM favourite_categories WHERE show_in_lib = 1)"
					-4L -> "EXISTS(SELECT 1 FROM scrobblings WHERE scrobblings.manga_id = favourites.manga_id)"
					else -> "category_id = $categoryId"
				},
			)
			.filters(filterOptions)
			.groupBy("favourites.manga_id")
			.orderBy(getOrderBy(order))
			.limit(limit)
			.build(),
	)

	suspend fun findCovers(categoryId: Long, order: ListSortOrder): List<Cover> {
		val orderBy = getOrderBy(order)

		@Language("RoomSql")
		val query = SimpleSQLiteQuery(
			"SELECT manga.cover_url AS url, manga.source AS source FROM favourites " +
				"LEFT JOIN manga ON favourites.manga_id = manga.manga_id " +
				"WHERE favourites.category_id = ? AND deleted_at = 0 GROUP BY favourites.manga_id ORDER BY $orderBy",
			arrayOf<Any>(categoryId),
		)
		return findCoversImpl(query)
	}

	suspend fun findCovers(order: ListSortOrder, limit: Int): List<Cover> {
		val orderBy = getOrderBy(order)

		@Language("RoomSql")
		val query = SimpleSQLiteQuery(
			"SELECT manga.cover_url AS url, manga.source AS source FROM favourites " +
				"LEFT JOIN manga ON favourites.manga_id = manga.manga_id " +
				"WHERE deleted_at = 0 AND " +
				"favourites.category_id IN (SELECT category_id FROM favourite_categories WHERE show_in_lib = 1) " +
				"GROUP BY manga.manga_id ORDER BY $orderBy LIMIT ?",
			arrayOf<Any>(limit),
		)
		return findCoversImpl(query)
	}

	@Query("SELECT COUNT(DISTINCT manga_id) FROM favourites WHERE deleted_at = 0")
	abstract fun observeMangaCount(): Flow<Int>

	@Query("SELECT * FROM favourites")
	abstract suspend fun findAllForSync(): List<FavouriteEntity>

	@Query(
		"SELECT favourites.manga_id FROM favourites INNER JOIN favourite_categories " +
			"ON favourite_categories.category_id = favourites.category_id " +
			"WHERE favourites.deleted_at = 0 AND favourite_categories.deleted_at = 0 AND favourites.category_id IN (:categoryIds) " +
			"GROUP BY favourites.manga_id ORDER BY MIN(favourites.created_at)",
	)
	abstract suspend fun findMangaIdsInCategories(categoryIds: Collection<Long>): List<Long>

	@Query("SELECT * FROM favourites WHERE manga_id = :mangaId AND deleted_at = 0")
	abstract suspend fun findAllRaw(mangaId: Long): List<FavouriteEntity>

	@Query("SELECT DISTINCT category_id FROM favourites WHERE manga_id = :id AND deleted_at = 0")
	abstract fun observeIds(id: Long): Flow<List<Long>>

	@Query("SELECT favourite_categories.* FROM favourites LEFT JOIN favourite_categories ON favourite_categories.category_id = favourites.category_id WHERE favourites.manga_id = :mangaId AND favourites.deleted_at = 0")
	abstract fun observeCategories(mangaId: Long): Flow<List<FavouriteCategoryEntity>>

	@Query("SELECT DISTINCT category_id FROM favourites WHERE manga_id = :mangaId AND deleted_at = 0 ORDER BY favourites.created_at ASC")
	abstract suspend fun findCategoriesIds(mangaId: Long): List<Long>

	@Query("SELECT COUNT(category_id) FROM favourites WHERE manga_id = :mangaId AND deleted_at = 0")
	abstract suspend fun findCategoriesCount(mangaId: Long): Int

	@Query("SELECT DISTINCT manga_id FROM favourites WHERE manga_id IN (:mangaIds) AND deleted_at = 0")
	abstract suspend fun findFavouriteIds(mangaIds: Collection<Long>): LongArray

	@Query("SELECT manga.source FROM favourites JOIN manga ON manga.manga_id = favourites.manga_id WHERE favourites.deleted_at = 0 GROUP BY manga.source ORDER BY COUNT(*) DESC LIMIT :limit")
	abstract suspend fun findPopularSources(limit: Int): List<String>

	@Query("SELECT manga.source FROM favourites JOIN manga ON manga.manga_id = favourites.manga_id WHERE favourites.category_id = :categoryId AND favourites.deleted_at = 0 GROUP BY manga.source ORDER BY COUNT(*) DESC LIMIT :limit")
	abstract suspend fun findPopularSources(categoryId: Long, limit: Int): List<String>

	@Query(
		"""SELECT tags.title FROM tags
		LEFT JOIN manga_tags ON tags.tag_id = manga_tags.tag_id
		INNER JOIN favourites ON favourites.manga_id = manga_tags.manga_id
		WHERE favourites.deleted_at = 0
		GROUP BY tags.title
		ORDER BY COUNT(manga_tags.manga_id) DESC
		LIMIT :limit""",
	)
	abstract suspend fun findPopularTagTitles(limit: Int): List<String>

	@Query(
		"""SELECT tags.title FROM tags
		LEFT JOIN manga_tags ON tags.tag_id = manga_tags.tag_id
		INNER JOIN favourites ON favourites.manga_id = manga_tags.manga_id
		WHERE favourites.category_id = :categoryId AND favourites.deleted_at = 0
		GROUP BY tags.title
		ORDER BY COUNT(manga_tags.manga_id) DESC
		LIMIT :limit""",
	)
	abstract suspend fun findPopularTagTitles(categoryId: Long, limit: Int): List<String>

	fun dump(): Flow<FavouriteManga> = flow {
		val window = 10
		var offset = 0
		while (currentCoroutineContext().isActive) {
			val list = findAllRaw(offset, window)
			if (list.isEmpty()) {
				break
			}
			offset += window
			list.forEach { emit(it) }
		}
	}

	/** INSERT **/

	@Insert(onConflict = OnConflictStrategy.REPLACE)
	abstract suspend fun insert(favourite: FavouriteEntity)

	/** Undo only this save. An edit, a pin or a subsequent re-add supersedes the snackbar. */
	@Transaction
	open suspend fun undoQuickAdd(written: FavouriteEntity): Boolean {
		if (written !in findAllRaw(written.mangaId)) return false
		delete(written.mangaId, written.categoryId)
		return true
	}

	/** DELETE **/

	suspend fun delete(mangaId: Long) = setDeletedAt(
		mangaId = mangaId,
		deletedAt = System.currentTimeMillis(),
	)

	suspend fun delete(mangaId: Long, categoryId: Long) = setDeletedAt(
		categoryId = categoryId,
		mangaId = mangaId,
		deletedAt = System.currentTimeMillis(),
	)

	suspend fun deleteAll(categoryId: Long) = setDeletedAtAll(
		categoryId = categoryId,
		deletedAt = System.currentTimeMillis(),
	)

	@Query("SELECT * FROM favourites WHERE manga_id IN (:ids) AND deleted_at = 0 AND (:categoryId IS NULL OR category_id = :categoryId)")
	abstract suspend fun removalTargets(ids: List<Long>, categoryId: Long?): List<FavouriteEntity>

	@Query("UPDATE favourites SET deleted_at = :stamp WHERE manga_id IN (:ids) AND deleted_at = 0 AND (:categoryId IS NULL OR category_id = :categoryId)")
	abstract suspend fun removeActive(ids: List<Long>, categoryId: Long?, stamp: Long)

	@Query("""UPDATE favourites SET deleted_at = 0
		WHERE manga_id = :mangaId AND category_id = :categoryId AND deleted_at = :stamp
		AND created_at = :createdAt AND pinned = :pinned AND sort_key = :sortKey
		AND EXISTS (SELECT 1 FROM favourite_categories c WHERE c.category_id = :categoryId AND c.deleted_at = 0)""")
	abstract suspend fun undoRemoval(mangaId: Long, categoryId: Long, stamp: Long, createdAt: Long, pinned: Boolean, sortKey: Int)

	suspend fun recover(mangaId: Long) = setDeletedAt(
		mangaId = mangaId,
		deletedAt = 0L,
	)

	suspend fun recover(categoryId: Long, mangaId: Long) = setDeletedAt(
		categoryId = categoryId,
		mangaId = mangaId,
		deletedAt = 0L,
	)

	@Query("DELETE FROM favourites WHERE deleted_at != 0 AND deleted_at < :maxDeletionTime")
	abstract suspend fun gc(maxDeletionTime: Long)

	/** TOOLS **/

	@Upsert
	abstract suspend fun upsert(entity: FavouriteEntity)

	@Transaction
	@RawQuery(
		observedEntities = [
			org.koitharu.kotatsu.local.data.index.LocalMangaIndexEntity::class,
			FavouriteEntity::class,
			HistoryEntity::class,
			TrackEntity::class,
			ScrobblingEntity::class,
			ChapterEntity::class,
		],
	)
	protected abstract fun observeAllImpl(query: SupportSQLiteQuery): Flow<List<FavouriteManga>>

	@Transaction
	@RawQuery(
		observedEntities = [
			org.koitharu.kotatsu.local.data.index.LocalMangaIndexEntity::class,
			ScrobblingEntity::class,
			MangaEntity::class,
			HistoryEntity::class,
			TrackEntity::class,
			ChapterEntity::class,
		],
	)
	protected abstract fun observeTrackingImpl(query: SupportSQLiteQuery): Flow<List<MangaWithTags>>

	fun observeTracking(
		order: ListSortOrder,
		filterOptions: Set<ListFilterOption>,
		limit: Int,
		searchQuery: String = "",
	): Flow<List<MangaWithTags>> {
		val whereClauses = ArrayList<String>()
		whereClauses.add("EXISTS(SELECT 1 FROM scrobblings WHERE scrobblings.manga_id = manga.manga_id)")
		if (searchQuery.isNotEmpty()) {
			val pattern = sqlEscapeString("%$searchQuery%")
			val sourceClause = sourceCondition(searchQuery)
			whereClauses.add("(manga.title LIKE $pattern OR manga.alt_title LIKE $pattern $sourceClause)")
		}
		for (option in filterOptions) {
			val condition = getTrackingCondition(option)
			if (condition != null) {
				whereClauses.add(condition)
			}
		}
		val orderBy = getTrackingOrderBy(order) + ", manga.manga_id DESC"
		val sql = "SELECT manga.* FROM manga WHERE ${whereClauses.joinToString(" AND ")} GROUP BY manga.manga_id ORDER BY $orderBy LIMIT $limit"
		return observeTrackingImpl(SimpleSQLiteQuery(sql))
	}

	private fun getTrackingOrderBy(sortOrder: ListSortOrder): String = when (sortOrder) {
		ListSortOrder.RECENT_ACTIVITY -> recentActivityOrder(
			"IFNULL((SELECT MAX(f.created_at) FROM favourites f WHERE f.manga_id = manga.manga_id AND f.deleted_at = 0), 0)",
		)
		ListSortOrder.RATING -> "manga.rating DESC"
		ListSortOrder.PERSONAL_RATING -> "(SELECT NULLIF(rating, 0) FROM scrobblings WHERE scrobbler = 0 AND id = 0 AND manga_id = manga.manga_id) DESC"
		ListSortOrder.NEWEST -> "(SELECT MAX(id) FROM scrobblings WHERE scrobblings.manga_id = manga.manga_id) DESC, manga.title ASC"
		ListSortOrder.OLDEST -> "(SELECT MIN(id) FROM scrobblings WHERE scrobblings.manga_id = manga.manga_id) ASC, manga.title ASC"
		ListSortOrder.ALPHABETIC -> "manga.title ASC"
		ListSortOrder.ALPHABETIC_REVERSE -> "manga.title DESC"
		ListSortOrder.NEW_CHAPTERS -> "IFNULL((SELECT chapters_new FROM tracks WHERE tracks.manga_id = manga.manga_id), 0) DESC"
		ListSortOrder.PROGRESS -> "IFNULL((SELECT percent FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0) DESC"
		ListSortOrder.UNREAD -> "IFNULL((SELECT percent FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0) ASC"
		ListSortOrder.LAST_READ -> "IFNULL((SELECT updated_at FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0) DESC"
		ListSortOrder.LONG_AGO_READ -> "IFNULL((SELECT updated_at FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0) ASC"
		ListSortOrder.UPDATED -> "IFNULL((SELECT last_chapter_date FROM tracks WHERE tracks.manga_id = manga.manga_id), 0) DESC"
		ListSortOrder.TOTAL_CHAPTERS -> "MAX((SELECT COUNT(*) FROM chapters WHERE chapters.manga_id = manga.manga_id), IFNULL((SELECT chapters FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)) DESC"
		ListSortOrder.TOTAL_CHAPTERS_ASC -> "MAX((SELECT COUNT(*) FROM chapters WHERE chapters.manga_id = manga.manga_id), IFNULL((SELECT chapters FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)) ASC, manga.title ASC"
		ListSortOrder.REMAINING_CHAPTERS -> "(MAX((SELECT COUNT(*) FROM chapters WHERE chapters.manga_id = manga.manga_id), IFNULL((SELECT chapters FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)) * (1.0 - IFNULL((SELECT percent FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0.0))) DESC"
		ListSortOrder.REMAINING_CHAPTERS_ASC -> "(MAX((SELECT COUNT(*) FROM chapters WHERE chapters.manga_id = manga.manga_id), IFNULL((SELECT chapters FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)) * (1.0 - IFNULL((SELECT percent FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0.0))) ASC, manga.title ASC"
		else -> "manga.title ASC"
	}

	private fun getTrackingCondition(option: ListFilterOption): String? = when (option) {
		ListFilterOption.Macro.COMPLETED -> "EXISTS(SELECT * FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0 AND history.percent >= $PROGRESS_COMPLETED)"
		ListFilterOption.Macro.ONGOING -> "manga.state = 'ONGOING'"
		ListFilterOption.Macro.UNREAD -> "NOT EXISTS(SELECT * FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0 AND history.percent >= $PROGRESS_COMPLETED)"
		ListFilterOption.Macro.NEW_CHAPTERS -> "(SELECT chapters_new FROM tracks WHERE tracks.manga_id = manga.manga_id) > 0"
		ListFilterOption.Macro.NSFW -> "manga.nsfw = 1"
		ListFilterOption.SFW -> "manga.nsfw = 0"
		is ListFilterOption.Tag -> "EXISTS(SELECT * FROM manga_tags WHERE manga.manga_id = manga_tags.manga_id AND tag_id = ${option.tagId})"
		is ListFilterOption.TagTitle -> tagTitleCondition("manga.manga_id", option.titleText)
		ListFilterOption.Downloaded -> "EXISTS(SELECT * FROM local_index WHERE local_index.manga_id = manga.manga_id)"
		is ListFilterOption.Source -> sourceFilter(option.mangaSource.storedNames())
		is ListFilterOption.ContentType -> contentTypeCondition(option)
		is ListFilterOption.Visibility -> visibilityCondition(option)
		is ListFilterOption.TrackingStatus -> {
			val values = when (option.status) {
				ScrobblingStatus.PLANNED -> "'plan_to_read', 'planned', 'planning'"
				ScrobblingStatus.READING -> "'reading', 'current', 'watching'"
				ScrobblingStatus.RE_READING -> "'rereading', 're_reading', 'repeating', 'rewatching'"
				ScrobblingStatus.COMPLETED -> "'completed'"
				ScrobblingStatus.ON_HOLD -> "'on_hold', 'paused'"
				ScrobblingStatus.DROPPED -> "'dropped'"
			}
			"EXISTS(SELECT * FROM scrobblings WHERE scrobblings.manga_id = manga.manga_id AND LOWER(scrobblings.status) IN ($values))"
		}
		else -> null
	}

	@RawQuery
	protected abstract suspend fun findCoversImpl(query: SupportSQLiteQuery): List<Cover>

	@Query("UPDATE favourites SET deleted_at = :deletedAt WHERE manga_id = :mangaId")
	protected abstract suspend fun setDeletedAt(mangaId: Long, deletedAt: Long)

	@Query("UPDATE favourites SET deleted_at = :deletedAt WHERE manga_id = :mangaId AND category_id = :categoryId")
	protected abstract suspend fun setDeletedAt(categoryId: Long, mangaId: Long, deletedAt: Long)

	@Query("UPDATE favourites SET deleted_at = :deletedAt WHERE category_id = :categoryId AND deleted_at = 0")
	protected abstract suspend fun setDeletedAtAll(categoryId: Long, deletedAt: Long)

	@Query("UPDATE favourites SET pinned = :isPinned WHERE manga_id = :mangaId AND category_id = :categoryId AND deleted_at = 0")
	abstract suspend fun setPinned(mangaId: Long, categoryId: Long, isPinned: Boolean)

	@Query("UPDATE favourites SET pinned = :isPinned WHERE manga_id = :mangaId AND deleted_at = 0")
	abstract suspend fun setPinned(mangaId: Long, isPinned: Boolean)

	@Query("SELECT DISTINCT manga_id FROM favourites WHERE category_id = :categoryId AND pinned = 1 AND deleted_at = 0")
	abstract suspend fun findPinnedIds(categoryId: Long): List<Long>

	@Query("SELECT DISTINCT manga_id FROM favourites WHERE pinned = 1 AND deleted_at = 0")
	abstract suspend fun findAllPinnedIds(): List<Long>

	// Sort before LIMIT so a title read outside the loaded page can jump to the front.
	// The two-argument MAX compares the newest membership with the active history row.
	private fun recentActivityOrder(added: String) =
		"MAX($added, IFNULL((SELECT h.updated_at FROM history h " +
			"WHERE h.manga_id = manga.manga_id AND h.deleted_at = 0), 0)) DESC, manga.manga_id DESC"

	private fun getOrderBy(sortOrder: ListSortOrder): String = when (sortOrder) {
		ListSortOrder.RECENT_ACTIVITY -> "MAX(favourites.pinned) DESC, " + recentActivityOrder("MAX(favourites.created_at)")
		else -> "MAX(favourites.pinned) DESC, " + getStandardOrderBy(sortOrder) + ", manga.manga_id DESC"
	}

	private fun getStandardOrderBy(sortOrder: ListSortOrder) = when (sortOrder) {
		ListSortOrder.RATING -> "manga.rating DESC"
		ListSortOrder.PERSONAL_RATING -> "(SELECT NULLIF(rating, 0) FROM scrobblings WHERE scrobbler = 0 AND id = 0 AND manga_id = manga.manga_id) DESC"
		ListSortOrder.NEWEST -> "favourites.created_at DESC"
		ListSortOrder.OLDEST -> "favourites.created_at ASC"
		ListSortOrder.ALPHABETIC -> "manga.title ASC"
		ListSortOrder.ALPHABETIC_REVERSE -> "manga.title DESC"
		ListSortOrder.NEW_CHAPTERS -> "IFNULL((SELECT chapters_new FROM tracks WHERE tracks.manga_id = manga.manga_id), 0) DESC"
		ListSortOrder.PROGRESS -> "IFNULL((SELECT percent FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0) DESC"
		ListSortOrder.UNREAD -> "IFNULL((SELECT percent FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0) ASC"
		ListSortOrder.LAST_READ -> "IFNULL((SELECT updated_at FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0) DESC"
		ListSortOrder.LONG_AGO_READ -> "IFNULL((SELECT updated_at FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0) ASC"
		ListSortOrder.UPDATED -> "IFNULL((SELECT last_chapter_date FROM tracks WHERE tracks.manga_id = manga.manga_id), 0) DESC"
		ListSortOrder.TOTAL_CHAPTERS -> "MAX((SELECT COUNT(*) FROM chapters WHERE chapters.manga_id = manga.manga_id), IFNULL((SELECT chapters FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)) DESC"
		ListSortOrder.TOTAL_CHAPTERS_ASC -> "MAX((SELECT COUNT(*) FROM chapters WHERE chapters.manga_id = manga.manga_id), IFNULL((SELECT chapters FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)) ASC, manga.title ASC"
		ListSortOrder.REMAINING_CHAPTERS -> "(MAX((SELECT COUNT(*) FROM chapters WHERE chapters.manga_id = manga.manga_id), IFNULL((SELECT chapters FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)) * (1.0 - IFNULL((SELECT percent FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0.0))) DESC"
		ListSortOrder.REMAINING_CHAPTERS_ASC -> "(MAX((SELECT COUNT(*) FROM chapters WHERE chapters.manga_id = manga.manga_id), IFNULL((SELECT chapters FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0)) * (1.0 - IFNULL((SELECT percent FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0.0))) ASC, manga.title ASC"
		ListSortOrder.TRACKING_STATUS -> "CASE LOWER(IFNULL((SELECT status FROM scrobblings WHERE scrobblings.manga_id = manga.manga_id LIMIT 1), '')) WHEN 'reading' THEN 1 WHEN 'current' THEN 1 WHEN 'watching' THEN 1 WHEN 'rereading' THEN 2 WHEN 're_reading' THEN 2 WHEN 'repeating' THEN 2 WHEN 'rewatching' THEN 2 WHEN 'plan_to_read' THEN 3 WHEN 'planned' THEN 3 WHEN 'planning' THEN 3 WHEN 'on_hold' THEN 4 WHEN 'paused' THEN 4 WHEN 'completed' THEN 5 WHEN 'dropped' THEN 6 ELSE 7 END ASC, manga.title ASC"

		else -> throw IllegalArgumentException("Sort order $sortOrder is not supported")
	}

	/**
	 * Matches anything that identifies an entry on this screen: title, source, or the category it is
	 * filed under.
	 */
	/**
	 * The source part is resolved by [sourceCondition] rather than matched as text: `manga.source`
	 * stores enum names, which display titles cannot be reshaped into.
	 */
	private fun searchCondition(query: String): String {
		val pattern = sqlEscapeString("%$query%")
		val sourceClause = sourceCondition(query)
		return "(manga.title LIKE $pattern OR manga.alt_title LIKE $pattern $sourceClause" +
			"OR EXISTS(SELECT 1 FROM favourite_categories c WHERE c.category_id = favourites.category_id " +
			"AND c.deleted_at = 0 AND c.title LIKE $pattern))"
	}

	override fun getCondition(option: ListFilterOption): String? = when (option) {
		ListFilterOption.Macro.COMPLETED -> "EXISTS(SELECT * FROM history WHERE history.manga_id = favourites.manga_id AND history.deleted_at = 0 AND history.percent >= $PROGRESS_COMPLETED)"
		ListFilterOption.Macro.ONGOING -> "manga.state = 'ONGOING'"
		ListFilterOption.Macro.UNREAD -> "NOT EXISTS(SELECT * FROM history WHERE history.manga_id = favourites.manga_id AND history.deleted_at = 0 AND history.percent >= $PROGRESS_COMPLETED)"
		ListFilterOption.Macro.NEW_CHAPTERS -> "(SELECT chapters_new FROM tracks WHERE tracks.manga_id = favourites.manga_id) > 0"
		ListFilterOption.Macro.NSFW -> "manga.nsfw = 1"
		ListFilterOption.SFW -> "manga.nsfw = 0"
		is ListFilterOption.Tag -> "EXISTS(SELECT * FROM manga_tags WHERE favourites.manga_id = manga_tags.manga_id AND tag_id = ${option.tagId})"
		is ListFilterOption.TagTitle -> tagTitleCondition("favourites.manga_id", option.titleText)
		ListFilterOption.Downloaded -> "EXISTS(SELECT * FROM local_index WHERE local_index.manga_id = favourites.manga_id)"
		is ListFilterOption.Source -> sourceFilter(option.mangaSource.storedNames())
		is ListFilterOption.ContentType -> contentTypeCondition(option)
		is ListFilterOption.Visibility -> visibilityCondition(option)
		is ListFilterOption.TrackingStatus -> trackingStatusCondition(option.status)
		else -> null
	}

	private fun tagTitleCondition(mangaIdColumn: String, titleText: String): String {
		val normalized = org.koitharu.kotatsu.favourites.ui.list.LibraryGenreFilterSheet
			.normalizeGenreTitle(titleText)
			.lowercase(java.util.Locale.ROOT)
		val exact = sqlEscapeString(normalized)
		val prefixed = sqlEscapeString("%:$normalized")
		val spaced = sqlEscapeString("%: $normalized")
		return "EXISTS(SELECT * FROM manga_tags LEFT JOIN tags ON tags.tag_id = manga_tags.tag_id " +
			"WHERE $mangaIdColumn = manga_tags.manga_id AND " +
			"(LOWER(REPLACE(tags.title, '_', ' ')) = $exact OR LOWER(REPLACE(tags.title, '_', ' ')) LIKE $prefixed " +
			"OR LOWER(REPLACE(tags.title, '_', ' ')) LIKE $spaced))"
	}

	private fun trackingStatusCondition(status: ScrobblingStatus): String {
		val values = when (status) {
			ScrobblingStatus.PLANNED -> "'plan_to_read', 'planned', 'planning'"
			ScrobblingStatus.READING -> "'reading', 'current', 'watching'"
			ScrobblingStatus.RE_READING -> "'rereading', 're_reading', 'repeating', 'rewatching'"
			ScrobblingStatus.COMPLETED -> "'completed'"
			ScrobblingStatus.ON_HOLD -> "'on_hold', 'paused'"
			ScrobblingStatus.DROPPED -> "'dropped'"
		}
		return "EXISTS(SELECT * FROM scrobblings WHERE scrobblings.manga_id = favourites.manga_id AND LOWER(scrobblings.status) IN ($values))"
	}

	@RawQuery
	protected abstract suspend fun readFilterValues(query: SupportSQLiteQuery): List<String>

	@RawQuery
	protected abstract suspend fun readStatusCounts(query: SupportSQLiteQuery): List<ShelfStatusCount>

	/** Count distinct visible books before pagination. A book can have several tracker records. */
	suspend fun statusCounts(
		tracking: Boolean,
		filters: Set<ListFilterOption>,
		search: String,
	): Map<ListFilterOption, Int> {
		val base = if (tracking) {
			MangaQueryBuilder("manga", MangaQueryBuilder.ConditionCallback { getTrackingCondition(it) })
				.where("EXISTS(SELECT 1 FROM scrobblings WHERE scrobblings.manga_id = manga.manga_id)")
				.apply {
					if (search.isNotEmpty()) {
						val pattern = sqlEscapeString("%$search%")
						where("(manga.title LIKE $pattern OR manga.alt_title LIKE $pattern ${sourceCondition(search)})")
					}
				}
		} else {
			MangaQueryBuilder(TABLE_FAVOURITES, this)
				.join("JOIN manga ON favourites.manga_id = manga.manga_id")
				.where("favourites.deleted_at = 0")
				.where("favourites.category_id IN (SELECT category_id FROM favourite_categories WHERE show_in_lib = 1)")
				.apply { if (search.isNotEmpty()) where(searchCondition(search)) }
		}
		val eligible = base.filters(filters.filterNot { it is ListFilterOption.TrackingStatus ||
			it == ListFilterOption.Downloaded || it == ListFilterOption.All }).build().sql
			.replaceFirst("SELECT *", "SELECT DISTINCT manga.manga_id")
		val statuses = ScrobblingStatus.entries
		val query = buildString {
			append("WITH eligible AS (").append(eligible).append(") ")
			append("SELECT -1 AS statusIndex, COUNT(*) AS total FROM eligible")
			statuses.forEachIndexed { index, status ->
				append(" UNION ALL SELECT $index, COUNT(*) FROM eligible AS favourites WHERE ")
				append(trackingStatusCondition(status))
			}
		}
		return readStatusCounts(SimpleSQLiteQuery(query)).associate { row ->
			val status = statuses.getOrNull(row.statusIndex)
			(if (status == null) ListFilterOption.All else ListFilterOption.TrackingStatus(status)) to row.total
		}
	}

	/** Read only labels from visible books. Keep large covers and relation objects out of the sheet. */
	suspend fun filterValues(
		visibility: ListFilterOption.Visibility, hideMature: Boolean, tracking: Boolean, tags: Boolean,
	): List<String> {
		val eligible = if (tracking) "SELECT manga_id FROM scrobblings" else
			"SELECT f.manga_id FROM favourites f JOIN favourite_categories c ON c.category_id = f.category_id " +
				"WHERE f.deleted_at = 0 AND c.deleted_at = 0 AND c.show_in_lib = 1"
		val query = buildString {
			if (tags) append("SELECT DISTINCT t.title FROM manga JOIN manga_tags mt ON mt.manga_id=manga.manga_id JOIN tags t ON t.tag_id=mt.tag_id ")
			else append("SELECT DISTINCT manga.source FROM manga ")
			append("WHERE manga.manga_id IN ($eligible) AND ").append(visibilityCondition(visibility))
			if (hideMature) {
				append(" AND manga.nsfw = 0 AND COALESCE(manga.content_rating, '') <> 'ADULT'")
				val blocked = ActiveParsers.sources.asSequence().filter { it.contentType == ContentType.HENTAI }
					.flatMap { it.storedNames() }
					.distinct().joinToString { sqlEscapeString(it) }
				if (blocked.isNotEmpty()) append(" AND manga.source NOT IN ($blocked)")
			}
		}
		return readFilterValues(SimpleSQLiteQuery(query))
	}

	private fun visibilityCondition(option: ListFilterOption.Visibility): String {
		val hidden = option.visibility
		val conditions = ArrayList<String>(2)
		if (hidden.hiddenTitles.isNotEmpty()) {
			conditions += hidden.hiddenTitles.joinToString(prefix = "manga.manga_id IN (", postfix = ")")
		}
		if (hidden.hiddenTypes.isNotEmpty()) {
			val hideUnknown = LibraryType.OTHER in hidden.hiddenTypes
			val sources = ActiveParsers.sources
			fun matchingSources(includeManhwa: Boolean = false, predicate: (ParserMangaSource) -> Boolean): String {
				val matches = sources.asSequence().filter(predicate)
					.flatMap { it.storedNames() }
				return sourceFilter(if (includeManhwa) matches + LibraryType.manhwaSourceIds else matches)
			}
			fun tagged(name: String) = "EXISTS(SELECT 1 FROM manga_tags mt JOIN tags t ON t.tag_id = mt.tag_id " +
				"WHERE mt.manga_id = manga.manga_id AND t.title = '$name' COLLATE NOCASE)"
			val exceptions = matchingSources(includeManhwa = (LibraryType.MANHWA in hidden.hiddenTypes) != hideUnknown) {
				(LibraryType.forSource(it) in hidden.hiddenTypes) != hideUnknown
			}
			val bySource = if (hideUnknown) "NOT ($exceptions)" else exceptions
			val adultSources = matchingSources {
				it.contentType == ContentType.HENTAI || LibraryType.forSource(it) == LibraryType.ADULT_MANHWA
			}
			val manhwaSources = matchingSources(includeManhwa = true) { LibraryType.forSource(it) == LibraryType.MANHWA }
			val adult = "(COALESCE(manga.content_rating, CASE WHEN manga.nsfw = 1 THEN 'ADULT' ELSE '' END) = 'ADULT' OR $adultSources)"
			fun hide(type: LibraryType) = if (type in hidden.hiddenTypes) 1 else 0
			val adultManhwa = hide(LibraryType.ADULT_MANHWA)
			val manhwa = "CASE WHEN $adult THEN $adultManhwa ELSE ${hide(LibraryType.MANHWA)} END"
			conditions += "CASE WHEN ${tagged("doujinshi")} THEN ${hide(LibraryType.DOUJINSHI)} " +
				"WHEN ${tagged("adult manhwa")} THEN $adultManhwa " +
				"WHEN ${tagged("manhua")} THEN ${hide(LibraryType.MANHUA)} " +
				"WHEN ${tagged("manhwa")} THEN $manhwa " +
				"WHEN ${tagged("manga")} THEN ${hide(LibraryType.MANGA)} " +
				"WHEN ${tagged("webtoon")} THEN $manhwa " +
				"WHEN ${tagged("other")} THEN ${hide(LibraryType.OTHER)} " +
				"WHEN $adult AND ($manhwaSources) THEN $adultManhwa ELSE ($bySource) END"
		}
		val condition = if (conditions.isEmpty()) "0" else conditions.joinToString(" OR ")
		if (option.showHidden) return "($condition)"
		return buildString {
			append("NOT ($condition)")
			for (genre in option.shelfRules.excluded) {
				append(" AND NOT ").append(tagTitleCondition("manga.manga_id", genre))
			}
			option.shelfRules.range?.let { range ->
				// Match TOTAL_CHAPTERS sorting, before LIMIT and status aggregation.
				val count = "MAX((SELECT COUNT(*) FROM chapters WHERE chapters.manga_id = manga.manga_id), " +
					"IFNULL((SELECT chapters FROM history WHERE history.manga_id = manga.manga_id AND history.deleted_at = 0), 0))"
				append(" AND ").append(range.condition(count))
			}
		}
	}

	private fun sourceFilter(names: Sequence<String>): String {
		val ids = names.distinct().joinToString { sqlEscapeString(it) }
		return if (ids.isEmpty()) "0" else "manga.source IN ($ids)"
	}

	private fun contentTypeCondition(option: ListFilterOption.ContentType): String = sourceFilter(
		ActiveParsers.sources.asSequence().filter { it.contentType == option.contentType }.flatMap { it.storedNames() },
	)
}
