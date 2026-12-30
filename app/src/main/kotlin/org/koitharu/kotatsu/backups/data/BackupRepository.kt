package org.koitharu.kotatsu.backups.data

import androidx.collection.ArrayMap
import androidx.room.withTransaction
import org.koitharu.kotatsu.core.db.ReadingDates
import kotlinx.coroutines.flow.flow
import dagger.Reusable
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.serializer
import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.backups.data.model.BackupIndex
import org.koitharu.kotatsu.backups.data.model.BookmarkBackup
import org.koitharu.kotatsu.backups.data.model.CategoryBackup
import org.koitharu.kotatsu.backups.data.model.FavouriteBackup
import org.koitharu.kotatsu.backups.data.model.DismissedBackup
import org.koitharu.kotatsu.backups.data.model.HiddenImageBackup
import org.koitharu.kotatsu.backups.data.model.HistoryBackup
import org.koitharu.kotatsu.backups.data.model.MangaBackup
import org.koitharu.kotatsu.backups.data.model.ScrobblingBackup
import org.koitharu.kotatsu.backups.data.model.SourceBackup
import org.koitharu.kotatsu.backups.data.model.StatisticBackup
import org.koitharu.kotatsu.backups.domain.BackupSection
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.CompositeResult
import org.koitharu.kotatsu.core.util.progress.Progress
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.filter.data.PersistableFilter
import org.koitharu.kotatsu.filter.data.SavedFiltersRepository
import org.koitharu.kotatsu.reader.data.TapGridSettings
import org.koitharu.kotatsu.discover.data.DiscoverDismissals
import org.koitharu.kotatsu.reader.data.erase.HiddenImagesRepository
import org.koitharu.kotatsu.sourcescore.data.CommunitySettings
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject

@Reusable
class BackupRepository @Inject constructor(
    private val database: MangaDatabase,
    private val settings: AppSettings,
    private val tapGridSettings: TapGridSettings,
    private val mangaSourcesRepository: MangaSourcesRepository,
    private val savedFiltersRepository: SavedFiltersRepository,
    /**
     * Nullable so [org.koitharu.kotatsu.backups.domain.AppBackupAgent] can keep constructing this by
     * hand: a backup agent runs in its own process with no Hilt graph. Dagger ignores the default and
     * injects the real instance; the agent simply omits the identity section.
     */
    private val communitySettings: CommunitySettings? = null,
    /** Nullable for the same reason: a backup agent's has no Hilt graph, and writes an empty section. */
    private val hiddenImages: HiddenImagesRepository? = null,
    /** Nullable for the same reason: a backup agent writes an empty section and restores nothing. */
    private val dismissals: DiscoverDismissals? = null,
) {

    private companion object {
        const val KEY_IDENTITY_SECRET = "secret"
        const val KEY_IDENTITY_NICKNAME = "nickname"
    }

    private val json = Json {
        allowSpecialFloatingPointValues = true
        coerceInputValues = true
        encodeDefaults = true
        ignoreUnknownKeys = true
        useAlternativeNames = false
    }

    /** A normal restore archive, with no settings, credentials or unselected titles. */
    suspend fun exportLibrary(output: ZipOutputStream, ids: Set<Long>, categories: Set<Long>) {
        require(ids.isNotEmpty())
        val favourites = database.getFavouritesDao().dump().filter {
            it.manga.id in ids && (categories.isEmpty() || it.favourite.categoryId in categories)
        }.map { FavouriteBackup(it) }.toList()
        check(favourites.map { it.mangaId }.toSet() == ids) { "Library changed. Refresh before exporting." }
        val used = favourites.mapTo(hashSetOf()) { it.categoryId }
        val groups = database.getFavouriteCategoriesDao().findAll().filter { it.categoryId.toLong() in used }
        check(groups.size == used.size) { "Category changed. Refresh before exporting." }
        output.writeJsonArray(BackupSection.INDEX, flowOf(BackupIndex()), serializer())
        output.writeJsonArray(BackupSection.CATEGORIES, groups.asFlow().map { CategoryBackup(it) }, serializer())
        output.writeJsonArray(BackupSection.FAVOURITES, favourites.asFlow(), serializer())
        output.writeJsonArray(BackupSection.HISTORY, database.getHistoryDao().dump()
            .filter { it.manga.id in ids }.map { HistoryBackup(it) }, serializer())
        output.writeJsonArray(BackupSection.BOOKMARKS, database.getBookmarksDao().dump()
            .filter { it.first.manga.id in ids }.map { BookmarkBackup(it.first, it.second) }, serializer())
        output.writeJsonArray(BackupSection.SCROBBLING, trackingRows(ids), serializer())
    }

    suspend fun createBackup(
        output: ZipOutputStream,
        progress: FlowCollector<Progress>?,
    ) {
        progress?.emit(Progress.INDETERMINATE)
        var commonProgress = Progress(0, BackupSection.entries.size)
        val exportedHistoryIds = hashSetOf<Long>()
        for (section in BackupSection.entries) {
            when (section) {
                BackupSection.INDEX -> output.writeJsonArray(
                    section = BackupSection.INDEX,
                    data = flowOf(BackupIndex()),
                    serializer = serializer(),
                )

                BackupSection.HISTORY -> output.writeJsonArray(
                    section = BackupSection.HISTORY,
                    data = database.getHistoryDao().dump().map {
                        exportedHistoryIds.add(it.manga.id)
                        HistoryBackup(it)
                    },
                    serializer = serializer(),
                )

                BackupSection.CATEGORIES -> output.writeJsonArray(
                    section = BackupSection.CATEGORIES,
                    data = database.getFavouriteCategoriesDao().findAll().asFlow().map { CategoryBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.FAVOURITES -> output.writeJsonArray(
                    section = BackupSection.FAVOURITES,
                    data = database.getFavouritesDao().dump().map { FavouriteBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.SETTINGS -> output.writeString(
                    section = BackupSection.SETTINGS,
                    data = dumpSettings(),
                )

                BackupSection.IDENTITY -> output.writeString(
                    section = BackupSection.IDENTITY,
                    data = dumpIdentity(),
                )

                BackupSection.SETTINGS_READER_GRID -> output.writeString(
                    section = BackupSection.SETTINGS_READER_GRID,
                    data = dumpReaderGridSettings(),
                )

                BackupSection.BOOKMARKS -> output.writeJsonArray(
                    section = BackupSection.BOOKMARKS,
                    data = database.getBookmarksDao().dump().map { BookmarkBackup(it.first, it.second) },
                    serializer = serializer(),
                )

                BackupSection.SOURCES -> output.writeJsonArray(
                    section = BackupSection.SOURCES,
                    data = database.getSourcesDao().dumpEnabled().map { SourceBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.SCROBBLING -> output.writeJsonArray(
                    section = BackupSection.SCROBBLING,
                    data = trackingRows(null),
                    serializer = serializer(),
                )

                BackupSection.STATS -> output.writeJsonArray(
                    section = BackupSection.STATS,
                    // A soft-deleted history row can still have sessions. Only export
                    // sessions whose parent actually made it into this archive.
                    data = database.getStatsDao().dumpEnabled()
                        .filter { it.mangaId in exportedHistoryIds }.map { StatisticBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.HIDDEN_IMAGES -> output.writeJsonArray(
                    section = BackupSection.HIDDEN_IMAGES,
                    data = hiddenImages?.dump().orEmpty().asFlow().map { HiddenImageBackup(it) },
                    serializer = serializer(),
                )

                BackupSection.DISMISSED -> output.writeJsonArray(
                    section = BackupSection.DISMISSED,
                    data = dismissals?.get()?.entries.orEmpty().entries.asFlow().map { DismissedBackup.of(it.key, it.value) },
                    serializer = serializer(),
                )

                BackupSection.SAVED_FILTERS -> {
                    val sources = mangaSourcesRepository.getEnabledSources()
                    val filters = sources.flatMap { source ->
                        savedFiltersRepository.getAll(source)
                    }
                    output.writeJsonArray(
                        section = BackupSection.SAVED_FILTERS,
                        data = filters.asFlow(),
                        serializer = serializer(),
                    )
                }
            }
            progress?.emit(commonProgress)
            commonProgress++
        }
        progress?.emit(commonProgress)
    }

    // Reopen only the private, digest-checked copy. Keep preferences and independent
    // stores outside the Room writer, regardless of the order of entries in the ZIP.
    internal suspend fun restoreVerified(
        file: File,
        sections: Set<BackupSection>,
        progress: FlowCollector<Progress>,
        protectHistory: Boolean = true,
        onKept: () -> Unit = {},
        onSection: (BackupSection, CompositeResult) -> Unit,
    ): CompositeResult {
        val (room, separate) = sections.partition { it.inMainDatabase }
        val categoryIds = hashMapOf<Long, Long>()
        var result = CompositeResult.EMPTY
        var completed = 0
        for (pass in listOf(room, separate)) {
            if (pass.isEmpty()) continue
            currentCoroutineContext().ensureActive()
            ZipFile(file).use { archive ->
                val update = FlowCollector<Progress> { step ->
                    if (!step.isIndeterminate) progress.emit(Progress(completed + step.progress, sections.size))
                }
                // Repacked backups need not store history/categories before their children.
                val entries = archive.entries().asSequence().mapNotNull { entry ->
                    BackupSection.of(entry)?.let { it to entry }
                }.toMap()
                result += restoreSections(pass.toSet(), update, onSection, categoryIds, protectHistory, onKept) { consume ->
                    for (section in pass.sortedBy { it.prerequisite != null }) {
                        currentCoroutineContext().ensureActive()
                        archive.getInputStream(entries.getValue(section)).buffered().use { consume(section, it) }
                    }
                }
            }
            completed += pass.size
        }
        return result
    }

    suspend fun restoreBackup(
        input: ZipInputStream,
        sections: Set<BackupSection>,
        progress: FlowCollector<Progress>?,
        onSection: (BackupSection, CompositeResult) -> Unit = { _, _ -> },
    ): CompositeResult = restoreSections(sections, progress, onSection, hashMapOf()) { consume ->
        // The platform backup agent streams archives in the original export order.
        while (true) {
            currentCoroutineContext().ensureActive()
            val entry = input.nextEntry ?: break
            val section = BackupSection.of(entry)
            if (section != null && section in sections) consume(section, input)
            input.closeEntry()
        }
    }

    private suspend fun restoreSections(
        sections: Set<BackupSection>,
        progress: FlowCollector<Progress>?,
        onSection: (BackupSection, CompositeResult) -> Unit,
        categoryIds: MutableMap<Long, Long>,
        protectHistory: Boolean = false,
        onKept: () -> Unit = {},
        read: suspend (suspend (BackupSection, InputStream) -> Unit) -> Unit,
    ): CompositeResult {
        progress?.emit(Progress.INDETERMINATE)
        val pending = linkedMapOf<BackupSection, CompositeResult>()
        val restoredHistoryIds = hashSetOf<Long>()
        var result = CompositeResult.EMPTY
        suspend fun readEntries() {
            var completed = 0
            read { section, input ->
                currentCoroutineContext().ensureActive()
                val sectionResult = when (section) {
                    BackupSection.INDEX -> CompositeResult.EMPTY // useless in our case
                    BackupSection.HISTORY -> input.readJsonArray<HistoryBackup>(serializer()).restoreToDb {
                        // Recheck under the Room write lock. Reading may have continued since preview.
                        val local = if (protectHistory) getHistoryDao().findIncludingDeleted(it.mangaId) else null
                        if (local.keepPosition(it)) {
                            onKept()
                            if (local?.deletedAt == 0L) restoredHistoryIds.add(it.mangaId)
                        } else {
                            upsertManga(it.manga)
                            getHistoryDao().upsert(it.toEntity())
                            restoredHistoryIds.add(it.mangaId)
                        }
                    }

                    BackupSection.CATEGORIES -> input.readJsonArray<CategoryBackup>(serializer())
                        .restoreCategories(categoryIds)

                    BackupSection.FAVOURITES -> {
                        val context = currentCoroutineContext()
                        input.readJsonArray<FavouriteBackup>(serializer()).filter {
                            context.ensureActive()
                            it.categoryId in categoryIds
                        }.restoreToDb {
                            upsertManga(it.manga)
                            getFavouritesDao().upsert(it.toEntity().copy(categoryId = categoryIds.getValue(it.categoryId)))
                        }
                    }

                    BackupSection.SETTINGS -> input.readMap().toMutableMap().let { values ->
                        val key = AppSettings.KEY_DEFAULT_FAVOURITE_CATEGORY
                        val oldId = values[key]?.toString()?.toLongOrNull()
                        if (oldId != null && oldId != 0L) {
                            values[key] = categoryIds[oldId] ?: settings.defaultFavouriteCategoryId
                        }
                        settings.upsertAll(values)
                        CompositeResult.success()
                    }

                    BackupSection.IDENTITY -> input.readMap().let {
                        if ((it[KEY_IDENTITY_SECRET] as? String).isNullOrBlank()) CompositeResult.EMPTY
                        else {
                            restoreIdentity(it)
                            CompositeResult.success()
                        }
                    }

                    BackupSection.SETTINGS_READER_GRID -> input.readMap().let {
                        tapGridSettings.upsertAll(it)
                        CompositeResult.success()
                    }

                    BackupSection.BOOKMARKS -> input.readJsonArray<BookmarkBackup>(serializer()).restoreToDb {
                        upsertManga(it.manga)
                        getBookmarksDao().upsert(it.bookmarks.map { b -> b.toEntity() })
                    }

                    BackupSection.SOURCES -> input.readJsonArray<SourceBackup>(serializer()).restoreToDb {
                        getSourcesDao().upsert(it.toEntity())
                    }

                    BackupSection.SCROBBLING -> input.readJsonArray<ScrobblingBackup>(serializer()).restoreToDb {
                        if (!it.datesOnly) getScrobblingDao().upsert(it.toEntity())
                        it.dates()?.let { dates -> getScrobblingDao().saveDates(dates) }
                    }

                    BackupSection.STATS -> {
                        // Legacy archives can include sessions for omitted history. Count only
                        // writes so the restore report shows a partial result for skipped rows.
                        val context = currentCoroutineContext()
                        input.readJsonArray<StatisticBackup>(serializer()).filter {
                            context.ensureActive()
                            it.mangaId in restoredHistoryIds
                        }.restoreToDb {
                            // Old archives have no chapter count. Merge those sessions
                            // without replacing a known local count with zero.
                            if (it.chapters == null) getStatsDao().saveSessionProgress(it.toEntity())
                            else getStatsDao().upsert(it.toEntity())
                        }
                    }

                    BackupSection.SAVED_FILTERS -> input.readJsonArray<PersistableFilter>(serializer())
                        .restoreIndependent(section, onSection) {
                            savedFiltersRepository.save(it)
                        }

                    BackupSection.HIDDEN_IMAGES -> input.readJsonArray<HiddenImageBackup>(serializer())
                        .restoreIndependent(section, onSection) {
                            checkNotNull(hiddenImages).restore(it.toEntity())
                        }

                    // Merged with what is here: a pass already on this device is kept as it is
                    BackupSection.DISMISSED -> {
                        val context = currentCoroutineContext()
                        var merged = CompositeResult.EMPTY
                        val entries = input.readJsonArray<DismissedBackup>(serializer()).map {
                            context.ensureActive()
                            merged += CompositeResult.success()
                            it.key to it.entry
                        }.toList()
                        context.ensureActive()
                        if (entries.isNotEmpty()) checkNotNull(dismissals).store.restore(entries)
                        merged
                    }

                }
                result += sectionResult
                when {
                    section.inMainDatabase -> pending[section] = sectionResult
                    section in independentRecords -> Unit // already reported after each durable write
                    else -> onSection(section, sectionResult)
                }
                progress?.emit(Progress(++completed, sections.size))
            }
        }

        if (sections.any { it.inMainDatabase }) {
            // Room changes dispatchers. Cancellation on the return dispatch must not
            // hide a committed transaction. Keep the transaction body cancellable.
            val caller = currentCoroutineContext().job
            withContext(NonCancellable) {
                database.withTransaction {
                    withContext(caller) {
                        readEntries()
                        currentCoroutineContext().ensureActive()
                    }
                    caller.ensureActive()
                }
                pending.forEach { (section, outcome) -> onSection(section, outcome) }
            }
        } else {
            readEntries()
        }
        currentCoroutineContext().ensureActive()
        return result
    }

    private suspend fun <T> ZipOutputStream.writeJsonArray(
        section: BackupSection,
        data: Flow<T>,
        serializer: SerializationStrategy<T>,
    ) {
        data.onStart {
            putNextEntry(ZipEntry(section.entryName))
            write("[")
        }.onCompletion { error ->
            if (error == null) {
                write("]")
            }
            closeEntry()
            flush()
        }.collectIndexed { index, value ->
            if (index > 0) {
                write(",")
            }
            json.encodeToStream(serializer, value, this)
        }
    }

    private fun <T> InputStream.readJsonArray(
        serializer: DeserializationStrategy<T>,
    ): Sequence<T> = json.decodeToSequence(this, serializer, DecodeSequenceMode.ARRAY_WRAPPED)

    private fun InputStream.readMap(): Map<String, Any?> {
        val jo = JSONArray(readString()).getJSONObject(0)
        val map = ArrayMap<String, Any?>(jo.length())
        val keys = jo.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            map[key] = jo.get(key)
        }
        return map
    }

    private fun ZipOutputStream.writeString(
        section: BackupSection,
        data: String,
    ) {
        putNextEntry(ZipEntry(section.entryName))
        try {
            write("[")
            write(data)
            write("]")
        } finally {
            closeEntry()
            flush()
        }
    }

    private fun OutputStream.write(str: String) = write(str.toByteArray())

    private fun InputStream.readString(): String = readBytes().decodeToString()

    /**
     * Only the key and the nickname. Deliberately not `registered` or `nickname_synced`: those
     * describe this install's conversation with the server, and a restored device has to introduce
     * itself again.
     */
    private fun dumpIdentity(): String {
        val json = JSONObject()
        communitySettings?.peekSecret()?.let { json.put(KEY_IDENTITY_SECRET, it) }
        communitySettings?.nickname?.let { json.put(KEY_IDENTITY_NICKNAME, it) }
        return json.toString()
    }

    private fun restoreIdentity(values: Map<String, Any?>) {
        val secret = values[KEY_IDENTITY_SECRET] as? String
        if (secret.isNullOrEmpty()) return
        val community = checkNotNull(communitySettings)
        check(community.adoptSecret(secret))
        (values[KEY_IDENTITY_NICKNAME] as? String)?.let { community.nickname = it }

        // A key in the backup is proof this person opted in already and has had a name for months.
        // Asking both questions again is the restore failing to restore: the account comes back but
        // the app behaves as though it had never met them. If the backup predates the nickname being
        // stored, the first sync takes it from the server rather than asking.
        community.isEnabled = true
        community.hasSeenOnboarding = true
    }

    // Old installs stored dates in preferences. A Room row, even a cleared one,
    // takes precedence so old dates never reappear when a log is edited.
    private fun trackingRows(ids: Set<Long>?): Flow<ScrobblingBackup> = flow {
        val dao = database.getScrobblingDao()
        val dates = dao.allDates().associateByTo(mutableMapOf()) { it.mangaId }
        val prefs = settings.getAllValues()
        for (key in prefs.keys) {
            if (!key.startsWith("tomeki_started_") && !key.startsWith("tomeki_finished_")) continue
            val id = key.substringAfterLast('_').toLongOrNull() ?: continue
            dates.putIfAbsent(id, ReadingDates(id, prefs["tomeki_started_$id"] as? String,
                prefs["tomeki_finished_$id"] as? String))
        }
        dao.dumpEnabled().collect { row ->
            if (ids == null || row.mangaId in ids) {
                val log = if (row.scrobbler == 0 && row.id == 0) dates.remove(row.mangaId) else null
                emit(ScrobblingBackup(row, log))
            }
        }
        for ((id, log) in dates) {
            if ((ids == null || id in ids) && (log.started != null || log.finished != null)) {
                emit(ScrobblingBackup(0, 0, id, id, null, 0, null, 0f, log.started, log.finished, true))
            }
        }
    }

    private suspend fun dumpSettings(): String {
        val map = settings.getAllValues().toMutableMap()
        for (log in database.getScrobblingDao().allDates()) {
            val start = "tomeki_started_${log.mangaId}"
            val end = "tomeki_finished_${log.mangaId}"
            if (log.started != null) map[start] = log.started else map.remove(start)
            if (log.finished != null) map[end] = log.finished else map.remove(end)
        }
        map.remove(AppSettings.KEY_APP_PASSWORD)
        map.remove(AppSettings.KEY_PROXY_PASSWORD)
        map.remove(AppSettings.KEY_PROXY_LOGIN)
        map.remove(AppSettings.KEY_INCOGNITO_MODE)
        return JSONObject(map).toString()
    }

    private fun dumpReaderGridSettings(): String {
        return JSONObject(tapGridSettings.getAllValues()).toString()
    }

    private suspend fun MangaDatabase.upsertManga(manga: MangaBackup) {
        val tags = manga.tags.map { it.toEntity() }
        getTagsDao().upsert(tags)
        getMangaDao().upsert(manga.toEntity(), tags)
    }

    private suspend fun Sequence<CategoryBackup>.restoreCategories(ids: MutableMap<Long, Long>): CompositeResult {
        val dao = database.getFavouriteCategoriesDao()
        val existing = dao.findAllForSync().associateBy { it.categoryId }
        val active = existing.values.filter { it.deletedAt == 0L }.groupBy { it.title to it.createdAt }
        val claimed = hashSetOf<Int>()
        val collisions = mutableListOf<CategoryBackup>()
        val seen = hashSetOf<Int>()
        var result = CompositeResult.EMPTY
        for (row in this) {
            currentCoroutineContext().ensureActive()
            require(seen.add(row.categoryId)) { "Duplicate category ID in backup" }
            val local = existing[row.categoryId]
            if (row.categoryId == 0 || local != null && (local.deletedAt != 0L || local.title != row.title)) {
                collisions.add(row)
                continue
            }
            dao.upsert(row.toEntity(local))
            claimed.add(row.categoryId)
            ids[row.categoryId.toLong()] = row.categoryId.toLong()
            result += CompositeResult.success()
        }
        // Reserve free archive IDs first. A generated ID must never displace the
        // next category in the same backup. A repeat restore can reuse its remap.
        for (row in collisions) {
            currentCoroutineContext().ensureActive()
            val previous = active[row.title to row.createdAt]?.firstOrNull { it.categoryId !in claimed }
            val target = if (previous != null) {
                dao.upsert(row.toEntity(previous).copy(categoryId = previous.categoryId))
                previous.categoryId.toLong()
            } else {
                dao.insert(row.toEntity().copy(categoryId = 0)).also { check(it in 1L..Int.MAX_VALUE.toLong()) }
            }
            claimed.add(target.toInt())
            ids[row.categoryId.toLong()] = target
            result += CompositeResult.success()
        }
        return result
    }

    private suspend fun <T> Sequence<T>.restoreToDb(
        block: suspend MangaDatabase.(T) -> Unit,
    ): CompositeResult {
        var result = CompositeResult.EMPTY
        for (item in this) {
            currentCoroutineContext().ensureActive()
            database.block(item) // Any failed row must escape Room's transaction.
            result += CompositeResult.success()
        }
        return result
    }

    private suspend fun <T> Sequence<T>.restoreIndependent(
        section: BackupSection,
        onSection: (BackupSection, CompositeResult) -> Unit,
        block: suspend (T) -> Unit,
    ): CompositeResult {
        var result = CompositeResult.EMPTY
        for (item in this) {
            currentCoroutineContext().ensureActive()
            // These stores cannot join MangaDatabase. Finish and account for just one write.
            withContext(NonCancellable) {
                block(item)
                result += CompositeResult.success()
                onSection(section, result)
            }
        }
        return result
    }
}

private val independentRecords = setOf(
    BackupSection.HIDDEN_IMAGES, BackupSection.SAVED_FILTERS,
)

private val BackupSection.inMainDatabase: Boolean
    get() = when (this) {
        BackupSection.HISTORY, BackupSection.CATEGORIES, BackupSection.FAVOURITES,
        BackupSection.BOOKMARKS, BackupSection.SOURCES, BackupSection.SCROBBLING, BackupSection.STATS -> true
        else -> false
    }
