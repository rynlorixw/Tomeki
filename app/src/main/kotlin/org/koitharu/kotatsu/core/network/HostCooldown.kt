package org.koitharu.kotatsu.core.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Server-directed waits are shared across transports. Never retain a query, path or cookie. */
internal object HostCooldown {
	private const val DEFAULT_WAIT = 60_000L
	private val deadlines = mutableMapOf<String, Long>()

	internal fun delayMillis(header: String?, now: Long): Long {
		val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return DEFAULT_WAIT
		if (value.all { it in '0'..'9' }) {
			val seconds = value.toLongOrNull() ?: Long.MAX_VALUE
			return seconds.coerceIn(1L, (Long.MAX_VALUE - now) / 1000) * 1000
		}
		val date = runCatching {
			ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
		}.getOrNull() ?: return DEFAULT_WAIT
		return if (date > now) date - now else 1000L
	}

	@Synchronized fun record(host: String, retryAfter: String?): Long {
		val now = System.currentTimeMillis()
		val key = host.lowercase()
		val delay = delayMillis(retryAfter, now)
		if (key.isBlank()) return delay
		deadlines.entries.removeAll { it.value <= now }
		val until = maxOf(deadlines[key] ?: 0, now + delay)
		deadlines[key] = until
		return until - now
	}

	@Synchronized fun remaining(host: String): Long {
		val key = host.lowercase()
		val left = (deadlines[key] ?: return 0L) - System.currentTimeMillis()
		if (left <= 0) deadlines.remove(key)
		return left.coerceAtLeast(0)
	}

	fun checkUrl(url: String) {
		val wait = remaining(url.toHttpUrlOrNull()?.host ?: return)
		if (wait > 0) throw TooManyRequestExceptions(url, wait)
	}

	fun nativeLimit(url: String, retryAfter: String? = null) =
		TooManyRequestExceptions(url, record(url.toHttpUrlOrNull()?.host.orEmpty(), retryAfter))
}
