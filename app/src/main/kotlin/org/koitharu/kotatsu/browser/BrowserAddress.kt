package org.koitharu.kotatsu.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R

@Composable
internal fun PasteAction(paste: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    TextButton(onClick = {
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val text = runCatching {
            val clip = clipboard.primaryClip ?: return@runCatching ""
            (0 until clip.itemCount.coerceAtMost(100)).mapNotNull { clip.getItemAt(it).text }
                .joinToString("\n").trim()
        }.getOrDefault("")
        if (text.isNotBlank() && text.length <= 32768) paste(text)
        else android.widget.Toast.makeText(context, R.string.tmk_paste_error, android.widget.Toast.LENGTH_SHORT).show()
    }) { Text(stringResource(R.string.tmk_paste)) }
}

@Composable
internal fun BrowserAddress(
    dismiss: () -> Unit,
    tabs: List<String> = emptyList(),
    current: Int = -1,
    select: (Int) -> Unit = {},
    close: (Int) -> Unit = {},
    search: (String) -> Unit,
    review: (String) -> Unit,
    canLookup: Boolean,
    navigate: (String, Boolean) -> Unit,
) {
    var text by remember(current) { mutableStateOf(tabs.getOrNull(current).orEmpty()) }
    var error by remember { mutableStateOf(false) }
    fun submit(newTab: Boolean) {
        when (val target = BrowserRules.classify(text)) {
            is BrowserRules.Input.Page -> navigate(target.url, newTab)
            is BrowserRules.Input.Titles -> search(target.query)
            is BrowserRules.Input.Links -> review(target.text)
            null -> error = true
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                    Icon(painterResource(R.drawable.ic_explore_normal), null, Modifier.padding(9.dp).size(22.dp))
                }
                Text(stringResource(R.string.smart_browser), style = MaterialTheme.typography.titleLarge)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    value = text,
                    onValueChange = { text = it; error = false },
                    label = { Text(stringResource(R.string.smart_address)) },
                    trailingIcon = {
                        if (text.isNotEmpty()) IconButton(onClick = { text = ""; error = false }) {
                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear))
                        }
                    },
                    isError = error,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit(false) }),
                )
                PasteAction { text = it; error = false }
                if (error) Text(stringResource(R.string.smart_error), color = MaterialTheme.colorScheme.error)
                if (BrowserRules.classify(text) is BrowserRules.Input.Titles) {
                    BrowserRules.destination(text)?.let { web ->
                        TextButton(onClick = { navigate(web, false) }) { Text(stringResource(R.string.web_search_action)) }
                    }
                    if (canLookup) BrowserRules.explicitGallery(text)?.let { gallery ->
                        TextButton(onClick = { navigate(gallery.toString(), false) }) {
                            Text(stringResource(R.string.gallery_lookup, text.trim().removePrefix("#")))
                        }
                    }
                }
                if (tabs.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    tabs.forEachIndexed { index, url ->
                        val active = index == current
                        val colors = MaterialTheme.colorScheme
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (active) colors.secondaryContainer else colors.surfaceContainerHigh,
                            contentColor = if (active) colors.onSecondaryContainer else colors.onSurface,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    onClick = { select(index) }, modifier = Modifier.weight(1f),
                                    color = androidx.compose.ui.graphics.Color.Transparent,
                                ) {
                                    Column(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp)) {
                                        Text(BrowserRules.siteLabel(url) ?: url, maxLines = 1,
                                            overflow = TextOverflow.StartEllipsis, style = MaterialTheme.typography.titleSmall)
                                        Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                IconButton(onClick = { close(index) }) {
                                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.smart_close_tab))
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { submit(false) }) { Text(stringResource(R.string.smart_go)) } },
        dismissButton = {
            Row {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) }
                if (tabs.isNotEmpty() && BrowserRules.address(text) != null) {
                    TextButton(onClick = { submit(true) }) { Text(stringResource(R.string.smart_new)) }
                }
            }
        },
    )
}
