package org.koitharu.kotatsu.browser

import androidx.core.net.toUri
import okhttp3.HttpUrl
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaLinkResolver
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.reader.ui.ReaderState
import javax.inject.Inject

class SmartReader @Inject constructor(
    private val links: MangaLinkResolver,
    private val data: MangaDataRepository,
    private val repositories: MangaRepository.Factory,
    private val settings: AppSettings,
) {
    internal class Filtered : Exception()

    data class Target(val manga: Manga, val state: ReaderState? = null)

    suspend fun loadChapters(book: Manga): Manga {
        if (book.chapters != null) return book
        val cached = data.findMangaById(book.id, withChapters = true)
        val details = cached?.takeIf { it.chapters != null } ?: repositories.create(book.source).getDetails(book)
        return book.withMissingCoverFrom(details).copy(chapters = details.chapters)
    }

    suspend fun resolve(url: HttpUrl, automatic: Boolean): Target? {
        val gallery = BrowserRules.gallery(url)
        val parent = BrowserRules.chapterParent(url)
        val clean = url.newBuilder().fragment(null).build()
        val known = data.findMangaByChapterUrl(clean.toString())
        if (automatic && gallery == null && parent == null && known == null) return null
        val series = gallery?.url ?: parent?.toString() ?: clean.toString()
        val manga = known ?: links.resolve(series.toUri())
        if (settings.isNsfwContentDisabled && manga.isNsfw()) throw Filtered()
        if (gallery != null && gallery.page == null) return Target(manga)
        if (!automatic && parent == null && known == null && gallery == null) return Target(manga)
        val cached = data.findMangaById(manga.id, withChapters = true)
        fun match(book: Manga?) = book?.chapters?.singleOrNull {
            gallery != null || BrowserRules.matches(clean, it.url)
        }
        val chapter = match(cached) ?: match(manga)
            ?: match(repositories.create(manga.source).getDetails(manga)) ?: return null
        return Target(manga, ReaderState(chapter.id, (gallery?.page ?: 1) - 1, 0))
    }
}
