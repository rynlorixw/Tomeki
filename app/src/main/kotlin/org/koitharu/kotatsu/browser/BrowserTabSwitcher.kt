package org.koitharu.kotatsu.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.settings.compose.KurohaTheme

@Composable
internal fun BrowserTabCounter(count: Int, onClick: () -> Unit) {
    val description = pluralStringResource(R.plurals.smart_tab_count, count, count)
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Box(
            Modifier.clearAndSetSemantics { contentDescription = description }
                .border(2.dp, LocalContentColor.current, RoundedCornerShape(6.dp))
                .sizeIn(minWidth = 23.dp, minHeight = 23.dp).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (count > 99) "99+" else count.toString(), style = MaterialTheme.typography.labelSmall,
                maxLines = 1)
        }
    }
}

@Composable
internal fun BrowserTabSwitcher(
    urls: List<String>,
    titles: List<String>,
    current: Int,
    privateMode: Boolean,
    dismiss: () -> Unit,
    select: (Int) -> Unit,
    close: (Int) -> Unit,
    newTab: () -> Unit,
) {
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        KurohaTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding()) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = dismiss) {
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                        }
                        if (privateMode) {
                            Icon(painterResource(R.drawable.ic_incognito), stringResource(R.string.incognito))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            pluralStringResource(R.plurals.smart_tab_count, urls.size, urls.size),
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        FilledTonalButton(onClick = newTab, contentPadding = PaddingValues(horizontal = 16.dp)) {
                            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.smart_new))
                        }
                    }
                    if (urls.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.smart_no_tabs), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(138.dp),
                            state = rememberLazyGridState(initialFirstVisibleItemIndex = current.coerceIn(urls.indices)),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // Separate tabs may show the exact same URL. Each slot has its own close action.
                            items(urls.size) { index ->
                                TabCard(
                                    urls[index], titles.getOrNull(index).orEmpty(), current == index,
                                    select = { select(index) }, close = { close(index) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabCard(url: String, title: String, active: Boolean, select: () -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val host = remember(url) { BrowserRules.siteLabel(url)?.removePrefix("www.").orEmpty() }
    val label = remember(url, title) {
        // Use the route for older, untitled tabs. Leave search and tracking parameters out of the grid.
        title.trim().takeUnless { it.isBlank() || it == url || it == host }
            ?: BrowserRules.page(url)?.pathSegments?.filter { it.isNotBlank() }?.takeLast(2)
                ?.joinToString(" / ")?.takeIf { it.isNotBlank() } ?: host
    }
    Surface(
        onClick = select,
        modifier = Modifier.semantics { selected = active },
        shape = RoundedCornerShape(20.dp),
        color = if (active) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = if (active) colors.onPrimaryContainer else colors.onSurface,
        border = if (active) BorderStroke(2.dp, colors.primary) else null,
    ) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val icon = remember(url) {
                    val page = BrowserRules.page(url)
                    when {
                        page == null -> R.drawable.ic_language
                        BrowserRules.canOpenDirectly(page) -> R.drawable.ic_menu_book
                        BrowserRules.detailsCandidate(page) -> R.drawable.ic_library_normal
                        else -> R.drawable.ic_language
                    }
                }
                Icon(painterResource(if (active) R.drawable.ic_check else icon), null, Modifier.size(22.dp))
                Spacer(Modifier.weight(1f))
                IconButton(onClick = close, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.smart_close_tab) + ", " + label,
                        Modifier.size(20.dp))
                }
            }
            Text(
                label, style = MaterialTheme.typography.titleSmall, minLines = 3, maxLines = 3,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 10.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                host, color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.padding(end = 10.dp),
            )
        }
    }
}
