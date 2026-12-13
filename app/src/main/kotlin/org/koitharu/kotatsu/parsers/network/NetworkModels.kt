package org.koitharu.kotatsu.parsers.network

import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import java.net.HttpURLConnection

object CloudFlareHelper {
	const val PROTECTION_NOT_DETECTED: Int = 0
	const val PROTECTION_CAPTCHA: Int = 1
	const val PROTECTION_BLOCKED: Int = 2

	fun checkResponseForProtection(response: Response): Int {
		val code = response.code
		if (code != HttpURLConnection.HTTP_FORBIDDEN && code != HttpURLConnection.HTTP_UNAVAILABLE) {
			return PROTECTION_NOT_DETECTED
		}
		val server = response.header("Server").orEmpty()
		val cfMitigated = response.header("cf-mitigated").orEmpty()
		if (cfMitigated.equals("challenge", ignoreCase = true)) {
			return PROTECTION_CAPTCHA
		}
		val content = runCatching { response.peekBody(65536).string() }.getOrDefault("")
		return when {
			content.contains("cf-browser-verification") ||
				content.contains("challenges.cloudflare.com") ||
				content.contains("_cf_chl_opt") ||
				content.contains("Just a moment...") -> PROTECTION_CAPTCHA
			content.contains("Attention Required! | Cloudflare") ||
				(server.contains("cloudflare", ignoreCase = true) && code == HttpURLConnection.HTTP_FORBIDDEN) -> PROTECTION_BLOCKED
			else -> PROTECTION_NOT_DETECTED
		}
	}

	fun getClearanceCookie(cookieJar: CookieJar, url: String): String? {
		val httpUrl = url.toHttpUrlOrNull() ?: return null
		return cookieJar.loadForRequest(httpUrl).find { it.name == "cf_clearance" }?.value
	}

	fun isCloudFlareCookie(name: String): Boolean {
		return name == "cf_clearance" || name.startsWith("__cf") || name.startsWith("cf_")
	}
}

object UserAgents {
	const val CHROME_MOBILE =
		"Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Mobile Safari/537.36"
	const val FIREFOX_MOBILE =
		"Mozilla/5.0 (Android 14; Mobile; rv:138.0) Gecko/138.0 Firefox/138.0"
	const val CHROME_DESKTOP =
		"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36"
	const val FIREFOX_DESKTOP =
		"Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:138.0) Gecko/20100101 Firefox/138.0"
	const val KOTATSU = CHROME_MOBILE
}
