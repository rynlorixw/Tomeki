package org.koitharu.kotatsu.core.network

import okhttp3.Interceptor
import okhttp3.Response
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions

class RateLimitInterceptor : Interceptor {
	override fun intercept(chain: Interceptor.Chain): Response {
		val request = chain.request()
		val wait = HostCooldown.remaining(request.url.host)
		if (wait > 0) throw TooManyRequestExceptions(request.url.toString(), wait)
		val response = chain.proceed(request)
		if (response.code != 429) return response
		val url = response.request.url
		val delay = HostCooldown.record(url.host, response.header(CommonHeaders.RETRY_AFTER))
		response.close()
		throw TooManyRequestExceptions(url.toString(), delay)
	}
}
