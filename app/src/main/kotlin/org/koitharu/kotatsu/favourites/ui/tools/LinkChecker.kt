package org.koitharu.kotatsu.favourites.ui.tools

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.ensureActive
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koitharu.kotatsu.parsers.util.await
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Anonymous requests only. Never send app cookies to a URL imported from a backup. */
internal class LinkChecker {
    private val client by lazy {
        OkHttpClient.Builder().addInterceptor(org.koitharu.kotatsu.core.network.OfflineMode).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(9, TimeUnit.SECONDS)
            .dns(object : Dns {
                override fun lookup(hostname: String) = Dns.SYSTEM.lookup(hostname).filterNot {
                    it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress ||
                        it.isSiteLocalAddress || it.isMulticastAddress ||
                        (it.address.size == 16 && (it.address[0].toInt() and 254) == 252)
                }.ifEmpty { throw UnknownHostException() }
            }).build()
    }
    private val limited = ConcurrentHashMap.newKeySet<String>()
    private val gates = ConcurrentHashMap<String, Mutex>()
    private val results = ConcurrentHashMap<String, Verdict>()

    suspend fun check(book: LibraryEntry, field: Field): Verdict {
        if (book.manga.source == "LOCAL") return Verdict.LOCAL
        if (field == Field.COVER && book.missingCover) return Verdict.INVALID
        val value = book.value(field)
        if (field == Field.COVER && value.startsWith("data:image/")) return Verdict.LOCAL
        if (value.startsWith("content:") || value.startsWith("file:") || value.startsWith("zip:")) return Verdict.LOCAL
        val url = webUrl(value) ?: return Verdict.INVALID
        return gates.computeIfAbsent(url.host.removePrefix("www.")) { Mutex() }.withLock {
            results[value]?.let { return@withLock it }
            checkOnce(url, value, field)
        }
    }

    private suspend fun checkOnce(url: HttpUrl, value: String, field: Field): Verdict {
        val result = try {
            request(url, field == Field.COVER)
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            Verdict.UNKNOWN
        }
        results[value] = result
        return result
    }

    private suspend fun request(start: HttpUrl, image: Boolean): Verdict {
        var url = start
        var useHead = true
        repeat(6) {
            if (limited.contains(url.host)) return Verdict.LIMITED
            delay(400)
            val request = Request.Builder().url(url).apply {
                if (useHead) head() else header("Range", "bytes=0-511")
            }.build()
            client.newCall(request).await().use { response ->
                when {
                    response.code == 429 -> {
                        limited += url.host
                        return Verdict.LIMITED
                    }
                    response.isRedirect -> {
                        val location = response.header("Location") ?: return Verdict.UNKNOWN
                        val target = url.resolve(location) ?: return Verdict.UNKNOWN
                        if (url.isHttps && !target.isHttps || target.host.removePrefix("www.") !=
                            start.host.removePrefix("www.") || webUrl(target.toString()) == null ||
                            target.encodedPath == "/" && start.encodedPath != "/") return Verdict.UNKNOWN
                        url = target
                    }
                    useHead && response.code in setOf(404, 405, 410, 501) -> useHead = false
                    response.isSuccessful && image &&
                        response.header("Content-Type")?.startsWith("image/", true) != true -> return Verdict.UNKNOWN
                    else -> return verdict(response.code)
                }
            }
        }
        return Verdict.UNKNOWN
    }
}
