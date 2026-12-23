package org.koitharu.kotatsu.core.network.cookies

import androidx.core.util.Predicate
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.core.network.NetworkModule

@RunWith(AndroidJUnit4::class)
class CookieStartupTest {
	private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
	private val url = "https://tomeki-cookie-test.invalid/".toHttpUrl()

	@Test
	fun firstUseReadsPreviouslySavedSession() {
		checkSavedCookie { NetworkModule.provideCookieJar(context) }
	}

	@Test
	fun fallbackStoreKeepsPersistentCookieAcrossInstances() {
		checkSavedCookie { DeferredCookieJar { PreferencesCookieJar(context) } }
	}

	private fun checkSavedCookie(create: () -> MutableCookieJar) {
		val name = "tomeki_fixture"
		val cookie = Cookie.Builder().hostOnlyDomain(url.host).name(name).value("sample")
			.expiresAt(System.currentTimeMillis() + 60_000).secure().build()
		val first = create()
		try {
			first.saveFromResponse(url, listOf(cookie))
			val reopened = create()
			assertTrue(reopened.loadForRequest(url).any { it.name == name && it.value == cookie.value })
		} finally {
			first.removeCookies(url, Predicate { it.name == name })
		}
	}
}
