package org.koitharu.kotatsu.favourites.ui.tools

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.details.ui.ReadingLogViewModel
import org.koitharu.kotatsu.core.ui.ComposeAlertDialogFragment

@AndroidEntryPoint
class LibraryToolsDialog : ComposeAlertDialogFragment() {
    private val logs by viewModels<ReadingLogViewModel>()
    private val openLog = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) logs.prepare(uri)
    }
    private val model by viewModels<LibraryToolsViewModel>()
    private val create = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        model.export(it)
    }

    // ComposeAlertDialogFragment supplies KurohaTheme and disposes the composition with the view.
    @Composable
    override fun Content() {
        val s by model.state.collectAsState()
        val log by logs.preview.collectAsState()
        if (log.changes.isNotEmpty()) {
            val changes = log.changes
            AlertDialog(onDismissRequest = logs::dismissPreview,
                title = { Text("Review ${changes.size} titles") },
                text = {
                    Column {
                        Text("${changes.count { it.before.start != it.after.start }} start dates · " +
                            "${changes.count { it.before.finish != it.after.finish }} finish dates · " +
                            "${changes.count { it.before.rating != it.after.rating }} ratings",
                            color = MaterialTheme.colorScheme.primary)
                        Text("Only blank fields on matching ToonGod and Toonily titles will change.",
                            Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall)
                        LazyColumn(Modifier.heightIn(max = 310.dp)) {
                            items(changes, key = { it.id }) { change ->
                                Text(change.title, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
                                val old = change.before
                                val new = change.after
                                Text(listOfNotNull(
                                    if (old.start != new.start) "Start ${new.start}" else null,
                                    if (old.finish != new.finish) "Finish ${new.finish}" else null,
                                    if (old.rating != new.rating) "${new.rating}/10" else null,
                                ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }, confirmButton = { Button(onClick = logs::applyPreview) { Text("Apply changes") } },
                dismissButton = { TextButton(onClick = logs::dismissPreview) { Text("Cancel") } })
        }
        val books = remember(s.books, s.filter) { s.scope() }
        val home = s.panel == Panel.HOME
        val titleCount = pluralStringResource(R.plurals.tools_titles, books.size, books.size)
        val groupCount = remember(books) { duplicateGroups(books).size }
        var filterParent by rememberSaveable { mutableStateOf(Panel.HOME) }
        val ready = s.busy == null
        var find by rememberSaveable(s.field, s.single?.id) { mutableStateOf("") }
        var replacement by rememberSaveable(s.field, s.single?.id) {
            mutableStateOf(s.single?.value(s.field).orEmpty().takeUnless {
                s.field == Field.COVER && it.startsWith("data:image/")
            }.orEmpty())
        }
        LaunchedEffect(ready) { isCancelable = ready }
        Surface(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.88f).dp)
                .padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!home) IconButton(enabled = ready, onClick = {
                        model.show(when (s.panel) {
                            Panel.PREVIEW -> Panel.EDIT
                            Panel.FILTERS -> filterParent
                            else -> Panel.HOME
                        })
                    }) { Icon(painterResource(R.drawable.ic_arrow_back), "Back") }
                    Text(stringResource(s.panel.title()), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { dismiss() }, enabled = ready) {
                        Icon(painterResource(R.drawable.ic_close), "Close")
                    }
                }
                if (s.panel !in setOf(Panel.EDIT, Panel.PREVIEW)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("${books.size} of " + pluralStringResource(R.plurals.tools_titles, s.books.size, s.books.size), Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        if (s.panel == Panel.FILTERS) {
                            TextButton(onClick = { model.filter(Selection()) }) { Text("Reset") }
                        } else {
                            TextButton(enabled = ready, onClick = { filterParent = s.panel; model.show(Panel.FILTERS) }) {
                                Icon(painterResource(R.drawable.ic_filter_funnel), null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (s.filter == Selection()) "Filter" else "Filtered")
                            }
                        }
                    }
                }
                s.busy?.let {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(it, Modifier.weight(1f).padding(vertical = 10.dp))
                        if (s.scan != null) TextButton(onClick = model::stopScan) { Text("Stop") }
                    }
                }
                s.notice?.let { Note(it, highlighted = true) }
                key(s.panel) {
                    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        when (s.panel) {
                            Panel.HOME -> {
                                item { Note(stringResource(R.string.tools_info)) }
                                item {
                                    TextButton(enabled = ready && !log.busy, onClick = {
                                        openLog.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                                    }) { Text("Import MangaPin reading log") }
                                    if (log.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    if (log.message.isNotEmpty()) Note(log.message, highlighted = true)
                                }
                                item { Tool(Panel.DUPLICATES, R.drawable.ic_duplicate,
                                    pluralStringResource(R.plurals.tools_groups, groupCount, groupCount), ready) { model.show(Panel.DUPLICATES) } }
                                item { Tool(Panel.COVERS, R.drawable.ic_images,
                                    "${books.count { it.missingCover || s.covers[it.id] == Verdict.BROKEN }} missing", ready) { model.show(Panel.COVERS) } }
                                item { Tool(Panel.LINKS, R.drawable.ic_link, "Check selected sites", ready) { model.show(Panel.LINKS) } }
                                item { HorizontalDivider(Modifier.padding(vertical = 6.dp)) }
                                item { Tool(Panel.BACKUP, R.drawable.ic_backup_restore, "Save a restore file", ready) { model.show(Panel.BACKUP) } }
                                item { Tool(Panel.EDIT, R.drawable.ic_edit, "Preview before saving", ready) { model.edit(Field.LINK) } }
                                item { TextButton(enabled = ready, onClick = { model.refresh() }) { Text("Refresh library") } }
                            }
                            Panel.FILTERS -> {
                                item { Note(stringResource(R.string.tools_help)) }
                                val f = s.filter
                                choices("Reading status", s.books.flatMap { it.statuses }.distinct().sorted().associateWith { it },
                                    f.statuses) { model.filter(f.copy(statuses = it)) }
                                choices("Category", s.groups, f.categories) { model.filter(f.copy(categories = it)) }
                                choices("Source", s.sources, f.sources) { model.filter(f.copy(sources = it)) }
                            }
                            Panel.DUPLICATES -> {
                                val groups = duplicateGroups(books)
                                item { Note(stringResource(R.string.tools_gallery_note)) }
                                if (groups.isEmpty()) item { Note("No matching gallery IDs") }
                                groups.forEach { (key, rows) ->
                                    item { Note(key, highlighted = true) }
                                    items(rows, key = { it.id }) {
                                        Book(it, it.link + " · " + it.statuses.joinToString() + " · " +
                                            it.categories.mapNotNull(s.groups::get).joinToString())
                                    }
                                }
                            }
                            Panel.COVERS, Panel.LINKS -> report(books, s, model)
                            Panel.BACKUP -> {
                                item { Note(stringResource(R.string.tools_backup_note)) }
                                item { Note("Included titles", highlighted = true) }
                                items(books, key = { it.id }) { Book(it, s.sources[it.manga.source].orEmpty() +
                                    " · " + it.statuses.joinToString()) }
                            }
                            Panel.EDIT -> {
                                if (s.single == null) {
                                    item {
                                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Field.entries.forEach { field ->
                                                FilterChip(s.field == field, { model.edit(field) }, { Text(field.label) })
                                            }
                                        }
                                    }
                                    item { Note("Find exact text in $titleCount. Matches are case-sensitive.") }
                                    item { OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth(),
                                        label = { Text("Find") }, singleLine = true) }
                                } else {
                                    item { Book(requireNotNull(s.single), requireNotNull(s.single).displayValue(s.field).ifBlank { "Missing" }) }
                                }
                                item { OutlinedTextField(replacement, { replacement = it }, Modifier.fillMaxWidth(),
                                    label = { Text(if (s.single == null) "Replace with" else s.field.label) }, maxLines = 4) }
                                if (s.field == Field.LINK) item { Note("Keep the same source. Changed links refresh cached chapter lists on the next lookup.") }
                                if (s.field == Field.COVER) item { Note("The new image replaces both cover sizes.") }
                            }
                            Panel.PREVIEW -> {
                                item {
                                    val valid = s.changes.filter { it.warning == null }.map { it.book.id }.toSet()
                                    Choice("${s.selected.size} of ${s.changes.size} selected", valid.isNotEmpty() && valid == s.selected,
                                        enabled = ready && valid.isNotEmpty()) { model.select(if (it) valid else emptySet()) }
                                }
                                items(s.changes, key = { it.book.id }) { change ->
                                    val id = change.book.id
                                    Column {
                                        Choice(change.book.manga.title, id in s.selected, ready && change.warning == null) {
                                            model.select(if (it) s.selected + id else s.selected - id)
                                        }
                                        Note("Before · " + change.book.displayValue(change.field).ifBlank { "Missing" })
                                        Note("After · " + change.next, highlighted = true)
                                        change.warning?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                        HorizontalDivider(Modifier.padding(top = 8.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                val button = when (s.panel) {
                    Panel.FILTERS -> "Show $titleCount"
                    Panel.BACKUP -> "Export $titleCount"
                    Panel.EDIT -> "Preview changes"
                    Panel.PREVIEW -> "Save " + pluralStringResource(R.plurals.tools_changes, s.selected.size, s.selected.size)
                    Panel.COVERS -> "Check covers online"
                    Panel.LINKS -> "Check " + pluralStringResource(R.plurals.tools_links_count, books.size, books.size)
                    else -> null
                }
                if (button != null && ready) {
                    val enabled = when (s.panel) {
                        Panel.FILTERS -> true
                        Panel.PREVIEW -> s.selected.isNotEmpty()
                        Panel.EDIT -> s.single != null || find.isNotBlank()
                        else -> books.isNotEmpty()
                    }
                    Button(onClick = {
                        when (s.panel) {
                            Panel.FILTERS -> model.show(filterParent)
                            Panel.BACKUP -> if (model.prepareBackup()) create.launch("Tomeki-selection.bk.zip")
                            Panel.LINKS -> model.scan(Field.LINK)
                            Panel.COVERS -> model.scan(Field.COVER)
                            Panel.EDIT -> model.preview(find, replacement)
                            Panel.PREVIEW -> model.save()
                            else -> Unit
                        }
                    }, enabled = enabled, modifier = Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(button)
                    }
                }
            }
        }
    }
}

private fun Panel.title() = when (this) {
    Panel.HOME -> R.string.library_tools
    Panel.FILTERS -> R.string.tools_filters
    Panel.DUPLICATES -> R.string.tools_duplicates
    Panel.COVERS -> R.string.tools_covers
    Panel.LINKS -> R.string.tools_links
    Panel.BACKUP -> R.string.tools_backup
    Panel.EDIT -> R.string.tools_edit
    Panel.PREVIEW -> R.string.tools_preview
}

@Composable
private fun Note(text: String, highlighted: Boolean = false) {
    Text(text, Modifier.padding(vertical = 5.dp), style = MaterialTheme.typography.bodyMedium,
        color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Tool(panel: Panel, icon: Int, detail: String, enabled: Boolean, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = click).padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(stringResource(panel.title()), style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.ic_arrow_forward), null, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun Book(book: LibraryEntry, detail: String, edit: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(book.manga.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Note(detail)
        }
        if (edit != null) IconButton(onClick = edit) { Icon(painterResource(R.drawable.ic_edit), "Edit " + book.manga.title) }
    }
}

@Composable
internal fun Choice(label: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox) { change(it) }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

private fun <T> LazyListScope.choices(title: String, options: Map<T, String>, selected: Set<T>, change: (Set<T>) -> Unit) {
    item { Note(title, highlighted = true) }
    items(options.entries.sortedBy { it.value.lowercase() }) { (key, label) ->
        Choice(label, key in selected) { change(if (it) selected + key else selected - key) }
    }
}

private fun LazyListScope.report(books: List<LibraryEntry>, s: ReviewState, model: LibraryToolsViewModel) {
    val covers = s.panel == Panel.COVERS
    val field = if (covers) Field.COVER else Field.LINK
    val results = if (covers) s.covers else s.links
    val issues = books.mapNotNull { book ->
        val result = results[book.id] ?: when {
            book.manga.source == "LOCAL" -> null
            covers && book.missingCover -> Verdict.INVALID
            !covers && webUrl(book.link) == null -> Verdict.INVALID
            else -> null
        }
        if (result == null || result == Verdict.OK || result == Verdict.LOCAL) null else book to result
    }.sortedBy { it.second.ordinal }
    item { Note(stringResource(if (covers) R.string.tools_cover_note else R.string.tools_link_note)) }
    item {
        val uncertain = issues.count { it.second in setOf(Verdict.UNKNOWN, Verdict.LIMITED) }
        Note("${issues.size - uncertain} missing or broken · $uncertain unverified · " +
            "${books.count { results[it.id] == Verdict.OK }} reachable", highlighted = true)
    }
    items(issues, key = { it.first.id }) { (book, result) ->
        val label = when (result) {
            Verdict.BROKEN -> "Not found"
            Verdict.INVALID -> "Missing or invalid"
            Verdict.LIMITED -> "Rate limited"
            else -> "Unverified"
        }
        Book(book, label + " · " + book.displayValue(field).ifBlank { s.sources[book.manga.source].orEmpty() },
            if (s.busy != null) null else ({ model.edit(field, book) }))
    }
}
