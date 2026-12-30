package org.koitharu.kotatsu.favourites.ui.tools

import android.graphics.BitmapFactory
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import java.util.Base64
import java.util.Locale

internal data class LibraryEntry(
    val manga: MangaEntity,
    val categories: Set<Long>,
    val statuses: Set<String>,
) {
    val id get() = manga.id
    val link = manga.publicUrl.ifBlank { manga.url.takeIf { it.toHttpUrlOrNull() != null }.orEmpty() }
    private val usable = listOfNotNull(manga.coverUrl, manga.largeCoverUrl).firstOrNull(::usableCover)
    val cover = usable ?: manga.coverUrl.ifBlank { manga.largeCoverUrl.orEmpty() }
    val gallery = galleryKey(link) ?: galleryKey(manga.url, manga.source)
    val missingCover = usable == null
}

internal fun readingLabel(raw: String?): String? = when (raw?.lowercase(Locale.ROOT)) {
    "reading", "current", "watching" -> "Reading"
    "plan_to_read", "planned", "planning" -> "Plan to read"
    "completed" -> "Completed"
    "on_hold", "paused" -> "On hold"
    "rereading", "re_reading", "repeating", "rewatching" -> "Re-reading"
    "dropped" -> "Dropped"
    else -> null
}

private val galleryPath = Regex("""/g/0*([1-9]\d{0,17})(?:/[1-9]\d*)?/?""")

internal fun galleryKey(raw: String, source: String = ""): String? {
    val url = raw.toHttpUrlOrNull()
    val nh = source.lowercase() in setOf("ny_nhentai_net_all", "nhentai", "nhentai_net")
    val path = url?.encodedPath ?: if (nh) raw.substringBefore('?').substringBefore('#') else return null
    val id = galleryPath.matchEntire(path)?.groupValues?.get(1) ?: return null
    val host = url?.host?.removePrefix("www.") ?: "nhentai.net"
    return "$host · #$id"
}

internal fun duplicateGroups(entries: List<LibraryEntry>) =
    entries.distinctBy { it.id }.filter { it.gallery != null }
        .groupBy { requireNotNull(it.gallery) }.filterValues { it.size > 1 }

private fun usableCover(value: String): Boolean {
    if (value.startsWith("data:image/")) {
        // Library tools loads entries on the IO dispatcher. Probe the header without
        // allocating a bitmap or sending the embedded image to an online checker.
        val comma = value.indexOf(',')
        if (comma < 0 || !value.substring(0, comma).endsWith(";base64", ignoreCase = true)) return false
        val bytes = try {
            Base64.getDecoder().decode(value.substring(comma + 1))
        } catch (_: IllegalArgumentException) {
            return false
        }
        if (bytes.isEmpty()) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }
    if (value.startsWith("content://") || value.startsWith("file://") || value.startsWith("zip://")) return true
    val url = value.toHttpUrlOrNull() ?: return false
    val name = url.pathSegments.last().substringBeforeLast('.').lowercase()
    return name !in setOf("placeholder", "no-cover", "no_cover", "missing-cover", "no-image", "default-cover")
}

internal data class Selection(
    val sources: Set<String> = emptySet(),
    val categories: Set<Long> = emptySet(),
    val statuses: Set<String> = emptySet(),
) {
    fun includes(book: LibraryEntry) =
        (sources.isEmpty() || book.manga.source in sources) &&
            (categories.isEmpty() || book.categories.any { it in categories }) &&
            (statuses.isEmpty() || book.statuses.any { it in statuses })
}

internal enum class Field(val label: String) { LINK("Source link"), COVER("Cover URL"), TITLE("Title") }

internal fun LibraryEntry.value(field: Field) = when (field) {
    Field.LINK -> link
    Field.COVER -> cover
    Field.TITLE -> manga.title
}

internal fun LibraryEntry.displayValue(field: Field): String =
    if (field == Field.COVER && cover.startsWith("data:image/")) {
        if (missingCover) "Invalid embedded cover" else "Embedded cover"
    } else value(field)

internal fun webUrl(raw: String): HttpUrl? {
    if (raw.any { it.isWhitespace() || it == '\\' }) return null
    return raw.toHttpUrlOrNull()?.takeIf {
        it.username.isEmpty() && it.password.isEmpty() && '.' in it.host &&
            !it.host.endsWith(".local") && !it.host.endsWith(".localhost") &&
            it.port == HttpUrl.defaultPort(it.scheme)
    }
}

internal enum class Verdict { OK, BROKEN, INVALID, UNKNOWN, LIMITED, LOCAL }

internal fun verdict(code: Int) = when (code) {
    404, 410 -> Verdict.BROKEN
    429 -> Verdict.LIMITED
    401, 403, 503 -> Verdict.UNKNOWN
    in 200..299 -> Verdict.OK
    else -> Verdict.UNKNOWN
}

internal data class Change(val book: LibraryEntry, val field: Field, val next: String, val warning: String?) {
    val before get() = book.value(field)

    fun applyTo(row: MangaEntity): MangaEntity {
        check(row == book.manga && warning == null) { "This title changed. Refresh and preview again." }
        return when (field) {
            Field.TITLE -> row.copy(title = next)
            Field.COVER -> row.copy(coverUrl = next, largeCoverUrl = null)
            Field.LINK -> {
                val url = requireNotNull(webUrl(next))
                val internal = if (row.url.startsWith('/') && !row.url.startsWith("//")) {
                    url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
                } else next
                row.copy(url = internal, publicUrl = next)
            }
        }
    }
}

// Single-item edits supply the entire new value. Bulk edits always require a literal match.
internal fun previewChanges(
    books: List<LibraryEntry>, field: Field, find: String, replacement: String, single: Boolean = false,
): List<Change> {
    if (single && books.size != 1 || !single && find.isBlank()) return emptyList()
    return books.mapNotNull { book ->
        val before = book.value(field)
        if (!single && !before.contains(find)) return@mapNotNull null
        val next = (if (single) replacement else before.replace(find, replacement)).trim()
        if (next == before) return@mapNotNull null
        val old = webUrl(before)
        val url = webUrl(next)
        val warning = when {
            next.isBlank() -> "Cannot be blank"
            field == Field.TITLE -> null
            book.manga.source == "LOCAL" -> "Local file · skipped"
            url == null -> "Invalid web address"
            field == Field.COVER -> null
            old != null && old.host.removePrefix("www.") != url.host.removePrefix("www.") ->
                "Different source · use source migration"
            book.gallery != null && galleryKey(next) != book.gallery -> "Gallery ID would change"
            else -> null
        }
        Change(book, field, next, warning)
    }
}
