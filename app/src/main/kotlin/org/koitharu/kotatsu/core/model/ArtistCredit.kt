package org.koitharu.kotatsu.core.model

private val categoryCredit = Regex("""(?i)^(?:groups?|artists?)(?:\s+[0-9]+(?:[.,][0-9]+)*[km]?)?$""")
private val circleByline = Regex("""^\s*(?:\([^()]*\)\s*)?\[[^\[\]()]+\s+\(([^()\[\]]+)\)\]""")

// Prefer source credits. Only infer an artist from the explicit [Circle (Artist)] form.
internal fun galleryArtists(raw: String?, title: String): Set<String> {
	val credits = raw.orEmpty().lineSequence().map(String::trim)
		.filter { it.isNotEmpty() && !categoryCredit.matches(it) }.toSet()
	if (credits.isNotEmpty()) return credits
	val byline = circleByline.find(title)?.groupValues?.get(1)?.trim()
		?.takeIf { it.isNotEmpty() && !categoryCredit.matches(it) }
	return setOfNotNull(byline)
}
