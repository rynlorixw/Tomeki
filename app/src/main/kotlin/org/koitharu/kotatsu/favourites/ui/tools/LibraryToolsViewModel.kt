package org.koitharu.kotatsu.favourites.ui.tools

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.backups.data.BackupRepository
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.parser.CachingMangaRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.favourites.data.toManga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import java.util.zip.ZipOutputStream
import javax.inject.Inject

internal enum class Panel { HOME, FILTERS, DUPLICATES, COVERS, LINKS, BACKUP, EDIT, PREVIEW }
internal data class ReviewState(
    val books: List<LibraryEntry> = emptyList(),
    val groups: Map<Long, String> = emptyMap(),
    val sources: Map<String, String> = emptyMap(),
    val filter: Selection = Selection(),
    val panel: Panel = Panel.HOME,
    val busy: String? = null,
    val notice: String? = null,
    val scan: Field? = null,
    val links: Map<Long, Verdict> = emptyMap(),
    val covers: Map<Long, Verdict> = emptyMap(),
    val field: Field = Field.LINK,
    val single: LibraryEntry? = null,
    val changes: List<Change> = emptyList(),
    val selected: Set<Long> = emptySet(),
) {
    fun scope() = books.filter(filter::includes)
}

@HiltViewModel
internal class LibraryToolsViewModel @Inject constructor(
    private val db: MangaDatabase,
    private val settings: AppSettings,
    private val backups: BackupRepository,
    private val repositories: MangaRepository.Factory,
    @ApplicationContext context: Context,
) : ViewModel() {
    private val resolver = context.contentResolver
    private val resources = context.resources
    private val mutable = MutableStateFlow(ReviewState())
    val state = mutable.asStateFlow()
    private var scanJob: Job? = null
    // Resume a cancelled scan within this screen only. Reloading or editing resets ReviewState.
    private val interrupted = mutableSetOf<Field>()
    private var pendingBackup: Pair<Set<Long>, Set<Long>>? = null

    init { refresh() }

    private fun work(label: String, block: suspend () -> Unit): Job {
        mutable.update { it.copy(busy = label, notice = null) }
        return viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update { it.copy(notice = e.message ?: "Could not finish. Try again.") }
            } finally {
                mutable.update { it.copy(busy = null, scan = null) }
            }
        }
    }

    fun refresh() = work("Checking library…") { load() }

    private suspend fun load() {
        val visibility = settings.libraryVisibility
        val hideAdult = settings.isNsfwContentDisabled
        val library = db.withTransaction {
            val groups = db.getFavouriteCategoriesDao().findAll().associate { it.categoryId.toLong() to it.title }
            val categories = db.getFavouritesDao().activeMemberships().groupBy({ it.mangaId }, { it.categoryId })
            val tracking = db.getScrobblingDao().dumpEnabled().toList().groupBy({ it.mangaId }, { readingLabel(it.status) })
            val books = db.getFavouritesDao().findAll().mapNotNull { favourite ->
                val manga = favourite.toManga()
                if (visibility.isHidden(manga) || hideAdult && manga.isNsfw()) return@mapNotNull null
                LibraryEntry(favourite.manga, categories[manga.id].orEmpty().toSet(),
                    tracking[manga.id].orEmpty().filterNotNull().toSet().ifEmpty { setOf("No status") })
            }.sortedBy { it.manga.title.lowercase() }
            val sources = books.map { it.manga.source }.distinct().associateWith {
                (MangaSource(it) as? ParserMangaSource)?.title ?: it
            }
            val used = books.flatMapTo(hashSetOf()) { it.categories }
            ReviewState(books, groups.filterKeys { it in used }, sources)
        }
        mutable.update { library.copy(busy = it.busy) }
    }

    fun show(panel: Panel) {
        mutable.update { it.copy(panel = panel, notice = null) }
    }

    fun filter(value: Selection) {
        mutable.update { it.copy(filter = value, notice = null) }
    }

    fun prepareBackup(): Boolean {
        val s = state.value
        val ids = s.scope().mapTo(hashSetOf()) { it.id }
        if (ids.isEmpty()) return false
        pendingBackup = ids to s.filter.categories
        return true
    }

    fun export(target: Uri?) {
        val pending = pendingBackup
        pendingBackup = null
        if (target == null) return
        if (pending == null) {
            mutable.update { it.copy(notice = "Select your filters again before exporting.") }
            return
        }
        work("Creating backup…") {
            ZipOutputStream(checkNotNull(resolver.openOutputStream(target, "wt"))).use {
                backups.exportLibrary(it, pending.first, pending.second)
            }
            val count = resources.getQuantityString(R.plurals.tools_titles, pending.first.size, pending.first.size)
            mutable.update { it.copy(notice = "Backup saved · " + count) }
        }
    }

    fun scan(field: Field) {
        val books = state.value.scope()
        if (state.value.busy != null || books.isEmpty()) return
        mutable.update { it.copy(scan = field) }
        scanJob = work("Starting checks…") {
            val checker = LinkChecker()
            val previous = if (field == Field.LINK) state.value.links else state.value.covers
            val done = if (field in interrupted) previous.filterValues { it == Verdict.OK || it == Verdict.LOCAL }
                else emptyMap()
            interrupted.add(field)
            mutable.update {
                if (field == Field.LINK) it.copy(links = done) else it.copy(covers = done)
            }
            val remaining = books.filterNot { it.id in done }
            var checked = books.size - remaining.size
            val queues = remaining.groupBy { webUrl(it.value(field))?.host?.removePrefix("www.") }
                .values.mapTo(ArrayDeque()) { ArrayDeque(it) }
            while (queues.isNotEmpty()) {
                val batch = List(minOf(4, queues.size)) {
                    val queue = queues.removeFirst()
                    val book = queue.removeFirst()
                    if (queue.isNotEmpty()) queues.addLast(queue)
                    book
                }
                val results = coroutineScope {
                    batch.map { book -> async { book.id to checker.check(book, field) } }.awaitAll()
                }
                checked += batch.size
                mutable.update {
                    val count = "Checked $checked of ${books.size}"
                    if (field == Field.LINK) it.copy(links = it.links + results, busy = count)
                    else it.copy(covers = it.covers + results, busy = count)
                }
            }
            interrupted.remove(field)
            val count = resources.getQuantityString(R.plurals.tools_titles, books.size, books.size)
            mutable.update { it.copy(notice = "Finished checking " + count) }
        }
    }

    fun stopScan() { scanJob?.cancel() }

    fun edit(field: Field, book: LibraryEntry? = null) {
        mutable.update { it.copy(panel = Panel.EDIT, field = field, single = book, notice = null,
            selected = emptySet(), changes = emptyList()) }
    }

    fun preview(find: String, replacement: String) {
        val s = state.value
        val changes = previewChanges(s.single?.let { listOf(it) } ?: s.scope(), s.field, find, replacement, s.single != null)
        mutable.update { current ->
            if (changes.isEmpty()) current.copy(notice = "No matching changes")
            else current.copy(panel = Panel.PREVIEW, changes = changes, notice = null,
                selected = changes.filter { it.warning == null }.mapTo(hashSetOf()) { it.book.id })
        }
    }

    fun select(ids: Set<Long>) { mutable.update { it.copy(selected = ids) } }

    fun save() {
        val s = state.value
        if (s.panel != Panel.PREVIEW || s.busy != null || s.selected.isEmpty()) return
        val changes = s.changes.filter { it.book.id in s.selected && it.warning == null }
        work("Saving changes…") {
            db.withTransaction {
                val dao = db.getMangaDao()
                for (change in changes) {
                    val id = change.book.id
                    check(db.getFavouritesDao().findAllRaw(id).isNotEmpty()) { "The library changed. Refresh and try again." }
                    val current = checkNotNull(dao.find(id)).manga
                    val updated = change.applyTo(current)
                    check(dao.update(updated) == 1)
                    if (change.field == Field.LINK && updated.url != current.url) {
                        db.getChaptersDao().deleteAll(id)
                    }
                }
            }
            changes.map { it.book.manga.source }.distinct().forEach { source ->
                runCatching { (repositories.create(MangaSource(source)) as? CachingMangaRepository)?.invalidateCache() }
            }
            load()
            val count = resources.getQuantityString(R.plurals.tools_changes, changes.size, changes.size)
            mutable.update { it.copy(notice = "Saved " + count) }
        }
    }
}
