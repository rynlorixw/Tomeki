package org.koitharu.kotatsu.favourites.ui.categories.select

import org.koitharu.kotatsu.history.data.singleGalleryId
import org.koitharu.kotatsu.core.ui.motion.pressFeedback
import org.koitharu.kotatsu.core.ui.motion.TomekiMotion
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.role
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import com.google.android.material.checkbox.MaterialCheckBox
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.ComposeAlertDialogFragment
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveOptionGroupItem
import org.koitharu.kotatsu.core.ui.dialog.ExpressivePillButton
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.joinToStringWithLimit
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.favourites.ui.categories.select.model.MangaCategoryItem
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import javax.inject.Inject

private data class StatusChoice(val status: ScrobblingStatus, val label: Int, val icon: Int)

private val statusRows = listOf(
	StatusChoice(ScrobblingStatus.READING, R.string.status_reading, R.drawable.ic_menu_book),
	StatusChoice(ScrobblingStatus.PLANNED, R.string.tomeki_plan_to_read, R.drawable.ic_tmk_schedule),
	StatusChoice(ScrobblingStatus.COMPLETED, R.string.status_completed, R.drawable.ic_tmk_complete),
	StatusChoice(ScrobblingStatus.ON_HOLD, R.string.status_on_hold, R.drawable.ic_tmk_hold),
	StatusChoice(ScrobblingStatus.RE_READING, R.string.status_re_reading, R.drawable.ic_tmk_replay),
	StatusChoice(ScrobblingStatus.DROPPED, R.string.status_dropped, R.drawable.ic_tmk_drop),
)

@AndroidEntryPoint
class FavoriteDialog : ComposeAlertDialogFragment() {

	private val viewModel by viewModels<FavoriteDialogViewModel>()

	@Inject
	lateinit var settings: AppSettings

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		viewModel.onError.observeEvent(viewLifecycleOwner) { e ->
			Toast.makeText(context ?: return@observeEvent, e.getDisplayMessage(resources), Toast.LENGTH_SHORT).show()
		}
	}

	@Composable
	override fun Content() {
		val context = LocalContext.current
		val colors = MaterialTheme.colorScheme
		val haptic = rememberHapticEffect()
		val content by viewModel.content.collectAsStateWithLifecycle()
		val isBookmarked by viewModel.isBookmarked.collectAsStateWithLifecycle()
		val trackingStatus = viewModel.trackingStatus.collectAsStateWithLifecycle()
		val preview = remember { mutableStateOf<StatusChoice?>(null) }
		val clearing = remember { mutableStateOf(false) }
		val dismissPreview = {
			preview.value = null
			clearing.value = false
		}
		val clearLabel = if (viewModel.hasRemoteTracker) R.string.tmk_clear_local_status else R.string.tmk_clear_status
		val undoAvailable by viewModel.canUndo.collectAsStateWithLifecycle()
		val choice = preview.value
		if (clearing.value || choice != null) {
			val status = choice?.status
			androidx.compose.material3.AlertDialog(
				onDismissRequest = dismissPreview,
				title = { Text(if (choice == null) stringResource(R.string.bulk_clear, viewModel.manga.size)
					else stringResource(R.string.bulk_status_confirm, viewModel.manga.size, stringResource(choice.label))) },
				text = {
					androidx.compose.foundation.layout.Column {
						Text(viewModel.manga.joinToStringWithLimit(context, 160) { it.title })
						if (status == ScrobblingStatus.COMPLETED && settings.completeSingleGalleries &&
							viewModel.manga.any { it.singleGalleryId() != null }) Text(stringResource(R.string.bulk_status_progress))
						if (viewModel.hasRemoteTracker) Text(stringResource(
							if (status == null) R.string.tmk_clear_local_explain else R.string.bulk_status_sync,
						))
					}
				},
				confirmButton = { androidx.compose.material3.TextButton(onClick = {
					dismissPreview()
					if (status == null) viewModel.clearStatus() else viewModel.toggleTrackingStatus(status)
				}) { Text(stringResource(R.string.done)) } },
				dismissButton = { TextButton(onClick = dismissPreview) {
					Text(stringResource(R.string.cancel))
				} },
			)
		}
		val mangaTitles = remember { viewModel.manga.joinToStringWithLimit(context, 92) { it.title } }

		ExpressiveDialogCard(
			icon = painterResource(R.drawable.ic_add),
			title = stringResource(R.string.add_to_category),
			message = mangaTitles,
			cornerAction = DialogCornerAction(
				icon = painterResource(R.drawable.ic_check),
				label = stringResource(R.string.done),
				onClick = ::dismiss,
			),
			footer = {
				ExpressivePillButton(
					text = stringResource(R.string.categories),
					icon = painterResource(R.drawable.ic_settings),
					primary = false,
				) {
					dismiss()
					router.openFavoriteCategories()
				}
			},
		) {
			val categories = content.filterIsInstance<MangaCategoryItem>()
			val totalRows = categories.size + 1

			categories.forEachIndexed { index, item ->
				CategoryRow(item, index, totalRows)
			}

			ExpressiveOptionGroupItem(
				index = categories.size,
				count = totalRows,
				modifier = Modifier.semantics {
					role = Role.Checkbox
					toggleableState = isBookmarked?.let { ToggleableState(it) } ?: ToggleableState.Indeterminate
				},
				onClick = {
					haptic(HapticEffect.CONFIRM)
					viewModel.setBookmarked(isBookmarked != true)
				},
			) {
				TriStateCheckbox(
					state = isBookmarked?.let { ToggleableState(it) } ?: ToggleableState.Indeterminate,
					onClick = null,
				)
				Spacer(Modifier.width(12.dp))
				Text(
					text = stringResource(if (viewModel.manga.size == 1) R.string.tmk_bookmark_title else R.string.tmk_bookmark_titles),
					style = MaterialTheme.typography.bodyLarge,
					fontWeight = if (isBookmarked == true) FontWeight.Medium else FontWeight.Normal,
					color = if (isBookmarked == true) colors.primary else colors.onSurface,
					modifier = Modifier.weight(1f),
				)
				RowIcon(R.drawable.ic_bookmark)
			}

			content.forEach { model ->
				when (model) {
					is LoadingState -> Box(
						modifier = Modifier
							.fillMaxWidth()
							.padding(16.dp),
						contentAlignment = Alignment.Center,
					) {
						LoadingIndicator()
					}

					is EmptyState -> Text(
						text = stringResource(model.textPrimary),
						style = MaterialTheme.typography.bodySmall,
						color = colors.onSurfaceVariant,
						modifier = Modifier
							.fillMaxWidth()
							.padding(top = 8.dp),
					)

					else -> Unit
				}
			}

			Spacer(Modifier.height(14.dp))
			Text(
				text = stringResource(R.string.tomeki_reading_status),
				style = MaterialTheme.typography.labelLarge,
				fontWeight = FontWeight.SemiBold,
				color = colors.primary,
				modifier = Modifier.padding(bottom = 8.dp, start = 2.dp),
			)
			if (remember { viewModel.manga.any { it.singleGalleryId() != null } }) {
				val complete = remember { mutableStateOf(settings.completeSingleGalleries) }
				Row(
					modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
						.toggleable(complete.value, role = Role.Checkbox) {
							settings.completeSingleGalleries = it
							complete.value = it
						},
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Checkbox(checked = complete.value, onCheckedChange = null)
					Text(stringResource(R.string.progress_also), style = MaterialTheme.typography.bodyMedium)
				}
			}
			if (undoAvailable) androidx.compose.material3.TextButton(onClick = viewModel::undoStatus) {
				Text(stringResource(R.string.bulk_status_undo))
			}
			StatusPicker(trackingStatus.value) { next ->
				if (viewModel.manga.size > 1) preview.value = next
				else viewModel.toggleTrackingStatus(next.status)
				haptic(HapticEffect.CONFIRM)
			}
			if (trackingStatus.value != null || viewModel.manga.size > 1) {
				TextButton(onClick = {
					if (viewModel.manga.size > 1) clearing.value = true else viewModel.clearStatus()
				}) {
					Text(stringResource(clearLabel))
				}
			}
		}
	}

	@Composable
	private fun StatusPicker(current: ScrobblingStatus?, select: (StatusChoice) -> Unit) {
		val colors = MaterialTheme.colorScheme
		BoxWithConstraints(Modifier.fillMaxWidth()) {
			val cols = if (maxWidth < 240.dp || LocalDensity.current.fontScale > 1.3f) 1 else 2
			Column(
				modifier = Modifier.fillMaxWidth().selectableGroup(),
				verticalArrangement = Arrangement.spacedBy(8.dp),
			) {
				for (row in remember(cols) { statusRows.chunked(cols) }) {
					Row(
						modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
						horizontalArrangement = Arrangement.spacedBy(8.dp),
					) {
						for (entry in row) {
							val selected = entry.status == current
							val foreground by animateColorAsState(
								if (selected) colors.onPrimary else colors.onSurface,
								TomekiMotion.select(), label = "Status text",
							)
							val background by animateColorAsState(
								if (selected) colors.primary else colors.surfaceContainerHigh,
								TomekiMotion.select(), label = "Reading status",
							)
							Surface(
								color = background,
								contentColor = foreground,
								shape = RoundedCornerShape(12.dp),
								modifier = Modifier.weight(1f).fillMaxHeight().pressFeedback(),
							) {
								Row(
									modifier = Modifier.heightIn(min = 48.dp)
										.selectable(selected, role = Role.RadioButton) { if (!selected) select(entry) }
										.padding(horizontal = 10.dp, vertical = 8.dp),
									verticalAlignment = Alignment.CenterVertically,
									horizontalArrangement = Arrangement.spacedBy(8.dp),
								) {
									Icon(painterResource(if (selected) R.drawable.ic_check else entry.icon),
										contentDescription = null, modifier = Modifier.size(20.dp))
									Text(stringResource(entry.label), style = MaterialTheme.typography.labelLarge)
								}
							}
						}
					}
				}
			}
		}
	}

	/** Ticked = holds every picked manga; a dash marks a category that holds only some of them. */
	@Composable
	private fun CategoryRow(item: MangaCategoryItem, index: Int, count: Int) {
		val colors = MaterialTheme.colorScheme
		val isTracked = item.isTrackerEnabled && item.category.isTrackingEnabled
		val isHidden = !item.category.isVisibleInLibrary
		val checked = item.checkedState == MaterialCheckBox.STATE_CHECKED
		ExpressiveOptionGroupItem(
			index = index,
			count = count,
			onClick = { viewModel.setChecked(item.category.id, !checked) },
		) {
			TriStateCheckbox(
				state = when (item.checkedState) {
					MaterialCheckBox.STATE_CHECKED -> ToggleableState.On
					MaterialCheckBox.STATE_INDETERMINATE -> ToggleableState.Indeterminate
					else -> ToggleableState.Off
				},
				onClick = null,
			)
			Spacer(Modifier.width(12.dp))
			Text(
				text = item.category.title,
				style = MaterialTheme.typography.bodyLarge,
				fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal,
				color = if (checked) colors.primary else colors.onSurface,
				modifier = Modifier.weight(1f),
			)
			if (isTracked) RowIcon(R.drawable.ic_notification)
			if (isHidden) RowIcon(R.drawable.ic_eye_off)
		}
	}

	@Composable
	private fun RowIcon(@DrawableRes resId: Int) {
		Icon(
			painter = painterResource(resId),
			contentDescription = null,
			tint = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier
				.padding(start = 6.dp)
				.size(18.dp),
		)
	}
}
