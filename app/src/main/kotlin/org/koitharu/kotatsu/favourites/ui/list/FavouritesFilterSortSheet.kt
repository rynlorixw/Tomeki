package org.koitharu.kotatsu.favourites.ui.list

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.bundleOf
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.core.ui.sheet.SheetRows
import org.koitharu.kotatsu.core.util.ext.consume
import org.koitharu.kotatsu.databinding.SheetListModeBinding
import org.koitharu.kotatsu.list.ui.GridColumns
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import org.koitharu.kotatsu.settings.compose.PreviewChoiceRow
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SliderSettingsItem
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.listModePreviewOptions
import javax.inject.Inject

@AndroidEntryPoint
class FavouritesFilterSortSheet : BaseAdaptiveSheet<SheetListModeBinding>() {

	@Inject
	lateinit var settings: AppSettings

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = SheetListModeBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: SheetListModeBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		binding.composeView.setContent {
			KurohaTheme {
				SheetRows {
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = SheetContentPadding)
							.padding(top = 12.dp, bottom = 16.dp),
					) {
						DisplayTab()
					}
				}
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		viewBinding?.scrollView?.updatePadding(
			bottom = insets.getInsets(typeMask).bottom,
		)
		return insets.consume(v, typeMask, bottom = true)
	}

	@Composable
	private fun DisplayTab() {
		var mode by remember { mutableStateOf(settings.favoritesListMode) }
		var isTitleOverCover by remember { mutableStateOf(settings.isTitleOverCover) }
		var isGridSpacingIncreased by remember { mutableStateOf(settings.isGridSpacingIncreased) }
		val gridWidth = remember { GridColumns.referenceWidth(resources) }
		val maxColumns = remember { GridColumns.maxColumns(resources, gridWidth) }
		var columns by remember {
			mutableIntStateOf(GridColumns.columnsFor(resources, gridWidth, settings.gridSize / 100f))
		}

		SettingsGroup(title = stringResource(R.string.list_mode)) {
			item {
				PreviewChoiceRow(
					options = listModePreviewOptions(LIST_MODES.map { stringResource(it.second) }),
					selectedIndex = LIST_MODES.indexOfFirst { it.first == mode }.coerceAtLeast(0),
					onSelected = { index ->
						val value = LIST_MODES[index].first
						mode = value
						settings.favoritesListMode = value
					},
				)
			}
		}

		val isGridMode = mode == ListMode.GRID || mode == ListMode.COVER_ONLY
		SettingsGroup(title = stringResource(R.string.grid)) {
			item { pos ->
				SliderSettingsItem(
					title = stringResource(R.string.grid_size),
					value = maxColumns + 1 - columns,
					valueFrom = 1,
					valueTo = maxColumns,
					stepSize = 1,
					valueLabel = { position ->
						val count = maxColumns + 1 - position
						resources.getQuantityString(R.plurals.items_per_row, count, count)
					},
					onValueChange = { position ->
						val count = maxColumns + 1 - position
						if (count != columns) {
							columns = count
							settings.gridSize = GridColumns.gridSizeFor(resources, gridWidth, count)
						}
					},
					icon = R.drawable.ic_grid,
					shape = pos.shape,
					enabled = isGridMode,
				)
			}
			item { pos ->
				SwitchSettingsItem(
					title = stringResource(R.string.title_over_cover),
					checked = isTitleOverCover,
					onCheckedChange = {
						isTitleOverCover = it
						settings.isTitleOverCover = it
					},
					icon = R.drawable.ic_title,
					shape = pos.shape,
					enabled = isGridMode,
				)
			}
			item { pos ->
				SwitchSettingsItem(
					title = stringResource(R.string.increase_cover_spacing),
					checked = isGridSpacingIncreased,
					onCheckedChange = {
						isGridSpacingIncreased = it
						settings.isGridSpacingIncreased = it
					},
					icon = R.drawable.ic_images,
					shape = pos.shape,
					enabled = isGridMode,
				)
			}
		}
	}

	companion object {
		const val TAB_DISPLAY = 0
		private const val ARG_INITIAL_TAB = "initial_tab"

		private val LIST_MODES = listOf(
			ListMode.LIST to R.string.compact,
			ListMode.DETAILED_LIST to R.string.details,
			ListMode.GRID to R.string.grid,
			ListMode.COVER_ONLY to R.string.cover_only,
		)

		fun newInstance(initialTab: Int = TAB_DISPLAY) = FavouritesFilterSortSheet().apply {
			arguments = bundleOf(ARG_INITIAL_TAB to initialTab)
		}
	}
}
