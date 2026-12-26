package org.koitharu.kotatsu.reader.ui

import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter

// This catalog is only for history. Never offer an undownloaded page to the offline reader.
internal class OfflineProgress(val book: Manga, val branches: Map<String?, List<MangaChapter>>)

internal fun offlineProgressFor(local: Manga, cached: List<MangaChapter>?): OfflineProgress? {
    val saved = local.chapters ?: return null
    if (saved.isEmpty() || cached == null || cached.size <= saved.size) return null
    val known = cached.associateBy { it.id }
    if (known.size != cached.size || saved.any { chapter ->
            val match = known[chapter.id]
            match == null || match.branch != chapter.branch
        }) return null
    return OfflineProgress(local.copy(chapters = cached), cached.groupBy { it.branch })
}
