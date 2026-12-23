package org.koitharu.kotatsu.favourites.ui.container

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.favourites.ui.list.FavouritesFilterSortSheet
import org.koitharu.kotatsu.favourites.ui.tools.LibraryToolsDialog

class FavouritesContainerMenuProvider(
	private val router: AppRouter,
	private val fragment: FavouritesContainerFragment,
) : MenuProvider {

	override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
		menuInflater.inflate(R.menu.opt_favourites_container, menu)
	}

	override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
		when (menuItem.itemId) {
			R.id.action_hidden_titles -> {
				val manager = fragment.childFragmentManager
				if (manager.findFragmentByTag(LibraryVisibilityDialog.TAG) == null) {
					LibraryVisibilityDialog().apply {
						arguments = androidx.core.os.bundleOf(LibraryVisibilityDialog.HIDDEN to true)
					}.show(manager, LibraryVisibilityDialog.TAG)
				}
			}

			R.id.action_library_tools -> {
				val manager = fragment.childFragmentManager
				if (manager.findFragmentByTag("library_tools") == null) {
					LibraryToolsDialog().show(manager, "library_tools")
				}
			}

			R.id.action_display -> {
				fragment.showFilterSortSheet(FavouritesFilterSortSheet.TAB_DISPLAY)
			}

			R.id.action_manage -> {
				router.openFavoriteCategories()
			}

			else -> return false
		}
		return true
	}
}
