package org.koitharu.kotatsu.favourites.ui.container

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import androidx.appcompat.view.ActionMode
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.BaseFragment
import org.koitharu.kotatsu.core.ui.util.ActionModeListener
import org.koitharu.kotatsu.core.ui.util.RecyclerViewOwner
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.centerContentOnDisplay
import org.koitharu.kotatsu.core.util.ext.findCurrentPagerFragment
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.recyclerView
import org.koitharu.kotatsu.core.util.ext.setTextAndVisible
import org.koitharu.kotatsu.databinding.FragmentFavouritesContainerBinding
import org.koitharu.kotatsu.databinding.ItemEmptyStateBinding

@AndroidEntryPoint
class FavouritesContainerFragment : BaseFragment<FragmentFavouritesContainerBinding>(),
	ActionModeListener,
	RecyclerViewOwner,
	ViewStub.OnInflateListener,
	View.OnClickListener {

	private val viewModel: FavouritesContainerViewModel by viewModels()

	private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
		override fun onPageSelected(position: Int) { viewModel.selectedPage.value = position }
	}

	override val recyclerView: RecyclerView?
		get() = (findCurrentFragment() as? RecyclerViewOwner)?.recyclerView

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = FragmentFavouritesContainerBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: FragmentFavouritesContainerBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		val pagerAdapter = FavouritesContainerAdapter(this)
		binding.shelfInfo.setOnClickListener { showGenreFilterSheet() }
		viewModel.shelfSummary.observe(viewLifecycleOwner) { (order, count) ->
			binding.shelfOrder.text = if (count == 0) getString(order) else getString(R.string.active_shelf, getString(order), count)
		}
		binding.buttonLibraryLayout.setOnClickListener { showFilterSortSheet() }
		binding.buttonLibraryTypes.setOnClickListener {
			if (childFragmentManager.findFragmentByTag(LibraryVisibilityDialog.TAG) == null) {
				LibraryVisibilityDialog().show(childFragmentManager, LibraryVisibilityDialog.TAG)
			}
		}
		binding.pager.registerOnPageChangeCallback(pageCallback)
		binding.pager.offscreenPageLimit = 1
		binding.pager.recyclerView?.isNestedScrollingEnabled = false
		binding.stubEmpty.setOnInflateListener(this)
		actionModeDelegate.addListener(this)
		// ViewPager2 consumes saved fragments as soon as its adapter is attached.
		// Waiting for real IDs prevents containsItem() discarding every saved shelf
		// while Room is still loading the first category list.
		viewModel.categories.observe(viewLifecycleOwner) { tabs ->
			pagerAdapter.emit(tabs)
			if (binding.pager.adapter == null) binding.pager.adapter = pagerAdapter
		}
		viewModel.isEmpty.observe(viewLifecycleOwner, ::onEmptyStateChanged)
		addMenuProvider(FavouritesContainerMenuProvider(router, this))
		viewModel.onActionDone.observeEvent(viewLifecycleOwner, ReversibleActionObserver(binding.pager))
	}

	override fun onDestroyView() {
		viewBinding?.pager?.unregisterOnPageChangeCallback(pageCallback)
		actionModeDelegate.removeListener(this)
		super.onDestroyView()
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val header = viewBinding?.libraryHeader ?: return insets
		val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
		val params = header.layoutParams as ViewGroup.MarginLayoutParams
		if (params.leftMargin != safe.left || params.rightMargin != safe.right) {
			params.leftMargin = safe.left
			params.rightMargin = safe.right
			header.layoutParams = params
		}
		return insets
	}

	override fun onActionModeStarted(mode: ActionMode) {
		viewBinding?.run {
			pager.isUserInputEnabled = false
		}
	}

	override fun onActionModeFinished(mode: ActionMode) {
		viewBinding?.run {
			pager.isUserInputEnabled = true
		}
	}

	override fun onInflate(stub: ViewStub?, inflated: View) {
		val stubBinding = ItemEmptyStateBinding.bind(inflated)
		inflated.centerContentOnDisplay()
		stubBinding.icon.setImageAsync(R.drawable.ic_empty_favourites)
		stubBinding.textPrimary.setText(R.string.text_empty_holder_primary)
		stubBinding.textSecondary.setTextAndVisible(R.string.empty_favourite_categories)
		stubBinding.buttonRetry.setTextAndVisible(R.string.manage)
		stubBinding.buttonRetry.setOnClickListener(this)
	}

	override fun onClick(v: View) {
		when (v.id) {
			R.id.button_retry -> router.openFavoriteCategories()
		}
	}

	private fun onEmptyStateChanged(isEmpty: Boolean) {
		viewBinding?.run {
			pager.isGone = isEmpty
			stubEmpty.isVisible = isEmpty
		}
	}

	fun showGenreFilterSheet() {
		val tag = org.koitharu.kotatsu.favourites.ui.list.LibraryGenreFilterSheet.TAG
		if (childFragmentManager.findFragmentByTag(tag) == null) {
			val categoryId = (findCurrentFragment() as? org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment)?.categoryId
				?: org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.NO_ID
			org.koitharu.kotatsu.favourites.ui.list.LibraryGenreFilterSheet.newInstance(categoryId)
				.show(childFragmentManager, tag)
		}
	}

	fun showFilterSortSheet(initialTab: Int = org.koitharu.kotatsu.favourites.ui.list.FavouritesFilterSortSheet.TAB_DISPLAY) {
		when (val current = findCurrentFragment()) {
			is org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment -> current.showFilterSortSheet(initialTab)
			else -> {
				val tag = "FavouritesFilterSortSheet"
				if (childFragmentManager.findFragmentByTag(tag) == null) {
					org.koitharu.kotatsu.favourites.ui.list.FavouritesFilterSortSheet.newInstance(initialTab)
						.show(childFragmentManager, tag)
				}
			}
		}
	}

	internal fun resetShelf(animated: Boolean) {
		(findCurrentFragment() as? org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment)?.resetShelf(animated)
	}

	private fun findCurrentFragment(): Fragment? {
		return childFragmentManager.findCurrentPagerFragment(
			viewBinding?.pager ?: return null,
		)
	}
}
