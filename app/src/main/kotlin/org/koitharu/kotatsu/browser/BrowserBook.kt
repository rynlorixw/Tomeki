package org.koitharu.kotatsu.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.core.model.getPreferredBranch
import org.koitharu.kotatsu.favourites.data.FavouriteEntity
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.history.data.toMangaHistory
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.ui.ReaderState
import javax.inject.Inject

// The stored identity owns progress, title and tags. Only fill a missing thumbnail.
internal fun Manga.withMissingCoverFrom(details: Manga): Manga {
    if (!coverUrl.isNullOrBlank()) return this
    val cover = largeCoverUrl?.takeIf { it.isNotBlank() }
        ?: details.coverUrl?.takeIf { it.isNotBlank() }
        ?: details.largeCoverUrl?.takeIf { it.isNotBlank() }
        ?: return this
    return copy(coverUrl = cover, largeCoverUrl = largeCoverUrl?.takeIf { it.isNotBlank() }
        ?: details.largeCoverUrl?.takeIf { it.isNotBlank() } ?: cover)
}

internal data class BrowserBook(
    val page: String,
    val manga: Manga,
    val saved: Boolean,
    val resume: ReaderState?,
    val saving: Boolean = false,
) {
    fun readerTarget(): SmartReader.Target? {
        val state = resume ?: if (manga.chapters.isNullOrEmpty()) return null
            else ReaderState(manga, manga.getPreferredBranch(null))
        return SmartReader.Target(manga, state)
    }
}

@HiltViewModel
class BrowserBookModel @Inject constructor(
    private val db: MangaDatabase,
    private val favorites: FavouritesRepository,
    private val reader: SmartReader,
) : ViewModel() {
    private val current = MutableStateFlow<BrowserBook?>(null)
    internal val book = current.asStateFlow()
    private var watcher: Job? = null
    private var saving: Job? = null

    internal fun clear() {
        watcher?.cancel()
        current.value = null
    }

    internal class Ambiguous : Exception()

    private suspend fun identity(value: Manga): Manga {
        val dao = db.getMangaDao()
        val canonical = BrowserRules.page(value.publicUrl) ?: throw Ambiguous()
        val links = BrowserRules.identityUrls(canonical)
        val ids = dao.findBrowserIds(links)
        if (ids.size > 1) throw Ambiguous()
        val stored = dao.find(value.id)?.toManga()
        if (stored != null && ids.isNotEmpty() && value.id != ids.first()) throw Ambiguous()
        val match = stored ?: ids.firstOrNull()?.let { dao.find(it)?.toManga() } ?: return value.withMissingCoverFrom(value)
        if (match.source.name != value.source.name || match.publicUrl !in links) throw Ambiguous()
        return match.withMissingCoverFrom(value)
    }

    private suspend fun fillSavedCover(manga: Manga) {
        val cover = manga.coverUrl?.takeIf { it.isNotBlank() } ?: return
        db.getMangaDao().fillMissingBrowserCover(manga.id, manga.publicUrl, cover, manga.largeCoverUrl)
    }

    internal suspend fun present(url: String, candidate: Manga, repairSaved: Boolean = true) {
        val initial = withContext(Dispatchers.IO) {
            val manga = identity(candidate)
            val resume = db.getHistoryDao().find(manga.id)?.toMangaHistory()?.let { ReaderState(it) }
            BrowserBook(url, manga, favorites.isFavorite(manga.id), resume)
        }
        current.value = initial
        watcher?.cancel()
        watcher = viewModelScope.launch {
            favorites.observeCategoriesIds(initial.manga.id).collect { categories ->
                val saved = categories.isNotEmpty()
                current.update { if (it?.page == url) it.copy(saved = saved) else it }
                // A category dialog may have opened before the details request finished.
                if (saved && repairSaved) current.value?.takeIf { it.page == url }?.let { fillSavedCover(it.manga) }
            }
        }
        if (initial.resume == null) checkChapters(initial, repairSaved)
    }

    private suspend fun checkChapters(forBook: BrowserBook, repairSaved: Boolean) {
        val loaded = withContext(Dispatchers.IO) { reader.loadChapters(forBook.manga) }
        current.update { if (it?.page == forBook.page) it.copy(manga = loaded) else it }
        if (repairSaved && current.value?.saved == true && current.value?.page == forBook.page &&
            forBook.manga.coverUrl.isNullOrBlank()) fillSavedCover(loaded)
    }

    internal fun refreshProgress() {
        val initial = current.value ?: return
        viewModelScope.launch {
            val entry = db.getHistoryDao().find(initial.manga.id)?.toMangaHistory()
            current.update { if (it?.page == initial.page) it.copy(resume = entry?.let(::ReaderState)) else it }
        }
    }

    // Save once even if a tap races a membership change. Navigation must not redirect the write.
    internal fun save(target: BrowserBook, choose: (Manga) -> Unit, saved: (FavouriteEntity) -> Unit, failed: () -> Unit) {
        if (saving?.isActive == true || current.value != target || target.saved) return
        current.value = target.copy(saving = true)
        saving = viewModelScope.launch {
            try {
                val category = withContext(Dispatchers.IO) {
                    val id = favorites.defaultCategoryId
                    if (!favorites.isQuickAddEnabled || favorites.observeCategories().first().none { it.id == id }) {
                        return@withContext null
                    }
                    db.withTransaction {
                        val manga = identity(target.manga)
                        if (manga.id != target.manga.id) throw Ambiguous()
                        if (favorites.isFavorite(manga.id)) return@withTransaction null
                        favorites.addToCategory(id, setOf(manga))
                        db.getFavouritesDao().findAllRaw(manga.id).single { it.categoryId == id }
                    }
                }
                if (current.value?.page != target.page) return@launch
                if (category == null) {
                    if (current.value?.saved == false) choose(target.manga)
                } else {
                    current.update { it?.copy(saved = true) }
                    saved(category)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (current.value?.page == target.page) failed()
            } finally {
                current.update { if (it?.page == target.page) it.copy(saving = false) else it }
            }
        }
    }

    internal suspend fun undo(written: FavouriteEntity): Boolean = withContext(Dispatchers.IO) {
        runCatchingCancellable { db.getFavouritesDao().undoQuickAdd(written) }.getOrDefault(false)
    }
}
