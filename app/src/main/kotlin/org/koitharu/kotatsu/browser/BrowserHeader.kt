package org.koitharu.kotatsu.browser

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R

@Composable
internal fun BrowserHeader(
    url: String,
    tabCount: Int,
    privateMode: Boolean,
    onClose: () -> Unit,
    onAddress: () -> Unit,
    title: String,
    onMore: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val site = remember(url) { BrowserRules.siteLabel(url) } ?: stringResource(R.string.smart_browser)
    val address = stringResource(R.string.smart_tabs)
    val count = pluralStringResource(R.plurals.smart_tab_count, tabCount, tabCount)
    Surface(color = colors.surface) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_home_normal), stringResource(R.string.smart_home))
            }
            Surface(
                onClick = onAddress,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .semantics { contentDescription = "$address, $site, $count" },
                shape = CircleShape,
                color = colors.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(if (privateMode) R.drawable.ic_incognito else R.drawable.ic_explore_normal),
                        if (privateMode) stringResource(R.string.incognito) else null, Modifier.size(21.dp), colors.primary)
                    Column(Modifier.weight(1f)) {
                        if (title.isNotBlank() && title != site) {
                            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(site, color = colors.primary,
                            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                            maxLines = 1, overflow = TextOverflow.StartEllipsis)
                    }
                    Box(
                        Modifier.border(1.6.dp, colors.onSurfaceVariant, RoundedCornerShape(6.dp))
                            .sizeIn(minWidth = 21.dp, minHeight = 21.dp).padding(horizontal = 3.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (tabCount > 99) "99+" else tabCount.toString(),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onMore, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.more_options))
            }
        }
    }
}

@Composable
internal fun WebReaderHeader(url: String, close: () -> Unit, hide: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = close) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close))
            }
            Text(
                remember(url) { BrowserRules.siteLabel(url).orEmpty() },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Ltr),
                maxLines = 1, overflow = TextOverflow.StartEllipsis,
            )
            TextButton(onClick = hide) {
                Icon(painterResource(R.drawable.ic_comment), null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.hide))
            }
        }
    }
}

@Composable
internal fun PageHeader(url: String, title: String, close: () -> Unit, returnToReader: Boolean, external: () -> Unit) {
    val host = remember(url) { BrowserRules.siteLabel(url).orEmpty() }
    val colors = MaterialTheme.colorScheme
    val expanded = remember { androidx.compose.runtime.mutableStateOf(false) }
    Surface(color = colors.surface) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (returnToReader) {
                TextButton(onClick = close) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.tmk_return_reader))
                }
            } else {
                IconButton(onClick = close) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close)) }
            }
            Surface(onClick = { expanded.value = true }, modifier = Modifier.weight(1f),
                color = colors.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
                Column(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.Center) {
                    Text(host.ifEmpty { "Web page" }, style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr),
                        color = colors.primary, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                    val reading = title.trim().removePrefix("Read ").substringBefore(" | ").trim()
                    if (reading.isNotBlank() && reading != url && reading != host) {
                        Text(reading, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            IconButton(onClick = external) {
                Icon(painterResource(R.drawable.ic_open_external), stringResource(R.string.open_in_browser))
            }
        }
    }
    if (expanded.value) {
        AlertDialog(onDismissRequest = { expanded.value = false }, title = { Text(stringResource(R.string.tmk_page_address)) },
            text = { androidx.compose.foundation.text.selection.SelectionContainer {
                Text(url, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr))
            } },
            confirmButton = { TextButton(onClick = { expanded.value = false }) { Text(stringResource(R.string.close)) } })
    }
}
