package org.koitharu.kotatsu.core.network.cookies

import androidx.annotation.WorkerThread
import androidx.core.util.Predicate
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

interface MutableCookieJar : CookieJar {

	@WorkerThread
	override fun loadForRequest(url: HttpUrl): List<Cookie>

	@WorkerThread
	override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>)

	@WorkerThread
	fun removeCookies(url: HttpUrl, predicate: Predicate<Cookie>?)

	suspend fun clear(): Boolean
}

/** Creating the platform cookie store starts WebView. Local books don't need it. */
internal class DeferredCookieJar(factory: () -> MutableCookieJar) : MutableCookieJar {
	private val delegate by lazy(factory)

	override fun loadForRequest(url: HttpUrl) = delegate.loadForRequest(url)

	override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = delegate.saveFromResponse(url, cookies)

	override fun removeCookies(url: HttpUrl, predicate: Predicate<Cookie>?) = delegate.removeCookies(url, predicate)

	override suspend fun clear() = delegate.clear()
}
