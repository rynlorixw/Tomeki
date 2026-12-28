package org.koitharu.kotatsu.search.ui.multi

/** A reader who starts interacting with results must not have a late source move their target. */
internal class ResultOrder<K> {
	private var positions: MutableMap<K, Int>? = null

	@Synchronized fun hold(keys: List<K>) {
		if (positions == null && keys.isNotEmpty()) positions = keys.withIndex().associateTo(linkedMapOf()) { it.value to it.index }
	}

	@Synchronized fun reset() { positions = null }

	@Synchronized fun <T> arrange(rows: List<T>, key: (T) -> K): List<T> {
		val held = positions ?: return rows
		for (row in rows) held.getOrPut(key(row)) { held.size }
		return rows.sortedBy { held[key(it)] }
	}
}
