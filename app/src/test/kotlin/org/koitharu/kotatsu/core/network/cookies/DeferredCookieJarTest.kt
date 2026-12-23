package org.koitharu.kotatsu.core.network.cookies

import androidx.core.util.Predicate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class DeferredCookieJarTest {
	private val url = "https://example.invalid/".toHttpUrl()
	private val session = Cookie.Builder().name("session").value("example").hostOnlyDomain(url.host).build()

	@Test
	fun firstConcurrentRequestsUseOneExistingStore() = runTest {
		val calls = AtomicInteger()
		val jar = DeferredCookieJar {
			calls.incrementAndGet()
			Store(listOf(session))
		}
		assertEquals(0, calls.get())
		val reads = List(12) { async(Dispatchers.Default) { jar.loadForRequest(url) } }.awaitAll()
		assertTrue(reads.all { it == listOf(session) })
		assertEquals(1, calls.get())
	}

	@Test
	fun firstOperationCanBeSavingFilteringOrClearing() = runTest {
		val other = Cookie.Builder().name("language").value("en").hostOnlyDomain(url.host).build()
		val jar = DeferredCookieJar { Store() }
		jar.saveFromResponse(url, listOf(session, other))
		jar.removeCookies(url, Predicate { it.name == session.name })
		assertEquals(listOf(other), jar.loadForRequest(url))
		val signedIn = Store(listOf(session))
		assertTrue(DeferredCookieJar { signedIn }.clear())
		assertTrue(signedIn.cookies.isEmpty())
		val remove = DeferredCookieJar { Store(listOf(session)) }
		remove.removeCookies(url, null)
		assertTrue(remove.loadForRequest(url).isEmpty())
	}

	private class Store(var cookies: List<Cookie> = emptyList()) : MutableCookieJar {
		override fun loadForRequest(url: HttpUrl) = cookies
		override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
			this.cookies = cookies
		}
		override fun removeCookies(url: HttpUrl, predicate: Predicate<Cookie>?) {
			cookies = cookies.filterNot { predicate?.test(it) ?: true }
		}
		override suspend fun clear(): Boolean {
			val present = cookies.isNotEmpty()
			cookies = emptyList()
			return present
		}
	}
}
