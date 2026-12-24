package org.koitharu.kotatsu.details.ui

import org.koitharu.kotatsu.core.db.ReadingDates
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.scrobbling.common.data.ScrobblingEntity

internal data class ReadingLog(val start: LocalDate? = null, val finish: LocalDate? = null, val rating: Int = 0) {
    val valid get() = rating in 0..10 && (start == null || finish == null || finish >= start)
    fun fill(other: ReadingLog): ReadingLog {
        val result = ReadingLog(start ?: other.start, finish ?: other.finish, rating.takeIf { it > 0 } ?: other.rating)
        return if (result.valid) result else this
    }
}

internal data class LogChange(val id: Long, val title: String, val before: ReadingLog, val after: ReadingLog)
internal data class ImportState(val changes: List<LogChange> = emptyList(), val busy: Boolean = false, val message: String = "")

@HiltViewModel
class ReadingLogViewModel @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val db: MangaDatabase,
) : ViewModel() {
    private val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
    private val dao = db.getScrobblingDao()
    private val revision = MutableStateFlow(0)
    private val state = MutableStateFlow(ImportState())
    internal val preview = state.asStateFlow()
    private var input: Map<Pair<String, String>, ReadingLog> = emptyMap()

    private suspend fun current(id: Long, row: ScrobblingEntity?, stored: ReadingDates?): ReadingLog = ReadingLog(
        (if (stored != null) stored.started else prefs.getString("tomeki_started_$id", null))?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        (if (stored != null) stored.finished else prefs.getString("tomeki_finished_$id", null))?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        ((row?.rating ?: 0f) * 10).roundToInt().coerceIn(0, 10),
    )

    // The lazy details list can recreate this row repeatedly. Only the visible row owns a collector.
    internal fun observe(id: Long) = combine(dao.observe(0, id), dao.observeDates(id), revision) { row, dates, _ -> current(id, row, dates) }
        .distinctUntilChanged().flowOn(Dispatchers.IO)

    private suspend fun saveChanges(changes: List<LogChange>) {
        for ((id, _, before, after) in changes) {
            val row = dao.find(0, id)
            check(current(id, row, dao.dates(id)) == before && after.valid)
            if (before.rating != after.rating) {
                val value = after.rating / 10f
                dao.upsert(row?.copy(row.status, row.comment, value)
                    ?: ScrobblingEntity(0, 0, id, id, null, 0, null, value))
            }
            dao.saveDates(ReadingDates(id, after.start?.toString(), after.finish?.toString()))
        }
    }

    internal fun save(id: Long, before: ReadingLog, after: ReadingLog, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            try {
                db.withTransaction { saveChanges(listOf(LogChange(id, "", before, after))) }
                revision.value++
                done(true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { done(false) }
        }
    }

    private fun readEntries(uri: Uri): Map<Pair<String, String>, ReadingLog> {
        val entries = context.contentResolver.openInputStream(uri)!!.bufferedReader().use {
            JSONObject(it.readText()).getJSONArray("entries")
        }
        val zone = ZoneId.systemDefault()
        fun date(ms: Long) = ms.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        return (0 until entries.length()).mapNotNull { index ->
            val item = entries.optJSONObject(index) ?: return@mapNotNull null
            val source = when (item.optString("siteId")) {
                "toongod" -> "mh_toongod_org_en"
                "toonily2" -> "mh_toonily_com_en"
                else -> return@mapNotNull null
            }
            val slug = item.optString("slug").trim('/').substringAfterLast('/').lowercase()
            if (slug.isBlank()) return@mapNotNull null
            val log = ReadingLog(date(item.optLong("startTs", 0)), date(item.optLong("endTs", 0)),
                item.optInt("score", 0).takeIf { it in 1..10 } ?: 0)
            (source to slug) to log
        }.groupBy({ it.first }, { it.second }).filterValues { it.size == 1 }.mapValues { it.value.single() }
    }

    private suspend fun matches(): List<LogChange> {
        val active = db.getFavouritesDao().activeLibraryIds().toHashSet()
        val books = input.keys.map { it.first }.distinct().flatMap { db.getMangaDao().findLibraryBySource(it) }
            .map { it.manga }.filter { it.id in active }
            .groupBy { it.source to Uri.parse(it.publicUrl).lastPathSegment.orEmpty().lowercase() }
        return input.mapNotNull { (key, log) ->
            val book = books[key]?.singleOrNull() ?: return@mapNotNull null
            val before = current(book.id, dao.find(0, book.id), dao.dates(book.id))
            val after = before.fill(log)
            if (before == after) null else LogChange(book.id, book.title, before, after)
        }
    }

    fun dismissPreview() { if (!state.value.busy) state.value = ImportState() }
    fun prepare(uri: Uri) = process {
        input = readEntries(uri)
        val changes = db.withTransaction { matches() }
        ImportState(changes, message = if (changes.isEmpty()) "No missing fields on matching ToonGod or Toonily titles." else "")
    }

    fun applyPreview() {
        val approved = state.value.changes
        if (approved.isEmpty()) return
        process {
            db.withTransaction {
                check(approved == matches())
                saveChanges(approved)
            }
            revision.value++
            ImportState(message = "Updated ${approved.size} titles.")
        }
    }

    private fun process(action: suspend () -> ImportState) {
        if (state.value.busy) return
        state.value = ImportState(busy = true)
        viewModelScope.launch(Dispatchers.IO) {
            try { state.value = action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { state.value = ImportState(message = "Could not import. Check the file and review it again.") }
        }
    }
}
