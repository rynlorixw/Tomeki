package org.koitharu.kotatsu.favourites.ui.list

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.MangaGridModel

@Composable
internal fun ShelfStatusPager(
	model: FavouritesListViewModel,
	cacheWindow: LazyLayoutCacheWindow,
	enabled: Boolean,
	onChooser: () -> Unit,
	onEmptyAction: () -> Unit,
	grid: @Composable (List<ListModel>, LazyGridState, Boolean) -> Unit,
) {
	val tabs = model.statusTabs
	val filters by model.appliedFilterOptions.collectAsStateWithLifecycle()
	val selected = model.statusPage(filters)
	val pager = rememberPagerState(initialPage = selected) { tabs.size }
	val scope = rememberCoroutineScope()
	val haptic = rememberHapticEffect()
	// Presets, reset and the counts dialog can change the status from outside the pager.
	LaunchedEffect(selected) {
		if (pager.settledPage != selected) pager.animateScrollToPage(selected)
	}
	LaunchedEffect(pager) {
		snapshotFlow { pager.settledPage }.drop(1).collect { page ->
			if (model.statusPage(model.appliedFilterOptions.value) != page) model.toggleFilterOption(tabs[page])
		}
	}
	val view = LocalView.current
	val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
	val colors = MaterialTheme.colorScheme
	// Some palettes use a pale primary for filled buttons. Keep the hue, but give
	// unfilled labels and their arrow enough contrast against the library surface.
	val selectedInk = remember(colors) {
		val surface = colors.surface.copy(alpha = 1f).toArgb()
		val accent = colors.primary.toArgb()
		val ink = colors.onSurface.toArgb()
		val tint = (0..10).firstNotNullOfOrNull { step ->
			ColorUtils.blendARGB(accent, ink, step / 10f).takeIf {
				ColorUtils.calculateContrast(it, surface) >= 4.5
			}
		}
		Color(tint ?: ink)
	}
	Column(Modifier.fillMaxSize()) {
		Row(
			modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			tabs.forEachIndexed { index, option ->
				val active = pager.currentPage == index
				val tabColor by androidx.compose.animation.animateColorAsState(
					if (active) selectedInk else colors.onSurfaceVariant,
					org.koitharu.kotatsu.core.ui.motion.TomekiMotion.select(), label = "Shelf status",
				)
				val requester = remember { BringIntoViewRequester() }
				LaunchedEffect(active) { if (active) requester.bringIntoView() }
				val label = when (option) {
					ListFilterOption.All -> R.string.all_favourites
					ListFilterOption.Downloaded -> R.string.downloaded
					else -> option.titleResId
				}
				Box(
					Modifier.bringIntoViewRequester(requester)
						.selectable(active, enabled = enabled, role = Role.Tab) {
							haptic(HapticEffect.CONFIRM)
							scope.launch { pager.animateScrollToPage(index) }
						}
						.heightIn(min = 48.dp).padding(horizontal = 14.dp),
					contentAlignment = Alignment.Center,
				) {
					Text(stringResource(label), style = MaterialTheme.typography.titleSmall, color = tabColor,
						textDecoration = if (active) androidx.compose.ui.text.style.TextDecoration.Underline else null)
				}
				if (option == ListFilterOption.All) {
					IconButton(
						onClick = { haptic(HapticEffect.CONFIRM); onChooser() },
						enabled = enabled,
						colors = IconButtonDefaults.iconButtonColors(contentColor = tabColor),
					) {
						Icon(painterResource(R.drawable.ic_expand_more), stringResource(R.string.tmk_shelf_all_statuses))
					}
				}
			}
		}
		HorizontalPager(
			state = pager,
			userScrollEnabled = enabled,
			modifier = Modifier.fillMaxSize().pointerInput(pager, rtl) {
				// The outer category ViewPager2 may take over at either end of the status list.
				awaitEachGesture {
					val down = awaitFirstDown(requireUnconsumed = false)
					view.parent?.requestDisallowInterceptTouchEvent(true)
					while (true) {
						val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
						if (!change.pressed) break
						val dx = change.position.x - down.position.x
						if (kotlin.math.abs(dx) < viewConfiguration.touchSlop) continue
						val forward = (dx < 0) != rtl
						val canPage = if (forward) pager.canScrollForward else pager.canScrollBackward
						if (!canPage) view.parent?.requestDisallowInterceptTouchEvent(false)
						break
					}
				}
			},
		) { index ->
			// Preserve each page's anchor even while its Room subscription restarts.
			val gridState = rememberLazyGridState(cacheWindow = cacheWindow)
			val models by model.pageContent(index).collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
			val current = selected == index
			when (val last = models.lastOrNull()) {
				is MangaGridModel -> grid(models, gridState, current)
				is EmptyState -> Column(
					Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
					verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
					horizontalAlignment = Alignment.CenterHorizontally,
				) {
					Icon(painterResource(last.icon), null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
					Text(
						stringResource(last.textPrimary),
						style = MaterialTheme.typography.titleMedium,
						color = MaterialTheme.colorScheme.onSurface,
						textAlign = TextAlign.Center,
					)
					Text(
						stringResource(last.textSecondary),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						textAlign = TextAlign.Center,
					)
					Button(onClick = onEmptyAction, enabled = current) { Text(stringResource(last.actionStringRes)) }
				}
				else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
			}
		}
	}
}
