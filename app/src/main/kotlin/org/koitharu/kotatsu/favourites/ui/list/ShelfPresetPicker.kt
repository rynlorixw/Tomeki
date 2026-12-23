package org.koitharu.kotatsu.favourites.ui.list

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.favourites.domain.ShelfPreset
import org.koitharu.kotatsu.favourites.domain.ShelfPresets
import org.koitharu.kotatsu.favourites.domain.nameInUse
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable

private enum class PresetAction { LIST, CREATE, RENAME, UPDATE, REMOVE }

@Composable
internal fun ShelfPresetPicker(
	store: ShelfPresets,
	current: ShelfPreset,
	ready: Boolean,
	apply: (ShelfPreset) -> Boolean,
) {
	var open by rememberSaveable { mutableStateOf(false) }
	TextButton(onClick = { open = true }) { Text(stringResource(R.string.tmk_shelf_saved)) }
	if (!open) return

	val scope = rememberCoroutineScope()
	var snapshot by remember { mutableStateOf<ShelfPresets.Snapshot?>(null) }
	var action by rememberSaveable { mutableStateOf(PresetAction.LIST) }
	var id by rememberSaveable { mutableStateOf<String?>(null) }
	var name by rememberSaveable { mutableStateOf("") }
	var busy by remember { mutableStateOf(false) }
	var failed by remember { mutableStateOf(false) }
	LaunchedEffect(store) {
		runCatchingCancellable { store.read() }.onSuccess { snapshot = it }.onFailure { failed = true }
	}
	val entries = snapshot?.items.orEmpty()
	val item = id?.let { entries[it] }
	val editingName = action == PresetAction.CREATE || action == PresetAction.RENAME
	val duplicate = editingName && entries.nameInUse(name, id)
	fun back() {
		if (busy) return
		if (action == PresetAction.LIST) open = false else {
			id = null
			action = PresetAction.LIST
		}
	}
	AlertDialog(
		onDismissRequest = ::back,
		title = {
			Text(stringResource(when (action) {
				PresetAction.LIST -> R.string.tmk_shelf_saved
				PresetAction.CREATE -> R.string.save_shelf
				PresetAction.RENAME -> R.string.rename
				PresetAction.UPDATE -> R.string.tmk_shelf_replace
				PresetAction.REMOVE -> R.string.remove
			}))
		},
		text = {
			Column {
				if (failed) Text(stringResource(R.string.tmk_shelf_write_error), color = MaterialTheme.colorScheme.error)
				when {
					snapshot == null -> if (!failed) LinearProgressIndicator(Modifier.fillMaxWidth())
					editingName -> OutlinedTextField(
						value = name, onValueChange = { if (it.length <= 64) name = it },
						label = { Text(stringResource(R.string.name)) }, singleLine = true, enabled = !busy,
						isError = duplicate,
						supportingText = { if (duplicate) Text(stringResource(R.string.tmk_shelf_duplicate)) },
					)
					action == PresetAction.LIST -> {
						if (snapshot?.hasUnsupported == true) Text(stringResource(R.string.tmk_shelf_unsupported))
						if (entries.isEmpty()) Text(stringResource(R.string.tmk_shelf_empty))
						LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
							items(entries.entries.toList(), key = { it.key }) { (key, preset) ->
								var menu by remember { mutableStateOf(false) }
								Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
									Text(preset.name, Modifier.weight(1f).clickable(enabled = ready && !busy) {
										if (apply(preset)) open = false
									}.padding(vertical = 14.dp), style = MaterialTheme.typography.titleMedium)
									Box {
										IconButton(onClick = { menu = true }, enabled = !busy) {
											Icon(painterResource(R.drawable.ic_more_vert),
												stringResource(R.string.tmk_shelf_options, preset.name))
										}
										DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
											fun select(next: PresetAction) {
												menu = false
												id = key
												name = preset.name
												action = next
											}
											DropdownMenuItem(text = { Text(stringResource(R.string.rename)) },
												leadingIcon = { Icon(painterResource(R.drawable.ic_edit), null) },
												onClick = { select(PresetAction.RENAME) })
											DropdownMenuItem(text = { Text(stringResource(R.string.tmk_shelf_replace)) },
												leadingIcon = { Icon(painterResource(R.drawable.ic_check), null) },
												onClick = { select(PresetAction.UPDATE) })
											DropdownMenuItem(text = { Text(stringResource(R.string.remove)) },
												leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null) },
												onClick = { select(PresetAction.REMOVE) })
										}
									}
								}
							}
						}
					}
					item == null -> Text(stringResource(R.string.tmk_shelf_unsupported))
					else -> Text(stringResource(if (action == PresetAction.UPDATE) R.string.tmk_shelf_replace_confirm
						else R.string.tmk_shelf_remove_confirm, item.name))
				}
			}
		},
		dismissButton = { TextButton(onClick = ::back, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
		confirmButton = {
			TextButton(
				enabled = snapshot != null && !busy && (!editingName || (!duplicate && name.isNotBlank())) &&
					(id == null || item != null),
				onClick = {
					if (action == PresetAction.LIST) {
						id = null
						name = ""
						action = PresetAction.CREATE
					} else {
						val after = when (action) {
							PresetAction.CREATE -> current.copy(name = name.trim())
							PresetAction.RENAME -> requireNotNull(item).copy(name = name.trim())
							PresetAction.UPDATE -> current.copy(name = requireNotNull(item).name)
							PresetAction.REMOVE -> null
							PresetAction.LIST -> return@TextButton
						}
						busy = true
						scope.launch {
							runCatchingCancellable { store.change(id, item, after) }.onSuccess {
								snapshot = it
								failed = false
								action = PresetAction.LIST
								id = null
							}.onFailure { failed = true }
							busy = false
						}
					}
				},
			) {
				Text(stringResource(when (action) {
					PresetAction.LIST -> R.string.save_shelf
					PresetAction.REMOVE -> R.string.remove
					else -> R.string.save
				}))
			}
		},
	)
}
