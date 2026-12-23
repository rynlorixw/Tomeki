package org.koitharu.kotatsu.reader.domain

import org.koitharu.kotatsu.parsers.model.MangaPage

// A local I/O failure must never implicitly switch this chapter to network reading.
internal suspend fun selectChapterPages(
    downloaded: Boolean,
    local: suspend () -> List<MangaPage>,
    online: suspend () -> List<MangaPage>,
): List<MangaPage> = if (downloaded) local() else online()
