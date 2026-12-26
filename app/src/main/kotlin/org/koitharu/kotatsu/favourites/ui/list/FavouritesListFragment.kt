package org.koitharu.kotatsu.favourites.ui.list

import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import org.koitharu.kotatsu.browser.BrowserActivity
import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.appcompat.view.ActionMode
import androidx.fragment.app.viewModels
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.list.ListSelectionController
import org.koitharu.kotatsu.core.util.ext.withArgs
import org.koitharu.kotatsu.databinding.FragmentListBinding
import org.koitharu.kotatsu.list.ui.MangaListFragment
import org.koitharu.kotatsu.favourites.ui.container.LibraryVisibilityDialog
import org.koitharu.kotatsu.list.domain.ListFilterOption

@AndroidEntryPoint
class FavouritesListFragment : MangaListFragment() {

	override val viewModel by viewModels<FavouritesListViewModel>()

	override val isSwipeRefreshEnabled = false
	override val isLibraryShelf = true

	val categoryId
		get() = viewModel.categoryId

	override fun onViewBindingCreated(binding: FragmentListBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.recyclerView.isVP2BugWorkaroundEnabled = true
	}

	override fun onScrolledToEnd() = viewModel.requestMoreItems()

	override fun onEmptyActionClick() {
		when (val action = viewModel.content.value.filterIsInstance<EmptyState>().firstOrNull()?.actionStringRes) {
			R.string.find_title -> startActivity(android.content.Intent(requireContext(), BrowserActivity::class.java)
				.putExtra(BrowserActivity.SMART, true))
			R.string.tmk_review_visibility, R.string.tomeki_hidden_titles -> {
				if (childFragmentManager.findFragmentByTag(LibraryVisibilityDialog.TAG) == null) {
					LibraryVisibilityDialog().apply {
						arguments = androidx.core.os.bundleOf(LibraryVisibilityDialog.HIDDEN to (action == R.string.tomeki_hidden_titles))
					}.show(childFragmentManager, LibraryVisibilityDialog.TAG)
				}
			}
			R.string.reset_filter -> viewModel.clearFilter()
		}
	}

	override fun onFilterOptionClick(option: ListFilterOption) {
		if (option != ListFilterOption.All || (categoryId != NO_ID &&
				categoryId != org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel.ID_TRACKING)) {
			super.onFilterOptionClick(option)
			return
		}
		if (childFragmentManager.findFragmentByTag("statusChooser") == null) {
			ShelfStatusDialog().show(childFragmentManager, "statusChooser")
		}
	}

	override fun onFilterClick(view: View?) {
		showFilterSortSheet(FavouritesFilterSortSheet.TAB_DISPLAY)
	}

	override fun onSortChipClick() {
		showFilterSortSheet(FavouritesFilterSortSheet.TAB_DISPLAY)
	}

	override fun onSortOptionClick(order: org.koitharu.kotatsu.list.domain.ListSortOrder) {
		viewModel.setSortOrder(order)
	}

	fun showFilterSortSheet(initialTab: Int = FavouritesFilterSortSheet.TAB_DISPLAY) {
		if (childFragmentManager.findFragmentByTag(TAG_FILTER_SORT_SHEET) != null) return
		FavouritesFilterSortSheet.newInstance(initialTab)
			.show(childFragmentManager, TAG_FILTER_SORT_SHEET)
	}

	internal fun getListViewModel(): FavouritesListViewModel = viewModel

	override fun onCreateActionMode(
		controller: ListSelectionController,
		menuInflater: MenuInflater,
		menu: Menu
	): Boolean {
		menuInflater.inflate(R.menu.mode_favourites, menu)
		androidx.core.view.MenuCompat.setGroupDividerEnabled(menu, true)
		if (!viewModel.canEditMembership) {
			menu.removeItem(R.id.action_pin)
			menu.removeItem(R.id.action_unpin)
			menu.removeItem(R.id.action_remove)
		}
		menu.findItem(R.id.action_remove)?.setTitle(
			if (categoryId == NO_ID) R.string.tmk_remove_library else R.string.tmk_remove_category,
		)
		return super.onCreateActionMode(controller, menuInflater, menu)
	}

	override fun onPrepareActionMode(controller: ListSelectionController, mode: ActionMode?, menu: Menu): Boolean {
		if (!viewModel.canEditMembership) return super.onPrepareActionMode(controller, mode, menu)
		val ids = selectedItemsIds
		var pinned = 0
		var unpinned = 0
		for (item in viewModel.content.value) {
			if (item !is MangaGridModel || item.id !in ids) continue
			if (item.isPinned) pinned++ else unpinned++
			if (pinned + unpinned == ids.size || (pinned > 0 && unpinned > 0)) break
		}
		// Keep both actions for mixed or unresolved selections.
		menu.findItem(R.id.action_pin)?.isVisible = pinned != ids.size
		menu.findItem(R.id.action_unpin)?.isVisible = unpinned != ids.size
		return super.onPrepareActionMode(controller, mode, menu)
	}

	override fun onActionItemClicked(controller: ListSelectionController, mode: ActionMode?, item: MenuItem): Boolean {
		return when (item.itemId) {
			R.id.action_tomeki_hide -> {
				viewModel.hideTitles(selectedItemsIds)
				mode?.finish()
				true
			}

			R.id.action_pin -> {
				viewModel.setPinned(selectedItemsIds, isPinned = true)
				mode?.finish()
				true
			}

			R.id.action_unpin -> {
				viewModel.setPinned(selectedItemsIds, isPinned = false)
				mode?.finish()
				true
			}

			R.id.action_remove -> {
				viewModel.removeFromFavourites(selectedItemsIds)
				mode?.finish()
				true
			}

			R.id.action_mark_current -> {
				val itemsSnapshot = selectedItems
				MaterialAlertDialogBuilder(context ?: return false)
					.setTitle(item.title)
					.setMessage(resources.getQuantityString(
						R.plurals.tmk_mark_read_confirm, itemsSnapshot.size, itemsSnapshot.size,
					))
					.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(R.string.tmk_mark_read) { _, _ ->
						viewModel.markAsRead(itemsSnapshot)
						mode?.finish()
					}.show()
				true
			}

			else -> super.onActionItemClicked(controller, mode, item)
		}
	}

	companion object {

		const val NO_ID = 0L
		private const val TAG_FILTER_SORT_SHEET = "FavouritesFilterSortSheet"

		fun newInstance(categoryId: Long) = FavouritesListFragment().withArgs(1) {
			putLong(AppRouter.KEY_ID, categoryId)
		}
	}
}
