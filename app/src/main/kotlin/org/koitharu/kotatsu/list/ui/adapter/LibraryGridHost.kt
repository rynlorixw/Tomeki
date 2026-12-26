package org.koitharu.kotatsu.list.ui.adapter

import org.koitharu.kotatsu.main.ui.MainActivity
import org.koitharu.kotatsu.core.util.ext.findActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.koitharu.kotatsu.core.ui.motion.pressFeedback
import org.koitharu.kotatsu.core.ui.motion.TomekiMotion
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import org.koitharu.kotatsu.core.util.ext.isLowRamDevice
import org.koitharu.kotatsu.core.ui.motion.CoverAnchor
import org.koitharu.kotatsu.core.ui.motion.CoverOrigin

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.isVisible
import coil3.ImageLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.LibraryLayout
import org.koitharu.kotatsu.databinding.FragmentListBinding
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment
import org.koitharu.kotatsu.favourites.ui.list.ShelfStatusPager
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import kotlin.math.roundToInt

/** One composition for the whole shelf. The fragment still owns actions and selection. */
internal class LibraryGridHost(
    private val binding: FragmentListBinding,
    private val loader: ImageLoader,
    private val listener: MangaListListener,
    private val more: () -> Unit,
    private val open: (MangaGridModel, CoverOrigin?) -> Unit,
) {
    val selected = MutableStateFlow<Set<Long>>(emptySet())
    private val statusModel = (listener as? FavouritesListFragment)?.getListViewModel()?.takeIf { it.statusTabs.isNotEmpty() }
    private class ShelfRows(val models: List<ListModel>) {
        val count = models.size
        operator fun get(index: Int) = models[index] as MangaGridModel
    }

    private var rows by mutableStateOf<ShelfRows?>(null)
    val items get() = rows?.models
    private var reset: ((Boolean) -> Unit)? = null
    private val host = ComposeView(binding.root.context).apply {
        id = R.id.compose_view
        isVisible = false
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            KurohaTheme {
                val checked = selected.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
                // Keep the saved anchor even while the database reloads after recreation.
                val window = remember {
                    if (context.isLowRamDevice()) LazyLayoutCacheWindow(0.25f, 0.15f)
                    else LazyLayoutCacheWindow(0.5f, 0.35f)
                }
                if (statusModel != null) {
                    ShelfStatusPager(
                        model = statusModel,
                        cacheWindow = window,
                        enabled = checked.value.isEmpty(),
                        onChooser = { listener.onFilterOptionClick(ListFilterOption.All) },
                        onEmptyAction = listener::onEmptyActionClick,
                    ) { list, state, current ->
                        Shelf(remember(list) { ShelfRows(list) }, checked, state, current)
                    }
                } else {
                    val state = rememberLazyGridState(cacheWindow = window)
                    rows?.let { Shelf(it, checked, state, true) }
                }
            }
        }
    }

    init { binding.root.addView(host, -1, -1) }

    fun render(list: List<ListModel>): Boolean {
        val last = list.lastOrNull()
        val active = last is MangaGridModel || (statusModel != null && (last is LoadingState || last is EmptyState))
        if (rows?.models !== list) rows = if (active) ShelfRows(list) else null
        binding.recyclerView.isVisible = !active
        binding.swipeRefreshLayout.isVisible = !active
        host.isVisible = active
        return active
    }

    fun setSideInsets(left: Int, right: Int) {
        if (host.paddingLeft != left || host.paddingRight != right) {
            host.setPadding(left, 0, right, 0)
        }
    }

    fun toTop(animated: Boolean) { reset?.invoke(animated) }

    @Composable
    private fun Shelf(books: ShelfRows, checked: State<Set<Long>>, state: LazyGridState, current: Boolean) {
        val mode = books[0].layout ?: LibraryLayout.GRID
        val scope = rememberCoroutineScope()
        val view = LocalView.current
        val badges = remember(loader, LocalDensity.current.density) { ShelfBadges() }
        if (current) {
            LaunchedEffect(state, view) {
                val activity = view.context.findActivity() as? MainActivity ?: return@LaunchedEffect
                var moving = false
                try {
                    snapshotFlow { state.isScrollInProgress }.collectLatest { scrolling ->
                        if (moving != scrolling) {
                            // Avoid toggling the effect between successive flings.
                            if (!scrolling) delay(150)
                            activity.onShelfScrollChanged(scrolling)
                            moving = scrolling
                        }
                    }
                } finally {
                    if (moving) activity.onShelfScrollChanged(false)
                }
            }
            DisposableEffect(state) {
                reset = { animated ->
                    scope.launch {
                        if (animated) state.animateScrollToItem(0) else state.scrollToItem(0)
                    }
                }
                onDispose { reset = null }
            }
            // Request the next page once per threshold crossing, including short screens.
            LaunchedEffect(state, books.count) {
                snapshotFlow {
                    val info = state.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()?.index
                    // Fetch at most one screen ahead. A fixed six-cell buffer runs
                    // out in two rows on phones and even sooner in landscape.
                    val ahead = info.visibleItemsInfo.size.coerceIn(6, 24)
                    last != null && info.totalItemsCount - last - 1 <= ahead
                }.collect { if (it) more() }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().nestedScroll(rememberNestedScrollInteropConnection())) {
            val columns = if (mode.columns == 1) 1 else
                (mode.columns * (maxWidth.value / 390f).coerceAtLeast(1f)).roundToInt().coerceAtMost(10)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = state,
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 100.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(count = books.count, key = { books[it].id }, contentType = { mode }) { index ->
                    val book = books[index]
                    val active = book.id in checked.value
                    val anchor = remember(book.id, book.coverUrl) { CoverAnchor() }
                    val outline = if (active) Modifier.border(2.dp, MaterialTheme.colorScheme.primary,
                        MaterialTheme.shapes.medium) else Modifier
                    ShelfBook(book, loader, badges, anchor, outline.pressFeedback().semantics { this.selected = active }.combinedClickable(
                        onLongClick = { listener.onItemLongClick(book, view) },
                        onClick = { open(book, anchor.capture(book.id)) },
                    ))
                }
            }
            ShelfThumb(state, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun ShelfThumb(state: LazyGridState, modifier: Modifier) {
    // Keep scroll position reads in placement, outside the shelf's composition.
    val canScroll by remember(state) { derivedStateOf { state.canScrollForward || state.canScrollBackward } }
    if (!canScroll) return
    var height by remember { mutableIntStateOf(0) }
    var fraction by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val thumbHeight = with(LocalDensity.current) { 48.dp.toPx() }
    fun lastAnchor() = with(state.layoutInfo) { (totalItemsCount - visibleItemsInfo.size).coerceAtLeast(1) }
    fun progress() = when {
        !state.canScrollForward -> 1f
        else -> (state.firstVisibleItemIndex.toFloat() / lastAnchor()).coerceIn(0f, 1f)
    }
    val thumbScale by animateFloatAsState(
        targetValue = if (dragging) 1f else 0.5f,
        animationSpec = TomekiMotion.settle(),
        label = "shelfThumbWidth",
    )
    val thumbAlpha by animateFloatAsState(
        targetValue = if (dragging) 1f else 0.55f,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "shelfThumbAlpha",
    )
    Box(modifier.fillMaxHeight().width(30.dp).onSizeChanged { height = it.height }) {
        Box(Modifier.width(30.dp).height(48.dp)
            .graphicsLayer {
                translationY = (height - size.height).coerceAtLeast(0f) * if (dragging) fraction else progress()
            }
            .draggable(
                orientation = Orientation.Vertical,
                onDragStarted = { fraction = progress(); dragging = true },
                onDragStopped = { dragging = false },
                state = rememberDraggableState { delta ->
                    fraction = (fraction + delta / (height - thumbHeight).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val target = if (fraction == 1f) (state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                        else (fraction * lastAnchor()).roundToInt()
                    if (target != state.firstVisibleItemIndex || fraction == 0f) state.requestScrollToItem(target)
                },
            ), contentAlignment = Alignment.CenterEnd) {
            Box(Modifier.width(8.dp).height(40.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(1f, 0.5f)
                    scaleX = thumbScale
                    alpha = thumbAlpha
                }
                .background(MaterialTheme.colorScheme.primary, CircleShape))
        }
    }
}
