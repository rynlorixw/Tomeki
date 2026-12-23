package org.koitharu.kotatsu.history.data

import androidx.room.withTransaction
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toEntity
import org.koitharu.kotatsu.core.db.entity.toEntities
import org.koitharu.kotatsu.favourites.ui.tools.galleryKey
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.longHashCode

internal fun Manga.singleGalleryId(): String? {
	if (chapters.orEmpty().size > 1) return null
	val key = galleryKey(publicUrl) ?: galleryKey(url, source.name) ?: return null
	return key.takeIf { it.startsWith("nhentai.net · #") }?.substringAfterLast('#')
}

internal suspend fun MangaDatabase.finishGallery(manga: Manga): Boolean {
	val id = manga.singleGalleryId() ?: return false
	return withTransaction {
		val history = getHistoryDao()
		val prior = history.find(manga.id)
		if (prior != null && prior.chaptersCount > 1) return@withTransaction false
		if (!getMangaDao().contains(manga.id)) getMangaDao().upsert(manga.toEntity(), manga.tags.toEntities())
		val now = System.currentTimeMillis()
		val chapter = manga.chapters?.singleOrNull()?.id ?:
			(manga.source.name + ":ch:https://nhentai.net/g/$id/").longHashCode()
		history.upsert(prior?.copy(percent = 1f) ?: HistoryEntity(manga.id, now, now, chapter, 0, 0f, 1f, 0L, 1))
		true
	}
}
