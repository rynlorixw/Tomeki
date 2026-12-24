package org.koitharu.kotatsu.favourites.ui.list

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.ComposeAlertDialogFragment
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

class ShelfStatusDialog : ComposeAlertDialogFragment() {
	@Composable
	override fun Content() {
		val model = (requireParentFragment() as FavouritesListFragment).getListViewModel()
		val applied by model.appliedFilterOptions.collectAsState()
		val counts by produceState<Map<ListFilterOption, Int>>(emptyMap(), model) {
			runCatchingCancellable { model.statusCounts() }.onSuccess { value = it }
		}
		Surface(
			modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(16.dp),
			shape = MaterialTheme.shapes.extraLarge,
			color = MaterialTheme.colorScheme.surfaceContainerHigh,
		) {
			Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp).selectableGroup()) {
				Text(stringResource(R.string.tmk_shelf_all_statuses), Modifier.padding(8.dp),
					style = MaterialTheme.typography.titleLarge)
				for (option in options) {
					val selected = if (option == ListFilterOption.All) applied.isEmpty() else option in applied
					Row(
						modifier = Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) {
							if (!selected) model.toggleFilterOption(option)
							dismiss()
						}.heightIn(min = 48.dp).padding(horizontal = 8.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						RadioButton(selected, onClick = null)
						val label = if (option == ListFilterOption.All) R.string.tmk_shelf_all_statuses else option.titleResId
						Text(stringResource(label), Modifier.weight(1f).padding(horizontal = 12.dp))
						counts[option]?.let { Text(it.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant) }
					}
				}
				TextButton(onClick = ::dismiss, modifier = Modifier.align(Alignment.End)) {
					Text(stringResource(R.string.close))
				}
			}
		}
	}

	private companion object {
		val options = listOf(ListFilterOption.All) + listOf(
			ScrobblingStatus.READING, ScrobblingStatus.PLANNED, ScrobblingStatus.COMPLETED,
			ScrobblingStatus.ON_HOLD, ScrobblingStatus.RE_READING, ScrobblingStatus.DROPPED,
		).map { ListFilterOption.TrackingStatus(it) }
	}
}
