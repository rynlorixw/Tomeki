package org.koitharu.kotatsu.browser

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class BrowserSnapshot(
    val urls: List<String> = emptyList(),
    val current: Int = 0,
    val favorites: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
    val queries: List<String> = emptyList(),
    @kotlinx.serialization.Transient val titles: List<String> = emptyList(),
)

class BrowserTabs(private val saved: SavedStateHandle) : ViewModel() {
    private val content = MutableStateFlow(BrowserSnapshot(
        urls = saved.get<ArrayList<String>>("urls").orEmpty(),
        titles = List(saved.get<ArrayList<String>>("urls")?.size ?: 0) { "" },
        current = saved.get<Int>("selected") ?: 0,
    ))
    internal val state = content.asStateFlow()
    val current get() = content.value.current
    private var persist: ((String) -> Unit)? = null
    private var connected = false
    private var privateMode = false

    // Keep scroll offsets for every tab, but full back stacks for only eight recent tabs.
    @Serializable
    internal data class Position(val url: String, val scroll: Int)
    private val positions = mutableMapOf<Int, Position>()
    private val previous = mutableMapOf<Int, List<Position>>()

    internal fun rememberPosition(url: String, scroll: Int, history: List<Position>) {
        if (content.value.urls.getOrNull(current) != url || !valid(url)) return
        positions[current] = Position(url, scroll.coerceAtLeast(0))
        previous.remove(current)
        previous[current] = history.takeLast(12).filter { valid(it.url) }
        if (previous.size > 8) previous.remove(previous.keys.first())
    }

    // Only the current public tab needs a checkpoint for Android process recreation.
    // Never write scroll offsets or back history to browser preferences.
    internal fun checkpoint(visible: Boolean) {
        saved.remove<String>("visiblePage")
        if (!visible || privateMode) return
        val page = positions[current] ?: return
        if (page.url != content.value.urls.getOrNull(current)) return
        val items = listOf(page) + previousPages()
        if (items.sumOf { it.url.length } <= 12000) {
            saved["visiblePage"] = Json.encodeToString(items)
        }
    }

    internal fun restoredScroll(url: String) = positions[current]?.takeIf { it.url == url }?.scroll
    internal fun previousPages() = previous[current].orEmpty()

    fun searched(query: String) {
        if (privateMode || query.length > 160 || BrowserRules.classify(query) !is BrowserRules.Input.Titles) return
        save(content.value.copy(queries = (listOf(query) + (content.value.queries - query)).take(8)))
    }

    fun clearQueries() = save(content.value.copy(queries = emptyList()))
    fun forgetQuery(query: String) = save(content.value.copy(queries = content.value.queries - query))

    // A private activity never restores, writes or replaces a regular session.
    fun connect(privateMode: Boolean, stored: String?, write: (String) -> Unit) {
        if (connected) return
        connected = true
        this.privateMode = privateMode
        val snapshot = stored?.let {
            runCatching { Json.decodeFromString<BrowserSnapshot>(it) }.getOrNull()
        } ?: BrowserSnapshot()
        val favorites = snapshot.favorites.filter(::valid)
        content.value = if (privateMode) BrowserSnapshot(favorites = favorites) else {
            persist = write
            val urls = snapshot.urls.filter(::valid)
            snapshot.copy(urls = urls, titles = List(urls.size) { "" },
                current = snapshot.current.coerceIn(0, urls.lastIndex.coerceAtLeast(0)),
                favorites = favorites, recent = snapshot.recent.filter(::valid).take(12),
                queries = snapshot.queries.filter { it.length <= 160 && BrowserRules.classify(it) is BrowserRules.Input.Titles }.distinct().take(8))
        }
        val checkpoint = saved.remove<String>("visiblePage") ?: return
        if (privateMode) return
        val items = runCatching { Json.decodeFromString<List<Position>>(checkpoint) }.getOrNull() ?: return
        val page = items.firstOrNull() ?: return
        rememberPosition(page.url, page.scroll, items.drop(1))
    }

    private fun valid(url: String) = BrowserRules.page(url) != null

    internal fun title(url: String, value: String) {
        val state = content.value
        if (state.urls.getOrNull(current) != url || value.isBlank()) return
        // Keep page titles in memory only. They can contain account or document names.
        val titles = state.titles.toMutableList()
        titles[current] = value.trim().take(160)
        content.value = state.copy(titles = titles)
    }

    internal fun open(url: String, forceNew: Boolean = false) {
        val existing = content.value.urls.indexOf(url)
        if (existing >= 0 && !forceNew) select(existing) else visit(url, true)
    }

    fun visit(url: String, newTab: Boolean = false) {
        if (!valid(url)) return
        val state = content.value
        val next = state.urls.toMutableList()
        val titles = state.titles.toMutableList()
        val index = if (next.isEmpty() || newTab) {
            next.add(url)
            titles.add("")
            next.lastIndex
        } else {
            if (next[current] == url) return
            next[current] = url
            titles[current] = ""
            positions.remove(current)
            previous.remove(current)
            current
        }
        save(state.copy(urls = next, current = index, titles = titles))
    }

    fun record(url: String) {
        if (privateMode || !valid(url)) return
        save(content.value.copy(recent = (listOf(url) + (content.value.recent - url)).take(12)))
    }

    fun clearRecent() = save(content.value.copy(recent = emptyList()))
    fun forget(url: String) = save(content.value.copy(recent = content.value.recent - url))

    fun toggleFavorite(url: String) {
        if (privateMode || !valid(url)) return
        val sites = content.value.favorites
        save(content.value.copy(favorites = if (url in sites) sites - url else sites + url))
    }

    fun select(index: Int): String {
        val url = content.value.urls[index]
        save(content.value.copy(current = index))
        return url
    }

    fun close(index: Int): String? {
        val next = content.value.urls.toMutableList()
        if (index !in next.indices) return next.getOrNull(current)
        next.removeAt(index)
        positions.removeAndShift(index)
        previous.removeAndShift(index)
        val selected = if (index < current || current > next.lastIndex) (current - 1).coerceAtLeast(0) else current
        val titles = content.value.titles.toMutableList().apply { removeAt(index) }
        save(content.value.copy(urls = next, current = selected, titles = titles))
        return next.getOrNull(selected)
    }

    private fun <T> MutableMap<Int, T>.removeAndShift(index: Int) {
        remove(index)
        val shifted = mapKeys { (i, _) -> if (i > index) i - 1 else i }
        clear()
        putAll(shifted)
    }

    private fun save(next: BrowserSnapshot) {
        if (content.value == next) return
        content.value = next
        if (privateMode) return
        // The persistent store replaces Bundle storage when attached to the browser.
        if (connected) {
            persist?.invoke(Json.encodeToString(next))
        } else {
            val urls = next.urls.takeIf { it.sumOf(String::length) < 32000 }.orEmpty()
            saved["urls"] = ArrayList(urls)
            saved["selected"] = if (urls.isEmpty()) 0 else next.current
        }
    }
}
