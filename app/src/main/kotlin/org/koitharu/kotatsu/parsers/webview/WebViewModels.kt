package org.koitharu.kotatsu.parsers.webview

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class InterceptedRequest(
	val url: String,
	val method: String = "GET",
	val headers: Map<String, String> = emptyMap(),
	val timestamp: Long = System.currentTimeMillis(),
	val body: String? = null,
) {
	fun getQueryParameter(name: String): String? = url.toHttpUrlOrNull()?.queryParameter(name)
	fun urlMatches(regex: Regex): Boolean = regex.containsMatchIn(url)
	fun urlContains(substring: String): Boolean = url.contains(substring)
}

data class InterceptionConfig(
	val timeoutMs: Long = 30000L,
	val maxRequests: Int = 100,
	val urlPattern: Regex? = null,
	val filterScript: String? = null,
	val pageScript: String? = null,
)
