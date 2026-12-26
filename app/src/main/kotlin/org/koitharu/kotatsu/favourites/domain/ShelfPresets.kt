package org.koitharu.kotatsu.favourites.domain

import android.content.SharedPreferences
import java.text.Normalizer
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class ShelfPreset(
	val name: String,
	val genres: Set<String> = emptySet(),
	val type: String? = null,
	val source: String? = null,
	val group: Boolean = false,
	val status: String? = null,
	val downloaded: Boolean = false,
) {
	fun isAvailable(types: Set<String>, sources: Set<String>, statuses: Set<String>): Boolean =
		(!downloaded || (statuses.isNotEmpty() && status == null)) &&
			(type == null || type in types) && (source == null || source in sources) && (status == null || status in statuses)
}

internal fun normalizePresetName(value: String): String =
	Normalizer.normalize(value.trim(), Normalizer.Form.NFKC).lowercase()

internal fun Map<String, ShelfPreset>.nameInUse(name: String, except: String? = null): Boolean {
	val normalized = normalizePresetName(name)
	return any { (id, item) -> id != except && normalizePresetName(item.name) == normalized }
}

/** Store each preset separately so an unreadable or newer entry can never be overwritten by a sibling edit. */
internal class ShelfPresets(private val prefs: SharedPreferences, private val legacyName: String) {
	private val prefix = "named_filter/"
	private val legacy = "previous_filter"

	data class Snapshot(val items: Map<String, ShelfPreset>, val hasUnsupported: Boolean)

	suspend fun read(): Snapshot = withContext(Dispatchers.IO) {
		val items = linkedMapOf<String, ShelfPreset>()
		var unsupported = false
		if (prefs.contains("genres")) {
			items[legacy] = ShelfPreset(
				prefs.getString("previous_name", null) ?: legacyName,
				prefs.getStringSet("genres", emptySet()).orEmpty().toSet(),
				prefs.getString("type", null), prefs.getString("source", null), prefs.getBoolean("group", false),
				prefs.getString("previous_status", null), prefs.getBoolean("previous_downloaded", false),
			)
		}
		for ((key, raw) in prefs.all) {
			if (!key.startsWith(prefix)) continue
			val item = (raw as? String)?.let { runCatching { Json.decodeFromString<ShelfPreset>(it) }.getOrNull() }
			if (item == null || item.name.isBlank()) unsupported = true else items[key] = item
		}
		Snapshot(items, unsupported)
	}

	suspend fun change(id: String?, before: ShelfPreset?, after: ShelfPreset?): Snapshot = withContext(Dispatchers.IO) {
		val current = read().items
		if (id != null) check(before != null && current[id] == before)
		if (after != null) check(after.name.isNotBlank() && !current.nameInUse(after.name, id))
		val edit = prefs.edit()
		if (id == legacy) {
			if (after == null) {
				for (key in listOf("genres", "type", "source", "group", "previous_name", "previous_status", "previous_downloaded")) edit.remove(key)
			} else {
				edit.putString("previous_name", after.name).putStringSet("genres", after.genres.toSet())
					.putString("type", after.type).putString("source", after.source).putBoolean("group", after.group)
					.putString("previous_status", after.status).putBoolean("previous_downloaded", after.downloaded)
			}
		} else if (after == null) {
			edit.remove(requireNotNull(id))
		} else {
			edit.putString(id ?: prefix + UUID.randomUUID(), Json.encodeToString(after))
		}
		check(edit.commit())
		read()
	}
}
