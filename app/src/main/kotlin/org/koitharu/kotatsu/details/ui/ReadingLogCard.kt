package org.koitharu.kotatsu.details.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import org.koitharu.kotatsu.R

@Composable
internal fun ReadingLogCard(id: Long, model: ReadingLogViewModel) {
    val log by remember(id, model) { model.observe(id) }.collectAsStateWithLifecycle(initialValue = null)
    val saved = log ?: return
    var editing by remember(id) { mutableStateOf<ReadingLog?>(null) }
    val format = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val colors = MaterialTheme.colorScheme
    Surface(onClick = { editing = saved }, shape = MaterialTheme.shapes.large, color = colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_sort_by_date), null, tint = colors.primary)
            Column(Modifier.weight(1f)) {
                Text("Reading log", style = MaterialTheme.typography.titleSmall)
                Text(listOfNotNull(saved.start?.let { "Started ${it.format(format)}" },
                    saved.finish?.let { "Finished ${it.format(format)}" }).joinToString(" · ").ifEmpty { "Add reading dates" },
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.End) {
                Text(androidx.compose.ui.res.stringResource(R.string.my_rating_label), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Text(if (saved.rating == 0) "Rate" else "${saved.rating}/10", color = colors.primary)
            }
        }
    }
    editing?.let { initial -> EditLog(initial, onDismiss = { editing = null }) { value, done ->
        model.save(id, initial, value, done)
    } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditLog(initial: ReadingLog, onDismiss: () -> Unit,
    onSave: (ReadingLog, (Boolean) -> Unit) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    var picker by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("Reading log") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (start in listOf(true, false)) {
                    val date = if (start) value.start else value.finish
                    val label = if (start) "Start date" else "Finish date"
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable { picker = start },
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(if (start) R.drawable.ic_history else R.drawable.ic_check),
                            null, Modifier.size(20.dp), colors.primary)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(label, color = colors.onSurface)
                            date?.let { Text(it.toString(), style = MaterialTheme.typography.bodySmall) }
                        }
                        if (date != null) IconButton(onClick = {
                            value = if (start) value.copy(start = null) else value.copy(finish = null)
                        }) { Icon(painterResource(R.drawable.ic_close), "Clear $label") }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                }
                Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_star_rate), null, Modifier.size(20.dp), colors.primary)
                    Text("My rating", Modifier.weight(1f).padding(start = 12.dp))
                    Text(if (value.rating == 0) "Unrated" else "${value.rating}/10", color = colors.primary)
                }
                Slider(value = value.rating.toFloat(), onValueChange = { value = value.copy(rating = it.roundToInt()) },
                    steps = 9, valueRange = 0f..10f)
                if (!value.valid) Text("Finish date must be on or after the start date.", color = colors.error)
                if (failed) Text("Could not save. Close and reopen the reading log.", color = colors.error)
            }
        }, dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
        confirmButton = { Button(enabled = value.valid && !busy, onClick = {
            busy = true
            onSave(value) { ok -> busy = false; if (ok) onDismiss() else failed = true }
        }) { Text("Save") } })
    picker?.let { start ->
        val date = (if (start) value.start else value.finish) ?: LocalDate.now()
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(onDismissRequest = { picker = null }, confirmButton = {
            TextButton(enabled = state.selectedDateMillis != null, onClick = {
                val day = Instant.ofEpochMilli(requireNotNull(state.selectedDateMillis)).atZone(ZoneOffset.UTC).toLocalDate()
                value = if (start) value.copy(start = day) else value.copy(finish = day)
                picker = null
            }) { Text("Set date") }
        }, dismissButton = { TextButton(onClick = { picker = null }) { Text("Cancel") } }) {
            DatePicker(state)
        }
    }
}
