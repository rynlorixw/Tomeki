package org.koitharu.kotatsu.list.ui.adapter

import org.koitharu.kotatsu.core.ui.motion.pressFeedback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hannesdorfmann.adapterdelegates4.dsl.adapterDelegateViewBinding
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.databinding.ItemQuickFilterBinding
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.QuickFilter
import org.koitharu.kotatsu.settings.compose.KurohaTheme

fun quickFilterAD(
	listener: QuickFilterClickListener,
) = adapterDelegateViewBinding<QuickFilter, ListModel, ItemQuickFilterBinding>(
	{ layoutInflater, parent -> ItemQuickFilterBinding.inflate(layoutInflater, parent, false) },
) {
	var currentItems by mutableStateOf<List<ChipsView.ChipModel>>(emptyList())
	var currentSortChips by mutableStateOf<List<QuickFilter.SortChipModel>>(emptyList())

	binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
	binding.composeView.setContent {
		KurohaTheme {
			QuickFilterRow(listener, currentItems, currentSortChips)
		}
	}

	bind {
		currentItems = item.items
		currentSortChips = item.sortChips
	}
}

@androidx.compose.runtime.Composable
internal fun QuickFilterRow(
	listener: QuickFilterClickListener,
	currentItems: List<ChipsView.ChipModel>,
	currentSortChips: List<QuickFilter.SortChipModel>,
) {
	val colors = MaterialTheme.colorScheme
	val shelf = listener is org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment
	val haptic = rememberHapticEffect()
	LazyRow(
		horizontalArrangement = Arrangement.spacedBy(8.dp),
		contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
		modifier = Modifier
			.fillMaxWidth()
			.padding(bottom = 2.dp),
	) {
		itemsIndexed(
			items = currentSortChips,
			contentType = { _, _ -> "sort" },
			key = { index, chip -> "sort:$index:${chip.primary.name}" },
		) { _, chip ->
			val baseLabel = stringResource(chip.labelResId)
			val label = when {
				chip.isReverseSelected && chip.reverseDir.isNotEmpty() -> "$baseLabel ${chip.reverseDir}"
				chip.isPrimarySelected && chip.primaryDir.isNotEmpty() -> "$baseLabel ${chip.primaryDir}"
				else -> baseLabel
			}
			FilterChip(
				modifier = Modifier.pressFeedback(),
				selected = chip.isSelected,
				onClick = {
					haptic(HapticEffect.CONFIRM)
					listener.onSortOptionClick(chip.nextOrder())
				},
				label = {
					Text(
						text = label,
						fontWeight = FontWeight.Medium,
					)
				},
				shape = RoundedCornerShape(50),
				colors = FilterChipDefaults.filterChipColors(
					containerColor = if (shelf) androidx.compose.ui.graphics.Color.Transparent else colors.surfaceContainer,
					labelColor = colors.onSurfaceVariant,
					selectedContainerColor = if (shelf) colors.secondaryContainer else colors.primary,
					selectedLabelColor = if (shelf) colors.onSecondaryContainer else colors.onPrimary,
					selectedLeadingIconColor = colors.onPrimary,
				),
				border = null,
			)
		}
		itemsIndexed(
			items = currentItems,
			contentType = { _, _ -> "filter" },
			key = { index, chip ->
				val optKey = when (val opt = chip.data as? ListFilterOption) {
					is ListFilterOption.Source -> "source:${opt.mangaSource.name}"
					is ListFilterOption.Tag -> "tag:${opt.tagId}"
					is ListFilterOption.TagTitle -> "tag_title:${opt.titleText}"
					is ListFilterOption.ContentType -> "type:${opt.contentType.name}"
					is ListFilterOption.TrackingStatus -> "tracking:${opt.status.name}"
					null -> "chip:${chip.titleResId}:${chip.title}"
					else -> "${opt.groupKey}:${opt.titleResId}:${opt.titleText}"
				}
				"$index:$optKey"
			},
		) { _, chip ->
			val label = chip.title?.toString()
				?: chip.titleResId.takeIf { it != 0 }?.let { stringResource(it) }
				?: ""
			FilterChip(
				modifier = Modifier.pressFeedback(),
				selected = chip.isChecked,
				onClick = {
					haptic(HapticEffect.CONFIRM)
					(chip.data as? ListFilterOption)?.let(listener::onFilterOptionClick)
				},
				label = {
					Text(
						text = if (chip.counter > 0) "$label (${chip.counter})" else label,
						fontWeight = FontWeight.Medium,
					)
				},
				trailingIcon = if (chip.titleResId == R.string.tmk_shelf_all_statuses) {
					{ Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(18.dp)) }
				} else null,
				leadingIcon = if (!shelf && chip.icon != 0) {
					{
						Icon(
							painter = painterResource(chip.icon),
							contentDescription = null,
							modifier = Modifier.size(18.dp),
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
