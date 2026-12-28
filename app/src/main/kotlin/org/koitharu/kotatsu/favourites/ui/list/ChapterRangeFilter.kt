package org.koitharu.kotatsu.favourites.ui.list

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.favourites.domain.ChapterRange

@Composable
internal fun ChapterRangeFilter(range: ChapterRange?, apply: (ChapterRange?) -> Unit) {
	var open by rememberSaveable { mutableStateOf(false) }
	FilterChip(selected = range != null, onClick = { open = true }, label = {
		val name = stringResource(R.string.tmk_range)
		Text(when {
			range == null -> name
			range.min == null && range.max == null -> stringResource(R.string.tmk_range_any)
			else -> "$name · ${range.min ?: 1}–${range.max ?: "∞"}"
		})
	})
	if (!open) return
	var lower by rememberSaveable { mutableStateOf(range?.min?.toString().orEmpty()) }
	var upper by rememberSaveable { mutableStateOf(range?.max?.toString().orEmpty()) }
	var unknown by rememberSaveable { mutableStateOf(range?.includeUnknown ?: true) }
	val min = lower.toIntOrNull()
	val max = upper.toIntOrNull()
	val valid = (lower.isEmpty() || min != null && min > 0) && (upper.isEmpty() || max != null && max > 0) &&
		(min == null || max == null || min <= max)
	AlertDialog(
		onDismissRequest = { open = false },
		title = { Text(stringResource(R.string.tmk_range)) },
		text = {
			Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
				Text(stringResource(R.string.tmk_range_hint))
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					val keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
					OutlinedTextField(lower, { lower = it }, Modifier.weight(1f), singleLine = true,
						label = { Text(stringResource(R.string.tmk_range_from)) }, keyboardOptions = keyboard, isError = !valid)
					OutlinedTextField(upper, { upper = it }, Modifier.weight(1f), singleLine = true,
						label = { Text(stringResource(R.string.tmk_range_to)) }, keyboardOptions = keyboard, isError = !valid)
				}
				if (!valid) Text(stringResource(R.string.tmk_range_invalid), color = MaterialTheme.colorScheme.error)
				Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(unknown, role = Role.Checkbox,
					onValueChange = { unknown = it }), verticalAlignment = Alignment.CenterVertically) {
					Checkbox(unknown, null)
					Spacer(Modifier.width(10.dp))
					Text(stringResource(R.string.tmk_range_unknown))
				}
			}
		},
		dismissButton = { TextButton(onClick = { apply(null); open = false }) { Text(stringResource(R.string.reset)) } },
		confirmButton = {
			Button(enabled = valid, onClick = {
				apply(if (min == null && max == null && unknown) null else ChapterRange(min, max, unknown))
				open = false
			}) { Text(stringResource(R.string.apply)) }
		},
	)
}
