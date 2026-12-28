package org.koitharu.kotatsu.tracker.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import org.koitharu.kotatsu.core.db.MangaQueryBuilder
import org.koitharu.kotatsu.list.domain.ListFilterOption

@Dao
abstract class TracksDao : MangaQueryBuilder.ConditionCallback {

	// Skip standalone galleries before pagination without removing tracking data.
	@Transaction
	@Query(
		"""
		SELECT * FROM tracks
		WHERE (last_check_time = 0
			OR last_check_time <= :staleCheckTime
			OR last_chapter_date = 0
			OR last_chapter_date >= :minActivityTime
			OR EXISTS(
				SELECT 1 FROM history
				WHERE history.manga_id = tracks.manga_id
					AND history.deleted_at = 0
					AND history.updated_at >= :minActivityTime
			)
			OR EXISTS(
				SELECT 1 FROM favourites
				WHERE favourites.manga_id = tracks.manga_id
					AND favourites.deleted_at = 0
					AND favourites.created_at >= :minActivityTime
			))
			AND (NOT :skipCompleted OR manga_id NOT IN (SELECT manga_id FROM manga WHERE state = 'FINISHED'))
			AND (NOT :skipUnstarted OR manga_id IN (SELECT manga_id FROM history WHERE deleted_at = 0 AND percent > 0))
			AND (NOT :skipUnread OR IFNULL(chapters_new, 0) = 0)
			AND (NOT :skipIndividualGalleries OR manga_id NOT IN (
				SELECT manga_id FROM manga
				WHERE source = 'ny_nhentai_net_all'
					AND public_url GLOB 'https://nhentai.net/g/[0-9]*'
					AND substr(rtrim(public_url, '/'), length('https://nhentai.net/g/') + 1) NOT GLOB '*[^0-9]*'
			))
		ORDER BY last_check_time ASC,
            CASE WHEN last_check_time = 0 AND manga_id IN (
                SELECT manga_id FROM scrobblings WHERE scrobbler = 0 AND status = 'reading'
            ) THEN 0 ELSE 1 END, manga_id ASC
		LIMIT :limit OFFSET :offset
		""",
	)
	abstract suspend fun findAll(
		offset: Int,
		limit: Int,
		minActivityTime: Long,
		staleCheckTime: Long,
		skipCompleted: Boolean = false,
		skipUnstarted: Boolean = false,
		skipUnread: Boolean = false,
		skipIndividualGalleries: Boolean = false,
	): List<MangaWithTrack>

	@Transaction
	@Query("SELECT * FROM tracks WHERE last_chapter_date > 0 ORDER BY last_chapter_date DESC")
	abstract suspend fun findAllWithLastChapter(): List<TrackWithManga>

	@Transaction
	@Query("SELECT * FROM tracks ORDER BY last_check_time DESC")
	abstract fun observeAll(): Flow<List<MangaWithTrack>>

	@Query("SELECT manga_id FROM tracks")
	abstract suspend fun findAllIds(): LongArray

	@Query("SELECT manga_id FROM tracks WHERE last_result = :failed")
	abstract suspend fun findFailedIds(failed: Int): LongArray

	@Transaction
	@Query("SELECT * FROM tracks WHERE last_chapter_date BETWEEN :minChapterDate AND :maxChapterDate")
	abstract suspend fun findByLastChapterDate(minChapterDate: Long, maxChapterDate: Long): List<TrackWithManga>

	@Query("SELECT manga_id FROM tracks WHERE last_chapter_date > 0 AND last_chapter_date <= :maxChapterDate")
	abstract suspend fun findIdsWithLastChapterBefore(maxChapterDate: Long): LongArray

	@Query("SELECT * FROM tracks")
	abstract suspend fun findAllForSync(): List<TrackEntity>

	@Query("SELECT * FROM tracks WHERE manga_id = :mangaId")
	abstract suspend fun find(mangaId: Long): TrackEntity?

	@Query("SELECT IFNULL(chapters_new,0) FROM tracks WHERE manga_id = :mangaId")
	abstract suspend fun findNewChapters(mangaId: Long): Int

	@Query("SELECT manga_id AS mangaId, IFNULL(chapters_new, 0) AS chaptersNew FROM tracks WHERE manga_id IN (:mangaIds) AND chapters_new > 0")
	abstract suspend fun findNewChaptersBatch(mangaIds: Collection<Long>): List<TrackNewChapters>

	data class TrackNewChapters(
		val mangaId: Long,
		val chaptersNew: Int,
	)

	@Query("SELECT COUNT(*) FROM tracks")
	abstract suspend fun getTracksCount(): Int

	@Query("SELECT COUNT(*) FROM tracks WHERE chapters_new > 0")
	abstract fun observeUpdateMangaCount(): Flow<Int>

	@Query("SELECT IFNULL(chapters_new, 0) FROM tracks WHERE manga_id = :mangaId")
	abstract fun observeNewChapters(mangaId: Long): Flow<Int>

	@Transaction
	@Query("SELECT * FROM tracks WHERE chapters_new > 0 ORDER BY last_chapter_date DESC")
	abstract fun observeUpdatedManga(): Flow<List<MangaWithTrack>>

	fun observeUpdatedManga(
		limit: Int,
		filterOptions: Set<ListFilterOption>,
	): Flow<List<MangaWithTrack>> = observeMangaImpl(
		MangaQueryBuilder("tracks", this)
			.where("chapters_new > 0")
			.filters(filterOptions)
			.limit(limit)
			.orderBy("last_chapter_date DESC")
			.build(),
	)

	@Query("DELETE FROM tracks")
	abstract suspend fun clear()

	@Query(
		"UPDATE tracks SET chapters_new = 0, last_chapter_id = COALESCE(" +
			"(SELECT chapter_id FROM history WHERE history.manga_id = tracks.manga_id AND history.deleted_at = 0), 0)",
	)
	abstract suspend fun clearCounters()

	@Query("UPDATE tracks SET chapters_new = 0 WHERE manga_id = :mangaId")
	abstract suspend fun clearCounter(mangaId: Long)

	@Query("UPDATE tracks SET chapters_new = 0 WHERE chapters_new > 0 AND last_chapter_date > 0 AND last_chapter_date < :minChapterDate")
	abstract suspend fun clearStaleCounters(minChapterDate: Long)

	@Query("UPDATE tracks SET chapters_new = :count WHERE manga_id = :mangaId")
	abstract suspend fun setCounter(mangaId: Long, count: Int)

	@Query("DELETE FROM tracks WHERE manga_id = :mangaId")
	abstract suspend fun delete(mangaId: Long)

	@Query("DELETE FROM tracks WHERE manga_id NOT IN (SELECT manga_id FROM history WHERE history.deleted_at = 0 UNION SELECT manga_id FROM favourites WHERE favourites.deleted_at = 0 AND (:allLibrary OR category_id IN (SELECT category_id FROM favourite_categories WHERE favourite_categories.deleted_at = 0 AND track = 1)))")
	abstract suspend fun gc(allLibrary: Boolean = false)

	@Upsert
	abstract suspend fun upsert(entity: TrackEntity)

	@Transaction
	@RawQuery(observedEntities = [TrackEntity::class])
	protected abstract fun observeMangaImpl(query: SupportSQLiteQuery): Flow<List<MangaWithTrack>>

	override fun getCondition(option: ListFilterOption): String? = when (option) {
		ListFilterOption.Macro.FAVORITE -> "EXISTS(SELECT * FROM favourites WHERE favourites.manga_id = tracks.manga_id)"
		is ListFilterOption.Favorite -> "EXISTS(SELECT * FROM favourites WHERE favourites.manga_id = tracks.manga_id AND favourites.category_id = ${option.category.id})"
		is ListFilterOption.Tag -> "EXISTS(SELECT * FROM manga_tags WHERE manga_tags.manga_id = tracks.manga_id AND tag_id = ${option.tagId})"
		ListFilterOption.Macro.NSFW -> "(SELECT nsfw FROM manga WHERE manga.manga_id = tracks.manga_id) = 1"
		else -> null
	}
}
