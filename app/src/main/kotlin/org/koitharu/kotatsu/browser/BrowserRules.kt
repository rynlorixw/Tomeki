package org.koitharu.kotatsu.browser

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object BrowserRules {
    private val code = Regex("[1-9][0-9]{0,8}")
    private val gallery = Regex("/g/([1-9][0-9]{0,8})(?:/([1-9][0-9]{0,4}))?/?")
    private val chapter = Regex("""/(?:chapter|chap|ch|episode|ep)[-_/.\d].*""", RegexOption.IGNORE_CASE)
    private val apiPaths = setOf("api", "graphql", "wp-json", "admin-ajax.php")
    private val privateParameters = setOf("token", "access_token", "api_key", "apikey")
    private val nonPageExtensions = setOf(
        "json", "xml", "jpg", "jpeg", "png", "webp", "gif", "avif", "pdf", "cbz", "cbr", "zip", "epub",
    )
    private val ads = setOf(
        "ropsumemu.com",
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "adnxs.com", "adform.net", "adsrvr.org", "taboola.com", "outbrain.com", "pubmatic.com",
        "rubiconproject.com", "openx.net", "criteo.com", "criteo.net", "amazon-adsystem.com",
        "exoclick.com", "exosrv.com", "juicyads.com", "trafficjunky.net", "popads.net",
        "popcash.net", "propellerads.com", "adsterra.com", "a-ads.com", "adsterra.net",
        "hilltopads.net", "adroll.com", "adcolony.com", "adskeeper.com", "mgid.com",
        "googletagservices.com", "ad-delivery.net",
        "adsterra.org", "adsterratools.com", "profitablecpmrate.com", "highperformanceformat.com",
        "effectivegatecpm.com", "topcreativeformat.com", "onclicka.com",
        "onclickads.net", "popunder.net", "popads.com", "popcash.com",
        "juicyads.me", "trafficstars.com", "trafficfactory.biz", "adnium.com", "adxpansion.com",
        "exoclick.net", "exdynsrv.com", "tsyndicate.com", "tsyndicate.net", "plugrush.com",
        "clickadu.com", "adcash.com", "realsrv.com", "realsrvcdn.com", "ero-advertising.com",
        "adglare.net", "adserver.com", "adnuntius.com", "monetag.com",
        "propellerads.net", "ad-maven.com", "ad-maven.net", "aads.com", "adsco.re",
    )

    fun blocked(host: String): Boolean {
        var name = host.lowercase().trimEnd('.')
        while (name.isNotEmpty()) {
            if (name in ads) return true
            name = name.substringAfter('.', "")
        }
        return false
    }

    private val adResource = Regex(
        """(?:^|/)(?:adsbygoogle|popunder|popads|adserver|adscript|ad-banner|ad-popup|ad-overlay|popup-ad|popunder-ads|interstitial-ad|video-ads?|prebid|ads|adsbygoogle-loader|gpt-ad|ad-loader|ad-inserter|ad-rotator|popunder-script)(?:[.-]min)?(?:[.-]v?\d+(?:\.\d+){0,3})?\.m?js$|^/(?:ads|adserver|advertisements|popunder|ad-popup|interstitial-ads)/""",
        RegexOption.IGNORE_CASE,
    )

    fun blockRequest(host: String, path: String, mainFrame: Boolean): Boolean =
        blocked(host) || (!mainFrame && adResource.containsMatchIn(path))

    // Only for script-driven top-level navigations. A real link tap, an HTTP
    // redirect and a frame loading content are handled separately by WebView.
    fun unsolicitedNavigation(from: String?, to: String): Boolean {
        val current = from?.toHttpUrlOrNull() ?: return false
        val target = to.toHttpUrlOrNull() ?: return false
        if (current.host == target.host) return false
        return try {
            (current.topPrivateDomain() ?: current.host) != (target.topPrivateDomain() ?: target.host)
        } catch (_: IllegalStateException) {
            // OkHttp may lack the Android public suffix asset. Only trust direct subdomains.
            val a = current.host.removePrefix("www.")
            val b = target.host.removePrefix("www.")
            a != b && !a.endsWith(".$b") && !b.endsWith(".$a")
        }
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

    // Resolve only on submission. Numbers stay local unless the user selects a gallery.
    fun browserInput(text: String): Input? = when (val input = classify(text)) {
        is Input.Titles -> destination(input.query)?.let { Input.Page(it) } ?: input
        else -> input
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

    private val toonTopChapter = Regex("""/titles/[^/]+/(?:[a-zA-Z0-9]+-)?chapter-\d+(?:[.-]\d+)*(?:-[^/]+)?/?""")

    // ToonTop puts a chapter ID before "chapter-". Its image strip loads in the
    // original document, while standalone image requests can require a site check.
    fun usesChapterStrip(url: HttpUrl): Boolean =
        url.isHttps && url.port == 443 && url.host.removePrefix("www.") == "toontop.io" &&
            toonTopChapter.matches(url.encodedPath) && !isCommentsLink(url)

    fun chapterParent(url: HttpUrl): HttpUrl? {
        if (usesChapterStrip(url)) {
            return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/').substringBeforeLast('/'))
                .query(null).fragment(null).build()
        }
        val match = chapter.find(url.encodedPath) ?: return null
        if (match.range.first == 0) return null
        return url.newBuilder().encodedPath(url.encodedPath.take(match.range.first + 1))
            .query(null).fragment(null).build()
    }

    fun commentPage(series: String, chapter: String, openedPage: String?, publicChapter: String? = null): String? {
        val base = page(series) ?: return null
        // The gallery page hosts comments, not the individual image viewer.
        gallery(base)?.let { return it.url }
        // The reader already knows which chapter this is. Its website needn't use a /chapter-* path.
        val raw = chapterAddress(base, chapter)
        // ReaderActivity is exported. Don't trust a browser extra pointing to an unrelated origin.
        val browser = openedPage?.let(::page)?.takeIf { url ->
            val sameOrigin = url.scheme == base.scheme && url.port == base.port &&
                url.host.removePrefix("www.") == base.host.removePrefix("www.")
            sameOrigin || (raw != null && matches(url, raw.toString()) && (!base.isHttps || url.isHttps))
        }
        val url = sequenceOf(browser, publicChapter?.let { chapterAddress(base, it) }, raw)
            .filterNotNull().firstOrNull {
                val route = it.chapterRoute()
                val sameSeries = matches(base, it.toString()) && (route == null || route == base.chapterRoute())
                !sameSeries && it.isWebsitePage()
            } ?: return null
        return gallery(url)?.url ?: url.newBuilder().encodedFragment(url.chapterRoute()).build().toString()
    }

    // Hash-based sites use the fragment to route to a chapter. Discard ordinary scroll anchors.
    private fun HttpUrl.chapterRoute(): String? =
        encodedFragment?.takeIf { it.startsWith("/") || it.startsWith("!/") }

    private fun chapterAddress(base: HttpUrl, value: String): HttpUrl? {
        if (value.length > 8192 || value.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return null
        if (value.startsWith("//")) return null
        page(value)?.let { return it }
        // Resolve explicit relative paths and query links, never bare extension IDs or other schemes.
        val path = value.substringBefore('#').substringBefore('?')
        if (':' in path.substringBefore('/')) return null
        if ('/' !in path && '?' !in value.substringBefore('#') && !value.startsWith("#/") && !value.startsWith("#!/")) return null
        return base.resolve(value)?.takeIf { it.host == base.host && it.toString().length <= 8192 }
    }

    // Some extensions return the request used to fetch the page list from their API.
    private fun HttpUrl.isWebsitePage(): Boolean {
        if (encodedPath == "/" && query.isNullOrBlank() && chapterRoute() == null) return false
        if (blocked(host) || host.startsWith("api.") || host.startsWith("graphql.")) return false
        if (pathSegments.any { it.lowercase() in apiPaths }) return false
        if (queryParameterNames.any { it.lowercase() in privateParameters }) return false
        return pathSegments.last().substringAfterLast('.', "").lowercase() !in nonPageExtensions
    }

    fun canOpenDirectly(url: HttpUrl): Boolean =
        url.isHttps && !isCommentsLink(url) && (gallery(url) != null || chapterParent(url) != null)

    fun isCommentsLink(url: HttpUrl): Boolean {
        val anchor = url.fragment?.lowercase() ?: return false
        return anchor.startsWith("comment") || anchor.startsWith("wpd") ||
            anchor == "respond" || anchor == "disqus_thread"
    }

    fun matches(url: HttpUrl, chapterUrl: String): Boolean {
        val other = url.resolve(chapterUrl) ?: return false
        return url.scheme == other.scheme && url.host.removePrefix("www.") == other.host.removePrefix("www.") &&
            url.port == other.port && url.encodedPath.trimEnd('/') == other.encodedPath.trimEnd('/') &&
            url.encodedQuery == other.encodedQuery
    }
}
