package org.koitharu.kotatsu.history.data

import androidx.room.withTransaction
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.favourites.domain.LibraryType
import org.koitharu.kotatsu.favourites.domain.LibraryVisibility
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity

internal fun reachedSingleChapterEnd(
	incognito: Boolean?, soleChapterId: Long?, chapterId: Long, progress: Float,
) = incognito == false && soleChapterId == chapterId && progress == 1f

// An offline chapter retains the original manga ID. Use the saved source and tags,
// and never treat a partial download of a known series as a one-shot.
internal suspend fun MangaDatabase.completeSavedDoujinshi(id: Long, chapterId: Long) = withTransaction {
	if (getFavouritesDao().findAllRaw(id).isEmpty()) return@withTransaction
	val saved = getMangaDao().find(id)?.toManga() ?: return@withTransaction
	val fallback = if (saved.source.name == "ny_nhentai_net_all") LibraryType.DOUJINSHI else LibraryType.OTHER
	if (LibraryVisibility().typeOf(saved, fallback) != LibraryType.DOUJINSHI) return@withTransaction
	val known = getChaptersDao().findAll(id)
	if (known.isNotEmpty() && known.singleOrNull()?.chapterId != chapterId) return@withTransaction
	val dao = getScrobblingDao()
	val local = dao.findAll(id).firstOrNull { it.scrobbler == 0 && it.id == 0 }
	if (local == null) {
		dao.upsert(ScrobblingEntity(0, 0, id, id, "completed", 0, null, 0f))
	} else if (local.status != "completed") {
		dao.setLocalStatus(id, "completed")
	}
	Unit
}
