package org.koitharu.kotatsu.browser

import androidx.compose.foundation.background
import org.koitharu.kotatsu.core.model.getTitle
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koitharu.kotatsu.parsers.model.Manga
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R

@Composable
internal fun BrowserHome(
    session: BrowserTabs,
    model: BrowseSearchModel,
    search: (String) -> Unit,
    details: (Manga) -> Unit,
    review: (String) -> Unit,
    privateMode: Boolean,
    isolated: Boolean,
    onExit: () -> Unit,
    onPrivate: () -> Unit,
    open: (String) -> Unit,
    select: (Int) -> Unit,
) {
    val state by session.state.collectAsState()
    val colors = MaterialTheme.colorScheme
    val input by model.input.collectAsStateWithLifecycle()
    val canLookup by model.canLookup.collectAsStateWithLifecycle()
    val matches = if (!privateMode) model.suggestions.collectAsStateWithLifecycle().value else BrowseSearchModel.Matches()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val query = input.trim()
    val route = remember(query) { BrowserRules.classify(query) }
    val links = route is BrowserRules.Input.Links
    val address = remember(query) { BrowserRules.address(query) }
    val gallery = if (canLookup) BrowserRules.explicitGallery(query) else null
    val web = remember(query) { BrowserRules.destination(query) }
    val favorites = state.favorites.filter { canLookup || BrowserRules.siteLabel(it)?.removePrefix("www.") != "nhentai.net" }
    var error by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    fun submit() {
        keyboard?.hide()
        when (route) {
            is BrowserRules.Input.Links -> review(route.text)
            is BrowserRules.Input.Page -> open(route.url)
            is BrowserRules.Input.Titles -> {
                session.searched(route.query)
                search(route.query)
            }
            null -> error = true
        }
    }

    Surface(Modifier.fillMaxSize().imePadding(), color = colors.surface) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxHeight(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onExit) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                    }
                    Text(stringResource(R.string.tomeki_browse), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    FilterChip(
                        selected = privateMode, onClick = onPrivate,
                        label = { Text(stringResource(if (privateMode) R.string.smart_exit_private else R.string.incognito)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_incognito), null, Modifier.size(19.dp)) },
                        shape = CircleShape,
                    )
                }
                LaunchedEffect(focus) { focus.requestFocus() }
                TextField(
                    value = input, onValueChange = { model.input.value = it.take(100000); error = false },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, isError = error,
                    placeholder = { Text(stringResource(R.string.smart_address), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (input.isEmpty()) PasteAction { model.input.value = it; error = false }
                            else IconButton(onClick = { model.input.value = ""; error = false }) {
                                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear))
                            }
                            FilledIconButton(onClick = ::submit, modifier = Modifier.padding(end = 4.dp)) {
                                Icon(painterResource(R.drawable.ic_arrow_forward), stringResource(R.string.smart_go))
                            }
                        }
                    },
                    shape = CircleShape,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = colors.surfaceContainerHigh,
                        unfocusedContainerColor = colors.surfaceContainerHigh,
                        focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        errorIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                )
                if (error) Text(stringResource(R.string.smart_error), color = colors.error)
                if (query.isNotEmpty() && !links && address == null) {
                    if (matches.query == query) {
                        if (matches.books.isNotEmpty()) {
                            Text(stringResource(R.string.in_your_library), Modifier.padding(top = 16.dp), color = colors.primary,
                                style = MaterialTheme.typography.titleSmall)
                            matches.books.forEach { book ->
                                Row(Modifier.fillMaxWidth().clickable { details(book) }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    val missingCover = painterResource(R.drawable.ic_images)
                                    coil3.compose.AsyncImage(model = book.coverUrl, contentDescription = null,
                                        placeholder = missingCover, error = missingCover, fallback = missingCover,
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                        modifier = Modifier.size(46.dp, 62.dp).clip(MaterialTheme.shapes.small).background(colors.surfaceContainerHigh))
                                    Column(Modifier.weight(1f)) {
                                        Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(book.source.getTitle(androidx.compose.ui.platform.LocalContext.current),
                                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Icon(painterResource(R.drawable.ic_arrow_forward), null)
                                }
                            }
                        }
                        if (matches.known.isNotEmpty()) {
                            Text(stringResource(R.string.suggested_books), Modifier.padding(top = 12.dp),
                                color = colors.primary, style = MaterialTheme.typography.titleSmall)
                            matches.known.forEach { name -> SearchLine(name, "") { search(name) } }
                        }
                    }
                    if (gallery != null) TextButton(onClick = { open(gallery.toString()) }) {
                        Text(stringResource(R.string.gallery_lookup, query.removePrefix("#")))
                    }
                    if (web != null || BrowserRules.explicitGallery(query) != null) TextButton(onClick = ::submit) { Text(stringResource(R.string.search_books)) }
                    if (web != null) TextButton(onClick = { open(web) }) { Text(stringResource(R.string.web_search_action)) }
                }
                if (links) TextButton(onClick = ::submit) { Text(stringResource(R.string.review_many)) }
                if (privateMode) {
                    HomeHint(stringResource(R.string.smart_private_hint))
                    if (!isolated) HomeHint(stringResource(R.string.tmk_private_profile))
                }
            }
            item {
                HomeHeading(stringResource(R.string.favourites)) {
                    if (!privateMode && favorites.isNotEmpty()) {
                        TextButton(onClick = { editing = !editing }) {
                            Text(stringResource(if (editing) R.string.done else R.string.edit))
                        }
                    }
                }
                if (favorites.isEmpty()) HomeHint(stringResource(R.string.smart_no_sites))
            }
            items(favorites.chunked(2)) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { url ->
                        val name = BrowserRules.siteLabel(url).orEmpty()
                        Surface(
                            onClick = {
                                if (editing) {
                                    session.toggleFavorite(url)
                                    if (state.favorites.isEmpty()) editing = false
                                } else open(url)
                            },
                            color = colors.surfaceContainer, shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Surface(shape = CircleShape, color = colors.primaryContainer) {
                                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                                        if (editing) Icon(painterResource(R.drawable.ic_close),
                                            stringResource(R.string.smart_unpin), Modifier.size(20.dp))
                                        else {
                                            val icon = when (BrowserRules.siteLabel(url)?.removePrefix("www.")) {
                                                "toongod.org" -> R.drawable.site_toongod_org
                                                "toonily.com" -> R.drawable.site_toonily_com
                                                "nhentai.net" -> R.drawable.site_nhentai_net
                                                "mangafire.to" -> R.drawable.site_mangafire_to
                                                else -> null
                                            }
                                            if (icon == null) Icon(painterResource(R.drawable.ic_web), null, Modifier.size(20.dp))
                                            else androidx.compose.foundation.Image(painterResource(icon), null, Modifier.size(25.dp))
                                        }
                                    }
                                }
                                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            item {
                HomeHeading(stringResource(R.string.smart_open_tabs)) {
                    Text(state.urls.size.toString(), style = MaterialTheme.typography.labelLarge, color = colors.primary)
                }
                if (state.urls.isEmpty()) HomeHint(stringResource(R.string.smart_no_tabs))
            }
            itemsIndexed(state.urls) { index, url ->
                SiteRow(url, index == state.current, R.drawable.ic_language, R.string.smart_close_tab,
                    { select(index) }, { session.close(index) })
            }
            if (!privateMode) {
                if (query.isBlank() && state.queries.isNotEmpty()) {
                    item {
                        HomeHeading(stringResource(R.string.tmk_recent_queries)) {
                            TextButton(onClick = session::clearQueries) { Text(stringResource(R.string.clear)) }
                        }
                    }
                    items(state.queries, key = { "query:$it" }) { previous ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { model.input.value = previous }, modifier = Modifier.weight(1f)) {
                                Text(previous, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                            }
                            IconButton(onClick = { session.forgetQuery(previous) }) {
                                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.remove))
                            }
                        }
                    }
                }
                item {
                    HomeHeading(stringResource(R.string.smart_recent)) {
                        if (state.recent.isNotEmpty()) TextButton(onClick = { confirmClear = true }) {
                            Text(stringResource(R.string.clear))
                        }
                    }
                    if (state.recent.isEmpty()) HomeHint(stringResource(R.string.smart_no_recent))
                }
                items(state.recent, key = { it }) { url ->
                    SiteRow(url, false, R.drawable.ic_history, R.string.remove, { open(url) }, { session.forget(url) })
                }
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(stringResource(R.string.smart_clear_recent)) },
        confirmButton = {
            TextButton(onClick = { session.clearRecent(); confirmClear = false }) { Text(stringResource(R.string.clear)) }
        },
        dismissButton = {
            TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun HomeHeading(title: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 46.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
private fun HomeHint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun SiteRow(url: String, selected: Boolean, icon: Int, removeLabel: Int,
                    open: () -> Unit, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) colors.secondaryContainer else colors.surfaceContainer,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(onClick = open, color = androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Icon(painterResource(icon), null, Modifier.size(21.dp))
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(BrowserRules.siteLabel(url) ?: url, style = MaterialTheme.typography.titleSmall,
                            maxLines = 1, overflow = TextOverflow.StartEllipsis)
                        Text(url.substringAfter("://"), style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            IconButton(onClick = remove) { Icon(painterResource(R.drawable.ic_close), stringResource(removeLabel)) }
        }
    }
}

@Composable
private fun SearchLine(title: String, section: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = click).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (section.isNotBlank()) Text(section, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}
