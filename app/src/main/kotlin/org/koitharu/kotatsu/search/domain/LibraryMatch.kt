package org.koitharu.kotatsu.search.domain

import java.text.Normalizer
import org.koitharu.kotatsu.favourites.ui.tools.galleryKey

private val separators = Regex("""(?<!\d)\.|\.(?!\d)|[^\p{L}\p{M}\p{N}.]+""")

internal fun searchKey(value: String): String =
	Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase().replace(separators, " ").trim()

/** Normalized fields live only for the lifetime of the visible library snapshot. */
internal class LibraryText(
	title: String,
	alternates: Iterable<String>,
	metadata: Sequence<String>,
) {
	val title = searchKey(title)
	val aliases = alternates.map(::searchKey)
	val details = metadata.joinToString(" ", transform = ::searchKey)
}

internal class LibraryMatch(query: String) {
	private val raw = query.trim()
	private val key = searchKey(raw)
	private val tokens = key.split(' ')
	private val gallery = if (raw.contains("://")) galleryKey(raw) else null
	private val number = raw.removePrefix("#").takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
		?.trimStart('0')?.takeIf { it.isNotEmpty() }
	val usesGallery = gallery != null || number != null
	val allowTypo = key.length in 4..64 && key.none(Char::isDigit)

	fun matchesGallery(candidate: String?): Boolean = when {
		gallery != null -> gallery == candidate
		number != null -> number == candidate?.substringAfterLast('#')
		else -> false
	}

	fun score(book: LibraryText): Int? = when {
		gallery != null || key.isEmpty() -> null
		book.title == key -> 1
		key in book.aliases -> 2
		book.title.startsWith(key) -> 3
		key in book.title -> 4
		tokens.all { it in book.title || it in book.details || book.aliases.any { alias -> it in alias } } -> 5
		else -> null
	}

	// One insertion, deletion, substitution or adjacent transposition. No distance matrix.
	fun near(title: String): Boolean {
		if (!allowTypo || kotlin.math.abs(title.length - key.length) > 1) return false
		val short = if (title.length <= key.length) title else key
		val long = if (title.length <= key.length) key else title
		var i = 0
		while (i < short.length && short[i] == long[i]) i++
		if (i == short.length) return true
		if (short.length != long.length) return long.regionMatches(i + 1, short, i, short.length - i)
		if (short.regionMatches(i + 1, long, i + 1, short.length - i - 1)) return true
		return i + 1 < short.length && short[i] == long[i + 1] && short[i + 1] == long[i] &&
			short.regionMatches(i + 2, long, i + 2, short.length - i - 2)
	}
}
