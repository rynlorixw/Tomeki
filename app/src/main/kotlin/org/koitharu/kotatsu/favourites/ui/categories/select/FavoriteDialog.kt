package org.koitharu.kotatsu.favourites.ui.categories.select

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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

	@OptIn(ExperimentalLayoutApi::class)
	@Composable
	override fun Content() {
		val context = LocalContext.current
		val colors = MaterialTheme.colorScheme
		val haptic = rememberHapticEffect()
		val content by viewModel.content.collectAsState()
		val isBookmarked by viewModel.isBookmarked.collectAsState()
		val trackingStatus by viewModel.trackingStatus.collectAsState()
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
				onClick = {
					haptic(HapticEffect.CONFIRM)
					viewModel.setBookmarked(!isBookmarked)
				},
			) {
				Checkbox(
					checked = isBookmarked,
					onCheckedChange = null,
				)
				Spacer(Modifier.width(12.dp))
				Text(
					text = stringResource(R.string.bookmarks),
					style = MaterialTheme.typography.bodyLarge,
					fontWeight = if (isBookmarked) FontWeight.Medium else FontWeight.Normal,
					color = if (isBookmarked) colors.primary else colors.onSurface,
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
			val statusOptions = remember {
				listOf(
					ScrobblingStatus.READING to R.string.status_reading,
					ScrobblingStatus.PLANNED to R.string.tomeki_plan_to_read,
					ScrobblingStatus.COMPLETED to R.string.status_completed,
					ScrobblingStatus.ON_HOLD to R.string.status_on_hold,
					ScrobblingStatus.RE_READING to R.string.status_re_reading,
					ScrobblingStatus.DROPPED to R.string.status_dropped,
				)
			}
			Surface(
				color = colors.surfaceContainerLow,
				shape = RoundedCornerShape(18.dp),
				modifier = Modifier.fillMaxWidth(),
			) {
				FlowRow(
					horizontalArrangement = Arrangement.spacedBy(8.dp),
					verticalArrangement = Arrangement.spacedBy(6.dp),
					modifier = Modifier
						.fillMaxWidth()
						.padding(12.dp),
				) {
					statusOptions.forEach { (status, labelRes) ->
						val selected = trackingStatus == status
						FilterChip(
							selected = selected,
							onClick = {
								haptic(HapticEffect.CONFIRM)
								viewModel.setTrackingStatus(if (selected) null else status)
							},
							label = {
								Text(
									text = stringResource(labelRes),
									fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
								)
							},
							leadingIcon = if (selected) {
								{
									Icon(
										painter = painterResource(R.drawable.ic_check),
										contentDescription = null,
										modifier = Modifier.size(16.dp),
									)
								}
							} else {
								null
							},
							shape = RoundedCornerShape(50),
							colors = FilterChipDefaults.filterChipColors(
								containerColor = colors.surfaceContainer,
								labelColor = colors.onSurfaceVariant,
								selectedContainerColor = colors.primary,
								selectedLabelColor = colors.onPrimary,
								selectedLeadingIconColor = colors.onPrimary,
							),
							border = null,
						)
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
