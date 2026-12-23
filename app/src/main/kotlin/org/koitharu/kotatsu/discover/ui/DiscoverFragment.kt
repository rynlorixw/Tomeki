package org.koitharu.kotatsu.discover.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.IconButton
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.MenuProvider
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import com.google.android.material.slider.TickVisibilityMode
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.titleResId
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.BaseListAdapter
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.list.OnListItemClickListener
import org.koitharu.kotatsu.core.ui.util.RecyclerViewOwner
import org.koitharu.kotatsu.core.ui.util.SpanSizeResolver
import org.koitharu.kotatsu.core.ui.widgets.TipView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.ui.menu.MenuPopup
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.consumeAllSystemBarsInsets
import org.koitharu.kotatsu.core.util.ext.findActivity
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.core.util.ext.setValueRounded
import org.koitharu.kotatsu.core.util.ext.systemBarsInsets
import org.koitharu.kotatsu.core.util.progress.IntPercentLabelFormatter
import org.koitharu.kotatsu.databinding.FragmentDiscoverBinding
import org.koitharu.kotatsu.discover.domain.DiscoverWindow
import org.koitharu.kotatsu.explore.ui.SourcesActivity
import org.koitharu.kotatsu.list.ui.adapter.ListItemType
import org.koitharu.kotatsu.list.ui.adapter.ListStateHolderListener
import org.koitharu.kotatsu.list.ui.adapter.TypedListSpacingDecoration
import org.koitharu.kotatsu.list.ui.adapter.emptyHintAD
import org.koitharu.kotatsu.list.ui.adapter.listHeaderAD
import org.koitharu.kotatsu.list.ui.adapter.loadingStateAD
import org.koitharu.kotatsu.list.ui.adapter.mangaGridItemAD
import org.koitharu.kotatsu.list.ui.adapter.tipAD
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.list.ui.size.DynamicItemSizeResolver
import org.koitharu.kotatsu.list.ui.size.StaticItemSizeResolver
import org.koitharu.kotatsu.main.ui.dashboard.DashboardHeading
import org.koitharu.kotatsu.browser.BrowserActivity
import androidx.compose.material3.OutlinedButton
import org.koitharu.kotatsu.main.ui.owners.BottomNavOwner
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import javax.inject.Inject
import kotlin.math.roundToInt

private const val MAX_POOLED_COVERS = 24

@AndroidEntryPoint
class DiscoverFragment :
	BaseFragment<FragmentDiscoverBinding>(),
	RecyclerViewOwner,
	ListStateHolderListener,
	OnListItemClickListener<MangaListModel>,
	TipView.OnButtonClickListener {

	@Inject
	lateinit var settings: AppSettings

	private val viewModel by viewModels<DiscoverViewModel>()
	private var pages: List<RecyclerView> = emptyList()
	private val columnResolvers = ArrayList<SpanSizeResolver>(DiscoverTab.entries.size)

	override val recyclerView: RecyclerView?
		get() = viewBinding?.pager?.currentItem?.let(pages::getOrNull)

	override fun onCreateViewBinding(inflater: LayoutInflater, container: ViewGroup?) =
		FragmentDiscoverBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: FragmentDiscoverBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		pages = DiscoverTab.entries.map { createPage(it) }
		with(binding.pager) {
			offscreenPageLimit = 1
			adapter = PagesAdapter(pages)
			setCurrentItem(viewModel.tab.value.ordinal, false)
			registerOnPageChangeCallback(
				object : ViewPager2.OnPageChangeCallback() {
					override fun onPageSelected(position: Int) {
						viewModel.setTab(DiscoverTab.entries[position])
					}
				},
			)
		}
		binding.filterBar.apply {
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				KurohaTheme {
					val state by viewModel.chips.collectAsStateWithLifecycle()
					Column {
						DiscoverFilterBar(
							state = state,
							onSelectTab = { tab ->
								viewBinding?.pager?.setCurrentItem(tab.ordinal, true)
							},
							onApply = { selection ->
								viewModel.applyFilters(selection)
								feedback(R.string.tmk_filters_applied)
							},
						)
					}
				}
			}
		}
		settings.observeAsFlow(AppSettings.KEY_GRID_SIZE_DISCOVER) { gridSizeDiscover }.observe(viewLifecycleOwner) {
			val width = getColumnWidth()
			columnResolvers.forEach { it.minItemWidth = width }
		}
		viewModel.onOpenManga.observeEvent(viewLifecycleOwner, router::openDetails)
		viewModel.onOpenSearch.observeEvent(viewLifecycleOwner) { router.openSearch(it) }
		addMenuProvider(DiscoverMenuProvider())
		viewModel.hasDismissals.observe(viewLifecycleOwner) { activity?.invalidateOptionsMenu() }
	}

	fun openSmartSearch() {
		startActivity(Intent(requireContext(), BrowserActivity::class.java)
			.putExtra(BrowserActivity.SMART, true)
			.putStringArrayListExtra(BrowserActivity.TITLES, viewModel.knownTitles()))
	}

	override fun onDestroyView() {
		requireViewBinding().pager.adapter = null
		pages = emptyList()
		columnResolvers.clear()
		super.onDestroyView()
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.systemBarsInsets
		val padding = v.resources.getDimensionPixelOffset(R.dimen.list_spacing_normal)
		pages.forEach { it.setPadding(bars.left + padding, padding, bars.right + padding, bars.bottom + padding) }
		return insets.consumeAllSystemBarsInsets()
	}

	override fun onResume() {
		super.onResume()
		viewModel.onScreenResumed()
	}

	override fun onItemClick(item: MangaListModel, view: View) = viewModel.openManga(item.manga)

	override fun onItemLongClick(item: MangaListModel, view: View): Boolean {
		offerDismiss(item.manga, view)
		return true
	}

	private fun offerDismiss(manga: Manga, anchor: View) {
		val popup = MenuPopup(anchor)
		popup.setForceShowIcon(true)
		popup.menu.add(R.string.tomeki_add_to_library)
			.setIcon(R.drawable.ic_add)
			.setOnMenuItemClickListener {
				if (manga.source == org.koitharu.kotatsu.core.model.UnknownMangaSource) router.openSearch(manga.title)
				else router.showFavoriteDialog(manga)
				true
			}
		popup.menu.add(R.string.not_interested)
			.setIcon(R.drawable.ic_disable)
			.setOnMenuItemClickListener {
				dismissWithUndo(manga)
				true
			}
		popup.show()
	}

	private fun dismissWithUndo(manga: Manga) {
		val key = viewModel.dismiss(manga)
		val host = viewBinding?.root ?: return
		val snackbar = Snackbar.make(host, R.string.removed_from_suggestions, Snackbar.LENGTH_LONG)
		(host.context.findActivity() as? BottomNavOwner)?.let { snackbar.anchorView = it.bottomNav }
		snackbar.setAction(R.string.undo) { viewModel.undoDismiss(key) }
		snackbar.show()
	}

	override fun onPrimaryButtonClick(tipView: TipView) = viewModel.closeTip()

	override fun onSecondaryButtonClick(tipView: TipView) = Unit

	override fun onRetryClick(error: Throwable) = viewModel.refresh()

	override fun onEmptyActionClick() = router.openManageSources()

	private fun createPage(tab: DiscoverTab): RecyclerView {
		val rowSize = StaticItemSizeResolver(resources.getDimensionPixelSize(R.dimen.smaller_grid_width))
		val coverPool = RecyclerView.RecycledViewPool().apply {
			setMaxRecycledViews(ListItemType.MANGA_GRID.ordinal, MAX_POOLED_COVERS)
		}
		val gridSize = DynamicItemSizeResolver(
			resources = resources,
			lifecycleOwner = viewLifecycleOwner,
			settings = settings,
			adjustWidth = false,
			sizeKey = AppSettings.KEY_GRID_SIZE_DISCOVER,
			sizeOf = { it.gridSizeDiscover },
		)
		val listAdapter = BaseListAdapter<ListModel>()
			.addDelegate(ListItemType.DISCOVER_RANKED, discoverRankedAD(viewModel::openManga, ::offerDismiss, ::dismissWithUndo))
			.addDelegate(ListItemType.DISCOVER_ROW, discoverRowAD(rowSize, coverPool, { router.openSuggestions() }, this) { item, _ -> dismissWithUndo(item.manga) })
			.addDelegate(ListItemType.FOOTER_LOADING, discoverPlaceholderAD())
			.addDelegate(ListItemType.MANGA_GRID, mangaGridItemAD(gridSize, this) { item, _ -> dismissWithUndo(item.manga) })
			.addDelegate(ListItemType.HEADER, listHeaderAD(null))
			.addDelegate(ListItemType.HINT_EMPTY, emptyHintAD(this))
			.addDelegate(ListItemType.TIP, tipAD(this))
			.addDelegate(ListItemType.STATE_LOADING, loadingStateAD())
		val page = RecyclerView(requireContext())
		page.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
		page.clipToPadding = false
		page.isVerticalScrollBarEnabled = true
		page.adapter = listAdapter
		val grid = GridLayoutManager(page.context, 3)
		grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
			override fun getSpanSize(position: Int): Int = when (listAdapter.getItemViewType(position)) {
				ListItemType.MANGA_GRID.ordinal,
				ListItemType.DISCOVER_RANKED.ordinal,
				ListItemType.FOOTER_LOADING.ordinal,
					-> 1

				else -> grid.spanCount
			}
		}
		page.layoutManager = grid
		columnResolvers += SpanSizeResolver(page, getColumnWidth()).also { it.attach() }
		page.addItemDecoration(TypedListSpacingDecoration(page.context, false))
		val content = if (tab == DiscoverTab.FOR_YOU) viewModel.forYouContent else viewModel.topContent
		content.observe(viewLifecycleOwner, listAdapter)
		return page
	}

	private fun getColumnWidth(): Int {
		return (resources.getDimension(R.dimen.preferred_grid_width) * settings.gridSizeDiscover / 100f).roundToInt()
	}

	private fun showGridSizeDialog() {
		val context = requireContext()
		val slider = Slider(context).apply {
			valueFrom = 50f
			valueTo = 150f
			stepSize = 5f
			tickVisibilityMode = TickVisibilityMode.TICK_VISIBILITY_HIDDEN
			labelBehavior = LabelFormatter.LABEL_FLOATING
			setLabelFormatter(IntPercentLabelFormatter(context))
			setValueRounded(settings.gridSizeDiscover.toFloat())
			addOnChangeListener { _, value, fromUser ->
				if (fromUser) {
					settings.gridSizeDiscover = value.toInt()
				}
			}
		}
		val padding = resources.getDimensionPixelOffset(R.dimen.margin_normal)
		val container = FrameLayout(context).apply {
			setPadding(padding, padding, padding, 0)
			addView(slider)
		}
		MaterialAlertDialogBuilder(context)
			.setTitle(R.string.grid_size)
			.setView(container)
			.setPositiveButton(R.string.done, null)
			.show()
	}

	private class PagesAdapter(private val pages: List<View>) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

		override fun getItemCount() = pages.size

		override fun getItemViewType(position: Int) = position

		override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
			object : RecyclerView.ViewHolder(pages[viewType]) {}

		override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
	}

	private fun feedback(message: Int) {
		val host = viewBinding?.root ?: return
		val bar = Snackbar.make(host, message, Snackbar.LENGTH_SHORT)
		(host.context.findActivity() as? BottomNavOwner)?.let { bar.anchorView = it.bottomNav }
		bar.show()
	}

	private inner class DiscoverMenuProvider : MenuProvider {

		override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
			menuInflater.inflate(R.menu.opt_discover, menu)
			androidx.core.view.MenuCompat.setGroupDividerEnabled(menu, true)
		}

		override fun onPrepareMenu(menu: Menu) {
			menu.findItem(R.id.action_show_dismissed)?.isEnabled = viewModel.hasDismissals.value
		}

		override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
			R.id.action_by_source -> {
				startActivity(Intent(requireContext(), SourcesActivity::class.java))
				true
			}

			R.id.action_grid_size -> {
				showGridSizeDialog()
				true
			}

			R.id.action_refresh -> {
				viewModel.refresh()
				feedback(R.string.tmk_refreshing_discover)
				true
			}

			R.id.action_show_dismissed -> {
				MaterialAlertDialogBuilder(requireContext())
					.setTitle(R.string.tmk_restore_skipped)
					.setMessage(R.string.tmk_restore_skipped_body)
					.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(R.string.restore) { _, _ ->
						viewModel.clearDismissed()
						feedback(R.string.tmk_skipped_restored)
					}
					.show()
				true
			}

			else -> false
		}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoverFilterBar(
	state: DiscoverChips,
	onSelectTab: (DiscoverTab) -> Unit,
	onApply: (DiscoverSelection) -> Unit,
) {
	val cs = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	var showFilterDialog by remember { mutableStateOf(false) }

	val activeParts = buildList {
		state.filter.type?.let { add(stringResource(it.titleResId)) }
		state.filter.genre?.let { add(it) }
		if (state.tab == DiscoverTab.TOP && state.window != DiscoverWindow.WEEK) {
			add(stringResource(state.window.titleRes))
		}
	}
	val hasActiveFilters = activeParts.isNotEmpty()
	val current = DiscoverSelection(state.filter, state.window)
	val filterLabel = if (activeParts.isEmpty()) {
		stringResource(R.string.filter)
	} else {
		activeParts.joinToString(" · ")
	}

	FlowRow(
		modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
		horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start),
		verticalArrangement = Arrangement.spacedBy(4.dp),
	) {
		// Left: sleek segmented pill switcher (For you | Top)
		Surface(
			shape = CircleShape,
			color = cs.surfaceContainerHigh,
		) {
			Row(
				modifier = Modifier.padding(3.dp).selectableGroup(),
				horizontalArrangement = Arrangement.spacedBy(2.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				DiscoverTab.entries.forEach { tab ->
					val selected = tab == state.tab
					val bg by animateColorAsState(
						targetValue = if (selected) cs.primary else cs.surfaceContainerHigh,
						label = "tabSegBg",
					)
					val fg by animateColorAsState(
						targetValue = if (selected) cs.onPrimary else cs.onSurfaceVariant,
						label = "tabSegFg",
					)
					Box(
						modifier = Modifier
							.clip(CircleShape)
							.background(bg)
							.heightIn(min = 48.dp)
							.selectable(selected = selected, role = Role.Tab) {
								haptic(HapticEffect.CONFIRM)
								onSelectTab(tab)
							}
							.padding(horizontal = 14.dp, vertical = 7.dp),
						contentAlignment = Alignment.Center,
					) {
						Text(
							text = stringResource(tab.titleRes),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
							color = fg,
						)
					}
				}
			}
		}

		// Right: compact M3 Filter pill button (+ quick clear when active)
		Row(
			modifier = Modifier.heightIn(min = 54.dp),
			horizontalArrangement = Arrangement.spacedBy(6.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Surface(
				shape = CircleShape,
				color = if (hasActiveFilters) cs.primary else cs.surfaceContainerHigh,
				contentColor = if (hasActiveFilters) cs.onPrimary else cs.onSurface,
				modifier = Modifier.weight(1f, fill = false)
					.clip(CircleShape)
					.clickable(role = Role.Button) {
						haptic(HapticEffect.CONFIRM)
						showFilterDialog = true
					},
			) {
				Row(
					modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(6.dp),
				) {
					Icon(
						painter = painterResource(R.drawable.ic_filter_menu),
						contentDescription = null,
						modifier = Modifier.size(18.dp),
					)
					Text(
						text = filterLabel,
						style = MaterialTheme.typography.labelLarge,
						fontWeight = if (hasActiveFilters) FontWeight.Bold else FontWeight.Medium,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
			}

			if (hasActiveFilters) {
				IconButton(onClick = {
					haptic(HapticEffect.CONFIRM)
					onApply(current.reset(state.tab))
				}, modifier = Modifier.size(48.dp)) {
					Icon(painterResource(R.drawable.ic_close), stringResource(R.string.tmk_clear_filters))
				}
			}
		}
	}

	if (showFilterDialog) {
		DiscoverFilterDialog(
			state = state,
			onApply = onApply,
			onDismiss = { showFilterDialog = false },
		)
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoverFilterDialog(
	state: DiscoverChips,
	onApply: (DiscoverSelection) -> Unit,
	onDismiss: () -> Unit,
) {
	val cs = MaterialTheme.colorScheme
	val haptic = rememberHapticEffect()
	val initial = DiscoverSelection(state.filter, state.window)
	var draft by remember(initial, state.tab) { mutableStateOf(initial) }

	Dialog(
		onDismissRequest = onDismiss,
		properties = DialogProperties(usePlatformDefaultWidth = false),
	) {
		ExpressiveDialogCard(
			icon = painterResource(R.drawable.ic_filter_menu),
			title = stringResource(R.string.filter),
			footer = {
				FilterActions(
					resetEnabled = draft != draft.reset(state.tab),
					applyEnabled = draft != initial,
					reset = { draft = draft.reset(state.tab) },
					apply = {
						haptic(HapticEffect.CONFIRM)
						onApply(draft)
						onDismiss()
					},
				)
			},
		) {
			if (state.tab == DiscoverTab.TOP) {
				Text(
					text = stringResource(R.string.top_charts),
					style = MaterialTheme.typography.labelLarge,
					fontWeight = FontWeight.SemiBold,
					color = cs.primary,
				)
				Spacer(Modifier.height(8.dp))
				FlowRow(
					horizontalArrangement = Arrangement.spacedBy(8.dp),
					verticalArrangement = Arrangement.spacedBy(8.dp),
				) {
					DiscoverWindow.entries.forEach { w ->
						FilterPill(
							label = stringResource(w.titleRes),
							selected = w == draft.window,
							onClick = {
								haptic(HapticEffect.CONFIRM)
								draft = draft.copy(window = w)
							},
						)
					}
				}
				Spacer(Modifier.height(16.dp))
			}

			if (state.types.isNotEmpty()) {
				Text(
					text = stringResource(R.string.categories),
					style = MaterialTheme.typography.labelLarge,
					fontWeight = FontWeight.SemiBold,
					color = cs.primary,
				)
				Spacer(Modifier.height(8.dp))
				FlowRow(
					horizontalArrangement = Arrangement.spacedBy(8.dp),
					verticalArrangement = Arrangement.spacedBy(8.dp),
				) {
					state.types.forEach { type ->
						FilterPill(
							label = stringResource(type.titleResId),
							selected = type == draft.filter.type,
							onClick = {
								haptic(HapticEffect.CONFIRM)
								draft = draft.withType(type)
							},
						)
					}
				}
			}

			if (state.genres.isNotEmpty()) {
				Spacer(Modifier.height(16.dp))
				Text(
					text = stringResource(R.string.genres),
					style = MaterialTheme.typography.labelLarge,
					fontWeight = FontWeight.SemiBold,
					color = cs.primary,
				)
				Spacer(Modifier.height(8.dp))
				FlowRow(
					horizontalArrangement = Arrangement.spacedBy(8.dp),
					verticalArrangement = Arrangement.spacedBy(8.dp),
				) {
					state.genres.forEach { genre ->
						FilterPill(
							label = genre,
							selected = genre == draft.filter.genre,
							onClick = {
								haptic(HapticEffect.CONFIRM)
								draft = draft.withGenre(genre)
							},
						)
					}
				}
			}
		}
	}
}

@Composable
private fun FilterActions(resetEnabled: Boolean, applyEnabled: Boolean, reset: () -> Unit, apply: () -> Unit) {
	val shape = RoundedCornerShape(14.dp)
	val resetButton: @Composable (Modifier) -> Unit = { modifier ->
		OutlinedButton(onClick = reset, modifier = modifier.heightIn(min = 48.dp), shape = shape, enabled = resetEnabled) {
			Icon(painterResource(R.drawable.ic_restart), null, Modifier.size(18.dp))
			Spacer(Modifier.width(8.dp))
			Text(stringResource(R.string.reset))
		}
	}
	val applyButton: @Composable (Modifier) -> Unit = { modifier ->
		Button(onClick = apply, modifier = modifier.heightIn(min = 48.dp), shape = shape, enabled = applyEnabled) {
			Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp))
			Spacer(Modifier.width(8.dp))
			Text(stringResource(R.string.apply))
		}
	}
	BoxWithConstraints(Modifier.fillMaxWidth()) {
		if (maxWidth < 264.dp || LocalDensity.current.fontScale > 1.4f) {
			Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
				resetButton(Modifier.fillMaxWidth())
				applyButton(Modifier.fillMaxWidth())
			}
		} else {
			Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				resetButton(Modifier.weight(1f))
				applyButton(Modifier.weight(1f))
			}
		}
	}
}

@Composable
private fun FilterPill(
	label: String,
	selected: Boolean,
	onClick: () -> Unit,
) {
	val cs = MaterialTheme.colorScheme
	Surface(
		shape = RoundedCornerShape(14.dp),
		color = if (selected) cs.primaryContainer else cs.surfaceContainerHigh,
		contentColor = if (selected) cs.onPrimaryContainer else cs.onSurface,
		modifier = Modifier
			.clip(RoundedCornerShape(14.dp))
			.semantics { this.selected = selected }
			.clickable(role = Role.Button, onClick = onClick),
	) {
		Row(
			modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			if (selected) {
				Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp))
				Spacer(Modifier.width(6.dp))
			}
			Text(label, style = MaterialTheme.typography.labelLarge)
		}
	}
}
