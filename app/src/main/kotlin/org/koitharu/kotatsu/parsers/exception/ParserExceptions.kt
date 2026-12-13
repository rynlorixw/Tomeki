package org.koitharu.kotatsu.parsers.exception

import org.json.JSONArray
import org.jsoup.HttpStatusException
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.io.IOException
import java.time.Instant

class AuthRequiredException @JvmOverloads constructor(
	val source: MangaSource,
	cause: Throwable? = null,
) : IOException("Authorization required for ${source.name}", cause)

class ContentUnavailableException(
	message: String?,
) : RuntimeException(message)

class GraphQLException(
	errors: JSONArray,
) : IOException() {
	val messages: List<String> = buildList {
		for (i in 0 until errors.length()) {
			val obj = errors.optJSONObject(i)
			val msg = obj?.optString("message")?.takeIf { it.isNotEmpty() } ?: errors.optString(i)
			if (!msg.isNullOrEmpty()) add(msg)
		}
	}

	override val message: String
		get() = messages.joinToString("\n")
}

class NotFoundException(
	message: String,
	url: String,
) : HttpStatusException(message, 404, url)

class ParseException @JvmOverloads constructor(
	val shortMessage: String?,
	val url: String,
	cause: Throwable? = null,
) : RuntimeException(
	if (shortMessage.isNullOrEmpty()) "Failed to parse $url" else "$shortMessage ($url)",
	cause,
)

class TooManyRequestExceptions(
	val url: String,
	val retryAfter: Long,
) : IOException() {
	val retryAt: Instant? = if (retryAfter > 0L) Instant.now().plusMillis(retryAfter) else null

	fun getRetryDelay(): Long = retryAfter

	override val message: String
		get() = "Too many requests to $url"
}
