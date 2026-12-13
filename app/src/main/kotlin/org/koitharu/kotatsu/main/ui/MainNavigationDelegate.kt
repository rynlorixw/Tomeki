package org.koitharu.kotatsu.main.ui

import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.AnimatorRes
import androidx.annotation.IdRes
import androidx.core.view.isEmpty
import androidx.core.view.isVisible
import androidx.core.view.iterator
import androidx.core.view.size
import androidx.core.view.updateLayoutParams
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.navigationrail.NavigationRailView
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.bookmarks.ui.AllBookmarksFragment
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.NavItem
import org.koitharu.kotatsu.core.ui.util.PredictiveBackCallback
import org.koitharu.kotatsu.core.ui.util.RecyclerViewOwner
import org.koitharu.kotatsu.core.ui.widgets.FloatingBottomNavigationView
import org.koitharu.kotatsu.core.ui.widgets.FloatingNavRailView
import org.koitharu.kotatsu.core.ui.widgets.SlidingBottomNavigationView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.buildBundle
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.setContentDescriptionAndTooltip
import org.koitharu.kotatsu.core.util.ext.smoothScrollToTop
import org.koitharu.kotatsu.databinding.NavigationRailFabBinding
import org.koitharu.kotatsu.discover.ui.DiscoverFragment
import org.koitharu.kotatsu.explore.ui.ExploreContainerFragment
import org.koitharu.kotatsu.explore.ui.ExploreFragment
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerFragment
import org.koitharu.kotatsu.main.ui.dashboard.HomeFragment
import org.koitharu.kotatsu.main.ui.dashboard.ActivityFragment
import org.koitharu.kotatsu.local.ui.LocalListFragment
import org.koitharu.kotatsu.suggestions.ui.SuggestionsFragment
import org.koitharu.kotatsu.tracker.ui.feed.FeedFragment
import org.koitharu.kotatsu.tracker.ui.updates.UpdatesFragment
import java.util.LinkedList
import com.google.android.material.R as materialR

class MainNavigationDelegate(
	private val navBar: NavigationBarView,
	private val fragmentManager: FragmentManager,
	private val settings: AppSettings,
) : PredictiveBackCallback(false),
	NavigationBarView.OnItemSelectedListener,
	NavigationBarView.OnItemReselectedListener, View.OnClickListener {

	private val listeners = LinkedList<OnFragmentChangedListener>()
	val navRailHeader = (navBar as? NavigationRailView)?.headerView?.let {
		NavigationRailFabBinding.bind(it)
	}

	var onExploreReselected: (() -> Unit)? = null

	// Tabs are kept alive (see [setPrimaryFragment]); the "primary" one is whichever tab fragment
	// is currently shown (not hidden). All others stay added but hidden + capped to STARTED.
	val primaryFragment: Fragment?
		get() = fragmentManager.fragments.lastOrNull {
			it.isAdded && !it.isHidden && getItemId(it) != 0
		}

	init {
		navBar.setOnItemSelectedListener(this)
		navBar.setOnItemReselectedListener(this)
		navRailHeader?.run {
			root.updateLayoutParams<FrameLayout.LayoutParams> {
				gravity = Gravity.TOP or Gravity.CENTER
			}
			val horizontalPadding = (navBar as NavigationRailView).itemActiveIndicatorMarginHorizontal
			root.setPadding(horizontalPadding, 0, horizontalPadding, 0)
			buttonExpand.setOnClickListener(this@MainNavigationDelegate)
			buttonExpand.setContentDescriptionAndTooltip(R.string.expand)
			railFab.isExtended = false
			railFab.isAnimationEnabled = false
		}
	}

	override fun onNavigationItemSelected(item: MenuItem): Boolean {
		return if (onNavigationItemSelected(item.itemId)) {
			item.isChecked = true
			navBar.hapticFeedback(HapticEffect.CONFIRM)
			true
		} else {
			false
		}
	}

	override fun onNavigationItemReselected(item: MenuItem) {
		if (item.itemId == R.id.nav_explore || item.itemId == R.id.nav_sources) {
			onExploreReselected?.invoke()
		}
		onNavigationItemReselected()
	}

	override fun onClick(v: View) {
		when (v.id) {
			R.id.button_expand -> {
				if (navBar is NavigationRailView) {
					setNavbarIsExpanded(!navBar.isExpanded)
				}
			}
		}
	}

	override val backPreviewTarget: View?
		get() = navBar.rootView?.findViewById(android.R.id.content)

	override fun onBackConfirmed() {
		navBar.selectedItemId = firstItem()?.itemId ?: return
	}

	fun onCreate(lifecycleOwner: LifecycleOwner, savedInstanceState: Bundle?) {
		if (navBar.menu.isEmpty()) {
			createMenu(settings.mainNavItems, navBar.menu)
		}
		(navBar as? FloatingBottomNavigationView)?.let { floating ->
			floating.setComposeItems(settings.mainNavItems)
			floating.setComposeLabeled(settings.isNavLabelsVisible)
			floating.setUseLegacyNavigation(settings.isLegacyNavigationBar)
		}
		(navBar as? FloatingNavRailView)?.setComposeItems(settings.mainNavItems)
		observeSettings(lifecycleOwner)
		val fragment = primaryFragment
		if (fragment != null) {
			normalizeFragmentLifecycles(fragment)
			onFragmentChanged(fragment, fromUser = false)
			val itemId = getItemId(fragment)
			if (navBar.selectedItemId != itemId) {
				navBar.selectedItemId = itemId
			}
		} else {
			val itemId = if (savedInstanceState == null) {
				firstItem()?.itemId ?: navBar.selectedItemId
			} else {
				navBar.selectedItemId
			}
			onNavigationItemSelected(itemId)
		}
		scheduleTabPrewarm(lifecycleOwner)
	}

	/**
	 * Pre-instantiates inactive bottom-nav tabs one per main-thread idle turn (after the initial
	 * tab has drawn) in HIDDEN + STARTED state so the very first switch to any section is instant
	 * without slowing down cold start or leaking hidden menu providers.
	 */
	private fun scheduleTabPrewarm(lifecycleOwner: LifecycleOwner) {
		val pending = ArrayDeque<Class<out Fragment>>()
		for (item in settings.mainNavItems) {
			val cls = fragmentClassForItemId(item.id) ?: continue
			if (fragmentManager.findFragmentByTag(cls.name) == null) {
				pending.addLast(cls)
			}
		}
		if (pending.isEmpty()) return

		var idleHandler: android.os.MessageQueue.IdleHandler? = null
		val cancelPrewarm = {
			idleHandler?.let { android.os.Looper.myQueue().removeIdleHandler(it) }
			idleHandler = null
			pending.clear()
		}
		lifecycleOwner.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
			override fun onDestroy(owner: LifecycleOwner) {
				cancelPrewarm()
			}
		})

		navBar.postDelayed({
			if (fragmentManager.isDestroyed || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
				return@postDelayed
			}
			val handler = android.os.MessageQueue.IdleHandler {
				if (fragmentManager.isDestroyed || fragmentManager.isStateSaved) {
					idleHandler = null
					return@IdleHandler false
				}
				while (pending.isNotEmpty()) {
					val cls = pending.removeFirst()
					val tag = cls.name
					if (fragmentManager.findFragmentByTag(tag) != null) continue
					val fragment = fragmentManager.fragmentFactory.instantiate(cls.classLoader!!, cls.name)
					fragmentManager.beginTransaction()
						.setReorderingAllowed(true)
						.add(R.id.container, fragment, tag)
						.hide(fragment)
						.setMaxLifecycle(fragment, Lifecycle.State.STARTED)
						.commitAllowingStateLoss()
					break
				}
				val hasMore = pending.isNotEmpty()
				if (!hasMore) idleHandler = null
				hasMore
			}
			idleHandler = handler
			android.os.Looper.myQueue().addIdleHandler(handler)
		}, 350L)
	}

	private fun fragmentClassForItemId(@IdRes itemId: Int): Class<out Fragment>? = when (itemId) {
		R.id.nav_history -> HomeFragment::class.java
		R.id.nav_activity -> ActivityFragment::class.java
		R.id.nav_favorites -> FavouritesContainerFragment::class.java
		R.id.nav_explore -> DiscoverFragment::class.java
		R.id.nav_sources -> ExploreFragment::class.java
		R.id.nav_feed -> FeedFragment::class.java
		R.id.nav_local -> LocalListFragment::class.java
		R.id.nav_suggestions -> SuggestionsFragment::class.java
		R.id.nav_bookmarks -> AllBookmarksFragment::class.java
		R.id.nav_updated -> UpdatesFragment::class.java
		else -> null
	}

	fun observeTitle() = callbackFlow {
		val listener = OnFragmentChangedListener { f, _, _ ->
			trySendBlocking(getItemId(f))
		}
		listeners.add(listener)
		awaitClose { listeners.remove(listener) }
	}.map {
		navBar.menu.findItem(it)?.title
	}

	fun addOnFragmentChangedListener(listener: OnFragmentChangedListener) {
		listeners.add(listener)
	}

	fun removeOnFragmentChangedListener(listener: OnFragmentChangedListener) {
		listeners.remove(listener)
	}

	fun setCounter(item: NavItem, counter: Int) {
		setCounter(item.id, counter)
	}

	private fun setCounter(@IdRes id: Int, counter: Int) {
		if (counter <= 0) {
			navBar.removeBadge(id)
		} else {
			navBar.getOrCreateBadge(id).number = counter
		}
		(navBar as? FloatingBottomNavigationView)?.setComposeBadge(id, counter)
		(navBar as? FloatingNavRailView)?.setComposeBadge(id, counter)
	}

	fun setItemVisibility(@IdRes id: Int, isVisible: Boolean) {
		val item = navBar.menu.findItem(id) ?: return
		item.isVisible = isVisible
		(navBar as? FloatingBottomNavigationView)?.setComposeItemVisibility(id, isVisible)
		(navBar as? FloatingNavRailView)?.setComposeItemVisibility(id, isVisible)
		if (item.isChecked && !isVisible) {
			navBar.selectedItemId = firstItem()?.itemId ?: return
		}
	}

	/**
	 * Align the selected tab with the fragment that actually ended up on screen.
	 * If the activity is restored while a full-screen fragment was up, the back stack will pop
	 * back to the primary fragment, so the nav bar needs to be told which tab that is.
	 */
	fun syncSelectedItem() {
		primaryFragment?.let { f ->
			val itemId = getItemId(f)
			if (itemId != 0 && navBar.selectedItemId != itemId) {
				navBar.selectedItemId = itemId
			}
		}
	}

	private fun onNavigationItemSelected(@IdRes itemId: Int): Boolean {
		val fragmentClass = fragmentClassForItemId(itemId) ?: return false
		if (!setPrimaryFragment(fragmentClass, targetItemId = itemId)) {
			// probably already selected
			onNavigationItemReselected()
		}
		return true
	}

	private fun getItemId(fragment: Fragment) = when (fragment) {
		is HomeFragment -> R.id.nav_history
		is ActivityFragment -> R.id.nav_activity
		is FavouritesContainerFragment -> R.id.nav_favorites
		is DiscoverFragment -> R.id.nav_explore
		is ExploreFragment -> R.id.nav_sources
		is FeedFragment -> R.id.nav_feed
		is LocalListFragment -> R.id.nav_local
		is SuggestionsFragment -> R.id.nav_suggestions
		is AllBookmarksFragment -> R.id.nav_bookmarks
		is UpdatesFragment -> R.id.nav_updated
		else -> 0
	}

	private fun setPrimaryFragment(
		fragmentClass: Class<out Fragment>,
		targetItemId: Int = 0,
	): Boolean {
		if (fragmentManager.isStateSaved) {
			return false
		}
		val current = primaryFragment
		if (fragmentClass.isInstance(current)) {
			return false
		}
		val transition = resolveTabTransition(current, targetItemId)
		val transaction = fragmentManager.beginTransaction().setReorderingAllowed(true)
		if (transition != TabTransition.NONE) {
			transaction.setCustomAnimations(transition.enterAnimator, transition.exitAnimator)
		}
		// Stash the old fragment in STARTED so its view tree stays around, but its observers stop firing.
		if (current != null) {
			transaction.hide(current)
			transaction.setMaxLifecycle(current, Lifecycle.State.STARTED)
		}
		val tag = fragmentClass.name
		val existing = fragmentManager.findFragmentByTag(tag)
		val shownFragment: Fragment
		if (existing != null) {
			shownFragment = existing
			existing.view?.run {
				alpha = 1f
				translationX = 0f
				translationY = 0f
				scaleX = 1f
				scaleY = 1f
			}
			transaction.show(existing)
		} else {
			shownFragment = instantiateFragment(fragmentClass).apply {
				arguments = buildBundle(1) {
					putBoolean(AppRouter.KEY_IS_BOTTOMTAB, true)
				}
			}
			transaction.add(R.id.container, shownFragment, tag)
		}
		if (shownFragment is ExploreContainerFragment && transition != TabTransition.NONE) {
			shownFragment.isTabsAttachDeferred = true
		}
		transaction.setMaxLifecycle(shownFragment, Lifecycle.State.RESUMED)
		transaction.runOnCommit {
			val shown = primaryFragment ?: shownFragment
			shown.resetContentToTop()
			onFragmentChanged(shown, fromUser = true, transition)
		}
		transaction.commit()
		return true
	}

	// Content slides along the nav bar's axis, towards where the newly selected item sits.
	private fun resolveTabTransition(current: Fragment?, @IdRes targetItemId: Int): TabTransition {
		if (current == null || !navBar.isLaidOut || !navBar.context.isAnimationsEnabled) {
			return TabTransition.NONE
		}
		val visibleItems = navBar.menu.iterator().asSequence().filter { it.isVisible }.map { it.itemId }.toList()
		val isForward = visibleItems.indexOf(targetItemId) >= visibleItems.indexOf(getItemId(current))
		return when {
			navBar is NavigationRailView -> if (isForward) TabTransition.UP else TabTransition.DOWN
			isForward != (navBar.layoutDirection == View.LAYOUT_DIRECTION_RTL) -> TabTransition.LEFT
			else -> TabTransition.RIGHT
		}
	}

	private fun Fragment.resetContentToTop() {
		val recyclerView = (this as? RecyclerViewOwner)?.recyclerView ?: run {
			(view as? NestedScrollView)?.scrollTo(0, 0)
			return
		}
		when (val lm = recyclerView.layoutManager) {
			is LinearLayoutManager -> lm.scrollToPositionWithOffset(0, 0)
			else -> recyclerView.scrollToPosition(0)
		}
	}

	private fun normalizeFragmentLifecycles(active: Fragment) {
		if (fragmentManager.isStateSaved) {
			return
		}
		val transaction = fragmentManager.beginTransaction().setReorderingAllowed(true)
		var hasChanges = false
		for (f in fragmentManager.fragments) {
			if (getItemId(f) == 0) {
				continue
			}
			transaction.setMaxLifecycle(
				f,
				if (f === active) Lifecycle.State.RESUMED else Lifecycle.State.STARTED,
			)
			hasChanges = true
		}
		if (hasChanges) {
			transaction.commitNow()
		}
	}

	private fun onNavigationItemReselected() {
		val fragment = primaryFragment
		val recyclerView = (fragment as? RecyclerViewOwner)?.recyclerView ?: run {
			(fragment?.view as? NestedScrollView)?.smoothScrollTo(0, 0)
			return
		}
		recyclerView.smoothScrollToTop()
	}

	private fun onFragmentChanged(
		fragment: Fragment,
		fromUser: Boolean,
		transition: TabTransition = TabTransition.NONE,
	) {
		isEnabled = getItemId(fragment) != firstItem()?.itemId
		listeners.forEach { it.onFragmentChanged(fragment, fromUser, transition) }
	}

	private fun createMenu(items: List<NavItem>, menu: Menu) {
		for (item in items) {
			menu.add(Menu.NONE, item.id, Menu.NONE, item.title)
				.setIcon(item.icon)
			if (menu.size >= navBar.maxItemCount) {
				break
			}
		}
	}

	private fun instantiateFragment(fragmentClass: Class<out Fragment>): Fragment {
		val classLoader = navBar.context.classLoader
		return fragmentManager.fragmentFactory.instantiate(classLoader, fragmentClass.name)
	}

	private fun observeSettings(lifecycleOwner: LifecycleOwner) {
		settings.observe(
			AppSettings.KEY_TRACKER_ENABLED,
			AppSettings.KEY_SUGGESTIONS,
			AppSettings.KEY_NAV_LABELS,
			AppSettings.KEY_NAV_LEGACY,
			AppSettings.KEY_FLOATING_NAV,
		)
			.onEach {
				setItemVisibility(R.id.nav_suggestions, settings.isSuggestionsEnabled)
				setItemVisibility(R.id.nav_feed, settings.isTrackerEnabled)
				setNavbarIsLabeled(settings.isNavLabelsVisible)
				(navBar as? FloatingBottomNavigationView)?.setUseLegacyNavigation(settings.isLegacyNavigationBar)
			}.launchIn(lifecycleOwner.lifecycleScope)
	}

	private fun firstItem(): MenuItem? {
		val menu = navBar.menu
		for (item in menu) {
			if (item.isVisible) return item
		}
		return null
	}

	private fun setNavbarIsLabeled(value: Boolean) {
		if (navBar is SlidingBottomNavigationView) {
			navBar.minimumHeight = navBar.resources.getDimensionPixelSize(
				if (value) {
					materialR.dimen.m3_bottom_nav_min_height
				} else {
					R.dimen.nav_bar_height_compact
				},
			)
		}
		(navBar as? FloatingBottomNavigationView)?.setComposeLabeled(value)
		navRailHeader?.buttonExpand?.isVisible = value
		if (!value) {
			setNavbarIsExpanded(false)
		}
		navBar.labelVisibilityMode = if (value) {
			NavigationBarView.LABEL_VISIBILITY_LABELED
		} else {
			NavigationBarView.LABEL_VISIBILITY_UNLABELED
		}
	}

	private fun setNavbarIsExpanded(value: Boolean) {
		if (navBar !is NavigationRailView) {
			return
		}
		if (value) {
			navBar.expand()
			navRailHeader?.run {
				root.updateLayoutParams<FrameLayout.LayoutParams> {
					gravity = Gravity.TOP or Gravity.START
				}
				railFab.extend()
				buttonExpand.setImageResource(R.drawable.ic_drawer_menu_open)
				buttonExpand.setContentDescriptionAndTooltip(R.string.collapse)
				val horizontalPadding = navBar.itemActiveIndicatorExpandedMarginHorizontal
				root.setPadding(horizontalPadding, 0, horizontalPadding, 0)
			}
		} else {
			navBar.collapse()
			navRailHeader?.run {
				root.updateLayoutParams<FrameLayout.LayoutParams> {
					gravity = Gravity.TOP or Gravity.CENTER
				}
				railFab.shrink()
				buttonExpand.setImageResource(R.drawable.ic_drawer_menu)
				buttonExpand.setContentDescriptionAndTooltip(R.string.expand)
				val horizontalPadding = navBar.itemActiveIndicatorMarginHorizontal
				root.setPadding(horizontalPadding, 0, horizontalPadding, 0)
			}
		}
	}

	/** Direction the content moves in on a tab switch; [slideX]/[slideY] are that direction as a unit vector. */
	enum class TabTransition(
		@AnimatorRes val enterAnimator: Int,
		@AnimatorRes val exitAnimator: Int,
		val slideX: Int,
		val slideY: Int,
	) {
		NONE(0, 0, 0, 0),
		LEFT(R.animator.nav_tab_enter_from_right, R.animator.nav_tab_exit_to_left, -1, 0),
		RIGHT(R.animator.nav_tab_enter_from_left, R.animator.nav_tab_exit_to_right, 1, 0),
		UP(R.animator.nav_tab_enter_from_bottom, R.animator.nav_tab_exit_to_top, 0, -1),
		DOWN(R.animator.nav_tab_enter_from_top, R.animator.nav_tab_exit_to_bottom, 0, 1),
	}

	fun interface OnFragmentChangedListener {

		fun onFragmentChanged(fragment: Fragment, fromUser: Boolean, transition: TabTransition)
	}

	companion object {

		const val MAX_ITEM_COUNT = 6

		/** Past this many, the main screen sections list warns the bar may get cramped. */
		const val COMFORTABLE_ITEM_COUNT = 4
	}
}
