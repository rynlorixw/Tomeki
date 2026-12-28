package org.koitharu.kotatsu.details.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.details.data.MangaDetails
import org.koitharu.kotatsu.details.ui.scrobbling.iconResId
import org.koitharu.kotatsu.details.ui.scrobbling.labelResId
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

@Composable
internal fun ReadingLogCard(id: Long, model: ReadingLogViewModel) {
    val log by remember(id, model) { model.observe(id) }.collectAsStateWithLifecycle(initialValue = null)
    val saved = log ?: return
    val format = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val colors = MaterialTheme.colorScheme
    Surface(onClick = { model.startEdit(id) }, shape = MaterialTheme.shapes.large, color = colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_edit), null, tint = colors.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.tmk_edit_log), style = MaterialTheme.typography.titleSmall)
                val dates = listOfNotNull(
                    saved.start?.let { stringResource(R.string.tmk_log_started, it.format(format)) },
                    saved.finish?.let { stringResource(R.string.tmk_log_finished, it.format(format)) },
                ).joinToString(" · ")
                Text(if (dates.isBlank()) stringResource(R.string.tmk_log_hint) else dates,
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(stringResource(R.string.my_rating_label), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(if (saved.rating == 0) stringResource(R.string.tmk_log_rate) else "${saved.rating}/10", color = colors.primary)
            }
        }
    }
}

// Keep the sheet outside LazyColumn so scrolling and rotation cannot discard a pending edit.
@Composable
internal fun ReadingEditorHost(model: ReadingLogViewModel, details: MangaDetails, modifier: Modifier) {
    val draft by model.editor.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val host = remember { SnackbarHostState() }
    SnackbarHost(hostState = host, modifier = modifier)
    notice?.let { event ->
        val success = event is ReadingNotice.Saved
        val text = stringResource(if (success) R.string.tmk_log_saved else R.string.tmk_log_error)
        val undo = if (success) stringResource(R.string.undo) else null
        LaunchedEffect(event) {
            val result = host.showSnackbar(text, undo, duration = SnackbarDuration.Long)
            model.finishNotice(event, result == SnackbarResult.ActionPerformed)
        }
    }
    draft?.takeIf { it.original.id == details.id }?.let { edit ->
        EditLog(edit, details.allChapters, model::edit) { model.saveEdit(details.allChapters) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditLog(
    draft: ReadingEdit,
    chapters: List<MangaChapter>,
    change: (ReadingEdit?) -> Unit,
    save: () -> Unit,
) {
    var picker by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var choosingChapter by rememberSaveable { mutableStateOf(false) }
    var choosingStatus by remember { mutableStateOf(false) }
    val value = draft.log
    val status = draft.status.readingStatus()
    val colors = MaterialTheme.colorScheme
    val selected = remember(chapters, draft.chapterId) { chapters.indexOfFirst { it.id == draft.chapterId } }
    val changedChapter = draft.chapterId != draft.original.chapterId
    val dateFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    fun update(next: ReadingLog) = change(draft.copy(log = next))

    ModalBottomSheet(
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = { change(null) },
    ) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)) {
            Text(stringResource(R.string.tmk_edit_log), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.tmk_log_local), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            Box {
                LogRow(
                    icon = status?.iconResId ?: R.drawable.ic_bookmark,
                    label = stringResource(R.string.status),
                    summary = status?.let { stringResource(it.labelResId) } ?: stringResource(R.string.tmk_log_not_set),
                    onClick = { choosingStatus = true },
                )
                DropdownMenu(expanded = choosingStatus, onDismissRequest = { choosingStatus = false }) {
                    for (choice in ScrobblingStatus.entries) {
                        DropdownMenuItem(
                            text = { Text(stringResource(choice.labelResId)) },
                            leadingIcon = { Icon(painterResource(choice.iconResId), null) },
                            onClick = {
                                if (choice != status) change(draft.copy(status = choice.localValue()))
                                choosingStatus = false
                            },
                        )
                    }
                    if (draft.status != null) DropdownMenuItem(
                        text = { Text(stringResource(R.string.clear)) },
                        onClick = { change(draft.copy(status = null)); choosingStatus = false },
                    )
                }
            }
            LogRow(
                icon = R.drawable.ic_read,
                label = stringResource(R.string.tmk_log_correct),
                summary = when {
                    selected >= 0 -> chapters[selected].caption(selected)
                    draft.chapterId != null -> stringResource(R.string.tmk_log_no_chapter)
                    chapters.isEmpty() -> stringResource(R.string.no_chapters)
                    else -> stringResource(R.string.tmk_log_not_set)
                },
                enabled = chapters.isNotEmpty(),
                onClick = { choosingChapter = true },
                onClear = if (changedChapter) ({ change(draft.copy(chapterId = draft.original.chapterId)) }) else null,
            )
            if (changedChapter) Text(stringResource(R.string.tmk_log_page_one),
                style = MaterialTheme.typography.bodySmall, color = colors.primary)
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.outlineVariant)
            for (start in listOf(true, false)) {
                val date = if (start) value.start else value.finish
                LogRow(
                    icon = if (start) R.drawable.ic_history else R.drawable.ic_check,
                    label = stringResource(if (start) R.string.tmk_log_start else R.string.tmk_log_finish),
                    summary = date?.format(dateFormat) ?: stringResource(R.string.tmk_log_not_set),
                    onClick = { picker = start },
                    onClear = if (date == null) null else ({
                        update(if (start) value.copy(start = null) else value.copy(finish = null))
                    }),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_star_rate), null, Modifier.size(20.dp), colors.primary)
                Text(stringResource(R.string.my_rating_label), Modifier.weight(1f).padding(start = 12.dp))
                Text(if (value.rating == 0) stringResource(R.string.tmk_log_unrated) else "${value.rating}/10", color = colors.primary)
            }
            Slider(value = value.rating.toFloat(), onValueChange = { update(value.copy(rating = it.roundToInt())) },
                enabled = !draft.saving, steps = 9, valueRange = 0f..10f)
            if (!value.valid) Text(stringResource(R.string.tmk_log_date_error), color = colors.error)
            if (draft.failed) Text(stringResource(R.string.tmk_log_error), color = colors.error)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            TextButton(onClick = { change(null) }, enabled = !draft.saving) { Text(stringResource(R.string.cancel)) }
            Button(enabled = draft.changed && value.valid && (!changedChapter || selected >= 0) && !draft.saving,
                onClick = save) { Text(stringResource(R.string.save)) }
        }
    }
    if (choosingChapter) {
        ChapterChooser(chapters, draft.chapterId, onDismiss = { choosingChapter = false }) {
            change(draft.copy(chapterId = it.id))
            choosingChapter = false
        }
    }
    picker?.let { start ->
        val date = (if (start) value.start else value.finish) ?: LocalDate.now()
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(onDismissRequest = { picker = null }, confirmButton = {
            TextButton(enabled = state.selectedDateMillis != null, onClick = {
                val day = Instant.ofEpochMilli(requireNotNull(state.selectedDateMillis)).atZone(ZoneOffset.UTC).toLocalDate()
                update(if (start) value.copy(start = day) else value.copy(finish = day))
                picker = null
            }) { Text(stringResource(R.string.done)) }
        }, dismissButton = { TextButton(onClick = { picker = null }) { Text(stringResource(R.string.cancel)) } }) {
            DatePicker(state)
        }
    }
}

@Composable
private fun LogRow(
    icon: Int, label: String, summary: String, onClick: () -> Unit, enabled: Boolean = true, onClear: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), colors.primary)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(label, color = colors.onSurface, style = MaterialTheme.typography.titleSmall)
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (onClear != null) IconButton(onClick = onClear) {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.tmk_log_clear, label))
        } else if (enabled) Icon(painterResource(R.drawable.ic_chevron_right), null, tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun MangaChapter.caption(index: Int): String {
    val number = numberString()
    val detail = when {
        number != null -> stringResource(R.string.chapter_number, number)
        !title.isNullOrBlank() -> title
        else -> stringResource(R.string.tmk_log_unknown, index + 1)
    }
    return listOfNotNull(detail, branch ?: scanlator).joinToString(" · ")
}

@Composable
private fun ChapterChooser(
    chapters: List<MangaChapter>, selected: Long?, onDismiss: () -> Unit, onPick: (MangaChapter) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(chapters, query) {
        val needle = query.trim()
        chapters.indices.filter { index ->
            val chapter = chapters[index]
            needle.isEmpty() || chapter.number.toString().removeSuffix(".0").contains(needle) ||
                chapter.title?.contains(needle, ignoreCase = true) == true ||
                chapter.branch?.contains(needle, ignoreCase = true) == true
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.tmk_log_correct)) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.tmk_log_chapter_search)) })
                if (matches.isEmpty()) Text(stringResource(R.string.nothing_found), Modifier.padding(vertical = 16.dp))
                key(query) {
                    val initial = remember(matches, selected) {
                        if (query.isEmpty()) matches.indexOfFirst { chapters[it].id == selected }.coerceAtLeast(0) else 0
                    }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp), state = rememberLazyListState(initial)) {
                        itemsIndexed(matches, key = { _, index -> "${chapters[index].id}:$index" }) { _, index ->
                            val chapter = chapters[index]
                            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable { onPick(chapter) },
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                    Text(chapter.caption(index), style = MaterialTheme.typography.titleSmall)
                                    if (chapter.number > 0f && !chapter.title.isNullOrBlank()) {
                                        Text(chapter.title.orEmpty(), style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                RadioButton(selected = selected == chapter.id, onClick = null)
                            }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}
