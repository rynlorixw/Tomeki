package org.koitharu.kotatsu.settings.nav

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.core.ui.dialog.DialogCornerAction
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveOptionGroupItem
import org.koitharu.kotatsu.core.ui.dialog.showComposeDialog
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.main.ui.nav.rememberAnyDrawablePainter
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.nav.model.NavItemAddModel
import org.koitharu.kotatsu.settings.nav.model.NavItemConfigModel

@AndroidEntryPoint
class NavConfigFragment : BaseComposeSettingsFragment(R.string.main_screen_sections) {

	private val viewModel by viewModels<NavConfigViewModel>()

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			KurohaTheme {
				val models by viewModel.content.collectAsState()
				val activeItems = models.filterIsInstance<NavItemConfigModel>()
				val addModel = models.filterIsInstance<NavItemAddModel>().firstOrNull()
				NavConfigScreen(
					items = activeItems,
					canAdd = addModel?.canAdd == true && viewModel.availableItems.isNotEmpty(),
					onMoveUp = { index ->
						if (index > 0) viewModel.reorder(index, index - 1)
					},
					onMoveDown = { index ->
						if (index < activeItems.lastIndex) viewModel.reorder(index, index + 1)
					},
					onRemove = { item -> viewModel.removeItem(item) },
					onAddClick = { showAddSectionDialog() },
				)
			}
		}
	}

	override fun onResume() {
		super.onResume()
		activity?.setTitle(R.string.main_screen_sections)
	}

	private fun showAddSectionDialog() {
		val items = viewModel.availableItems
		if (items.isEmpty()) return
		showComposeDialog(requireContext()) { dismiss ->
			ExpressiveDialogCard(
				icon = painterResource(R.drawable.ic_add),
				title = stringResource(R.string.add),
				cornerAction = DialogCornerAction(
					icon = painterResource(R.drawable.ic_close),
					label = stringResource(android.R.string.cancel),
					onClick = dismiss,
				),
			) {
				items.forEachIndexed { index, item ->
					ExpressiveOptionGroupItem(
						index = index,
						count = items.size,
						onClick = {
							dismiss()
							viewModel.addItem(item)
						},
					) {
						Icon(
							painter = rememberAnyDrawablePainter(item.icon),
							contentDescription = null,
							tint = MaterialTheme.colorScheme.onSurfaceVariant,
						)
						Spacer(Modifier.width(16.dp))
						Text(
							text = stringResource(item.title),
							style = MaterialTheme.typography.bodyLarge,
							modifier = Modifier.weight(1f),
						)
					}
				}
			}
		}
	}
}

@Composable
private fun NavConfigScreen(
	items: List<NavItemConfigModel>,
	canAdd: Boolean,
	onMoveUp: (Int) -> Unit,
	onMoveDown: (Int) -> Unit,
	onRemove: (NavItem) -> Unit,
	onAddClick: () -> Unit,
) {
	val haptic = rememberHapticEffect()
	SettingsScaffold {
		item {
			SettingsGroup(title = stringResource(R.string.main_screen_sections)) {
				items.forEachIndexed { index, model ->
					item { pos ->
						NavSectionRow(
							model = model,
							shape = pos.shape,
							canMoveUp = index > 0,
							canMoveDown = index < items.lastIndex,
							canRemove = items.size > 1,
							onMoveUp = {
								haptic(HapticEffect.LIGHT_CLICK)
								onMoveUp(index)
							},
							onMoveDown = {
								haptic(HapticEffect.LIGHT_CLICK)
								onMoveDown(index)
							},
							onRemove = {
								haptic(HapticEffect.LIGHT_CLICK)
								onRemove(model.item)
							},
						)
					}
				}
				if (canAdd) {
					item { pos ->
						NavAddRow(
							shape = pos.shape,
							onClick = {
								haptic(HapticEffect.LIGHT_CLICK)
								onAddClick()
							},
						)
					}
				}
			}
		}
		item { Spacer(Modifier.height(12.dp).fillMaxWidth()) }
		item {
			Surface(
				shape = RoundedCornerShape(24.dp),
				color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
				modifier = Modifier.fillMaxWidth(),
			) {
				Row(
					modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Icon(
						painter = painterResource(R.drawable.ic_info),
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onSecondaryContainer,
						modifier = Modifier.size(20.dp),
					)
					Spacer(Modifier.width(12.dp))
					Text(
						text = stringResource(R.string.main_screen_sections_hint),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSecondaryContainer,
					)
				}
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
	}
}

@Composable
private fun NavSectionRow(
	model: NavItemConfigModel,
	shape: Shape,
	canMoveUp: Boolean,
	canMoveDown: Boolean,
	canRemove: Boolean,
	onMoveUp: () -> Unit,
	onMoveDown: () -> Unit,
	onRemove: () -> Unit,
) {
	Surface(
		shape = shape,
		color = MaterialTheme.colorScheme.surfaceContainer,
		modifier = Modifier.fillMaxWidth(),
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(
				painter = rememberAnyDrawablePainter(model.item.icon),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.primary,
				modifier = Modifier.size(24.dp),
			)
			Spacer(Modifier.width(16.dp))
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = stringResource(model.item.title),
					style = MaterialTheme.typography.bodyLarge,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
				if (model.disabledHintResId != 0) {
					Text(
						text = stringResource(model.disabledHintResId),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
					)
				}
			}
			IconButton(
				onClick = onMoveUp,
				enabled = canMoveUp,
				modifier = Modifier
					.size(36.dp)
					.alpha(if (canMoveUp) 1f else 0.3f),
			) {
				Icon(
					painter = painterResource(R.drawable.ic_arrow_up),
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.size(18.dp),
				)
			}
			IconButton(
				onClick = onMoveDown,
				enabled = canMoveDown,
				modifier = Modifier
					.size(36.dp)
					.alpha(if (canMoveDown) 1f else 0.3f),
			) {
				Icon(
					painter = painterResource(R.drawable.ic_expand_more),
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.size(18.dp),
				)
			}
			IconButton(
				onClick = onRemove,
				enabled = canRemove,
				modifier = Modifier
					.size(36.dp)
					.alpha(if (canRemove) 1f else 0.3f),
			) {
				Icon(
					painter = painterResource(R.drawable.ic_close),
					contentDescription = stringResource(R.string.remove),
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.size(18.dp),
				)
			}
		}
	}
}

@Composable
private fun NavAddRow(
	shape: Shape,
	onClick: () -> Unit,
) {
	Surface(
		shape = shape,
		color = MaterialTheme.colorScheme.surfaceContainer,
		modifier = Modifier
			.fillMaxWidth()
			.clip(shape)
			.clickable(onClick = onClick),
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 16.dp, vertical = 14.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(
				painter = painterResource(R.drawable.ic_add),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.primary,
				modifier = Modifier.size(24.dp),
			)
			Spacer(Modifier.width(16.dp))
			Text(
				text = stringResource(R.string.add),
				style = MaterialTheme.typography.bodyLarge,
				color = MaterialTheme.colorScheme.primary,
			)
		}
	}
}
