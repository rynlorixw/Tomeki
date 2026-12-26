package org.koitharu.kotatsu.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.settings.compose.KurohaTheme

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
internal fun BrowserSearchOptions(
    query: String,
    canLookup: Boolean,
    submit: () -> Unit,
    search: (String) -> Unit,
    open: (String) -> Unit,
) {
    val gallery = BrowserRules.explicitGallery(query)
    if (gallery == null) {
        AddressAction(R.drawable.ic_search, stringResource(R.string.web_search_action), submit)
    } else if (canLookup) {
        AddressAction(R.drawable.ic_menu_book, stringResource(R.string.gallery_lookup, query.removePrefix("#"))) {
            open(gallery.toString())
        }
    }
    AddressAction(R.drawable.ic_library_normal, stringResource(R.string.search_books)) { search(query) }
}

@Composable
private fun AddressAction(icon: Int, label: String, click: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = click)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun BrowserAddress(
    dismiss: () -> Unit,
    url: String,
    recentQueries: List<String>,
    rememberQuery: (String) -> Unit,
    search: (String) -> Unit,
    review: (String) -> Unit,
    canLookup: Boolean,
    navigate: (String, Boolean) -> Unit,
) {
    // A redirect in the background must not replace text the user has started typing.
    var field by remember { mutableStateOf(TextFieldValue(url, TextRange(0, url.length))) }
    var error by remember { mutableStateOf(false) }
    val query = field.text.trim()
    val route = remember(query) { BrowserRules.classify(query) }
    val focus = remember { FocusRequester() }
    fun replaceText(text: String) {
        field = TextFieldValue(text, TextRange(text.length))
        error = false
        focus.requestFocus()
    }
    fun submit(newTab: Boolean = false) {
        when (val target = BrowserRules.browserInput(query)) {
            is BrowserRules.Input.Page -> {
                if (route is BrowserRules.Input.Titles) rememberQuery(query)
                navigate(target.url, newTab)
            }
            is BrowserRules.Input.Titles -> search(target.query)
            is BrowserRules.Input.Links -> review(target.text)
            null -> error = true
        }
    }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        KurohaTheme {
            val colors = MaterialTheme.colorScheme
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(Unit) {
                focus.requestFocus()
                keyboard?.show()
            }
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(top = 6.dp, end = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = dismiss) {
                                Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                            }
                            TextField(
                                value = field,
                                onValueChange = { field = it; error = false },
                                modifier = Modifier.weight(1f).focusRequester(focus),
                                shape = CircleShape,
                                placeholder = {
                                    Text(stringResource(R.string.smart_address), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                trailingIcon = {
                                    if (field.text.isNotEmpty()) IconButton(onClick = { replaceText("") }) {
                                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear))
                                    }
                                },
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = colors.surfaceContainerHigh,
                                    unfocusedContainerColor = colors.surfaceContainerHigh,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                    errorIndicatorColor = Color.Transparent,
                                ),
                                isError = error,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { submit() }),
                            )
                            FilledIconButton(onClick = { submit() }) {
                                Icon(painterResource(R.drawable.ic_arrow_forward), stringResource(R.string.smart_go))
                            }
                        }
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 8.dp)) {
                            if (error) Text(stringResource(R.string.smart_error),
                                color = colors.error, modifier = Modifier.padding(12.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                PasteAction(::replaceText)
                                Spacer(Modifier.weight(1f))
                                if (route is BrowserRules.Input.Page ||
                                    (route is BrowserRules.Input.Titles && BrowserRules.explicitGallery(query) == null)) {
                                    TextButton(onClick = { submit(true) }) {
                                        Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.smart_open_in_new_tab))
                                    }
                                }
                            }
                            if (route is BrowserRules.Input.Titles) {
                                BrowserSearchOptions(query, canLookup, { submit() }, search) { navigate(it, false) }
                            } else if (route is BrowserRules.Input.Links) {
                                AddressAction(R.drawable.ic_library_normal, stringResource(R.string.review_many)) { submit() }
                            }
                            val recent = recentQueries.filter {
                                query.isEmpty() || query == url || (it != query && it.contains(query, ignoreCase = true))
                            }
                            if (recent.isNotEmpty()) {
                                Text(stringResource(R.string.tmk_recent_queries), color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(14.dp))
                                recent.forEach { previous ->
                                    AddressAction(R.drawable.ic_history, previous) { replaceText(previous) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
