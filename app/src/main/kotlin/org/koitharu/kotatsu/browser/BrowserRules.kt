package org.koitharu.kotatsu.browser

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object BrowserRules {
    private val code = Regex("[1-9][0-9]{0,8}")
    private val gallery = Regex("/g/([1-9][0-9]{0,8})(?:/([1-9][0-9]{0,4}))?/?")
    private val chapter = Regex("""/(?:chapter|chap|ch|episode|ep)[-_/.\d].*""", RegexOption.IGNORE_CASE)
    private val ads = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "adnxs.com", "adform.net", "adsrvr.org", "taboola.com", "outbrain.com", "pubmatic.com",
        "rubiconproject.com", "openx.net", "criteo.com", "criteo.net", "amazon-adsystem.com",
        "exoclick.com", "exosrv.com", "juicyads.com", "trafficjunky.net", "popads.net",
        "popcash.net", "propellerads.com", "adsterra.com", "a-ads.com", "adsterra.net",
        "hilltopads.net", "adroll.com", "adcolony.com", "adskeeper.com", "mgid.com",
    )

    fun blocked(host: String): Boolean {
        var name = host.lowercase().trimEnd('.')
        while (name.isNotEmpty()) {
            if (name in ads) return true
            name = name.substringAfter('.', "")
        }
        return false
    }

    fun explicitGallery(input: String): HttpUrl? {
        val value = input.trim().removePrefix("#")
        if (!code.matches(value)) return null
        return "https://nhentai.net/g/$value/".toHttpUrlOrNull()
    }

    sealed interface Input {
        data class Page(val url: String) : Input
        data class Titles(val query: String) : Input
        data class Links(val text: String) : Input
    }

    fun classify(text: String): Input? {
        val value = text.trim()
        if (value.isEmpty() || value.length > 32768) return null
        val tokens = value.split(Regex("\\s+"))
        if (tokens.size > 1 && tokens.all { page(it) != null }) return Input.Links(value)
        address(value)?.let { return Input.Page(it.toString()) }
        if (explicitGallery(value) != null || destination(value) != null) return Input.Titles(value)
        return null
    }

    // Inputs from a page, restored tab or Android intent must already be absolute.
    fun page(value: String): HttpUrl? {
        if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) return null
        return address(value)
    }

    fun detailsCandidate(url: HttpUrl): Boolean {
        if (!url.isHttps || url.port != 443 || chapterParent(url) != null) return false
        if (url.host.removePrefix("www.") == "nhentai.net") {
            val gallery = gallery(url) ?: return false
            return gallery.page == null
        }
        val parts = url.pathSegments.filter(String::isNotEmpty)
        if (parts.size < 2) return false
        return parts[parts.lastIndex - 1].lowercase() in setOf(
            "manga", "manhwa", "manhua", "serie", "series", "title", "comic", "comics", "webtoon", "book", "read",
        ) && parts.last().lowercase() !in setOf("page", "latest", "search", "popular", "list", "filter")
    }

    fun address(input: String): HttpUrl? {
        val value = input.trim()
        if (value.length > 8192 || code.matches(value) || value.any { it.isISOControl() }) return null
        if (value.any { it.isWhitespace() || it == '\\' } || value.startsWith("//")) return null
        val authority = value.substringAfter("://").takeWhile { it !in "/?#" }
        if (authority.isEmpty() || '@' in authority || authority.endsWith(':')) return null
        val url = (if ("://" in value) value else "https://$value").toHttpUrlOrNull() ?: return null
        return url.takeIf { it.username.isEmpty() && it.password.isEmpty() && '.' in it.host && !it.host.startsWith('.') && ".." !in it.host }
    }

    fun destination(input: String): String? {
        val value = input.trim()
        if (value.isEmpty() || value.length > 2048 || explicitGallery(value) != null) return null
        address(value)?.let { return it.toString() }
        // Never turn malformed URLs, credentials or unsupported schemes into web searches.
        if (value.startsWith("/") || '\\' in value || "://" in value ||
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(value) ||
            ('@' in value && value.none(Char::isWhitespace))) return null
        return HttpUrl.Builder().scheme("https").host("duckduckgo.com")
            .addQueryParameter("q", value).build().toString()
    }

    data class Gallery(val url: String, val page: Int?)

    // Use the parsed host, never the page title, credentials, path or query.
    fun siteLabel(url: String): String? {
        val site = url.toHttpUrlOrNull() ?: return null
        val host = if (':' in site.host) "[${site.host}]" else site.host
        return if (site.port == HttpUrl.defaultPort(site.scheme)) host else "$host:${site.port}"
    }

    fun gallery(url: HttpUrl): Gallery? {
        if (!url.isHttps || url.host.removePrefix("www.") != "nhentai.net" || url.port != 443) return null
        val match = gallery.matchEntire(url.encodedPath) ?: return null
        return Gallery("https://nhentai.net/g/" + match.groupValues[1] + "/", match.groupValues[2].toIntOrNull())
    }

    fun identityUrls(url: HttpUrl): List<String> {
        val canonical = gallery(url)?.url?.toHttpUrlOrNull() ?: url.newBuilder().fragment(null).build()
        val aliases = if (gallery(url) == null) listOf(canonical) else listOf(
            canonical, canonical.newBuilder().host("www.nhentai.net").build(),
        )
        return aliases.flatMap { candidate ->
            val path = candidate.encodedPath.trimEnd('/')
            listOf(candidate.toString(), candidate.newBuilder().encodedPath(if (candidate.encodedPath.endsWith('/'))
                path.ifEmpty { "/" } else "$path/").build().toString())
        }.distinct()
    }

    fun chapterParent(url: HttpUrl): HttpUrl? {
        val match = chapter.find(url.encodedPath) ?: return null
        if (match.range.first == 0) return null
        return url.newBuilder().encodedPath(url.encodedPath.take(match.range.first + 1))
            .query(null).fragment(null).build()
    }

    fun canOpenDirectly(url: HttpUrl): Boolean =
        url.isHttps && (gallery(url) != null || chapterParent(url) != null)

    fun matches(url: HttpUrl, chapterUrl: String): Boolean {
        val other = url.resolve(chapterUrl) ?: return false
        return url.scheme == other.scheme && url.host.removePrefix("www.") == other.host.removePrefix("www.") &&
            url.port == other.port && url.encodedPath.trimEnd('/') == other.encodedPath.trimEnd('/') &&
            url.encodedQuery == other.encodedQuery
    }
}
