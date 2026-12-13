package org.koitharu.kotatsu.local.ui

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router

class LocalListMenuProvider(
	private val fragment: Fragment,
	private val onImportClick: Function0<Unit>,
) : MenuProvider {

	override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
		menuInflater.inflate(R.menu.opt_local, menu)
	}

	override fun onPrepareMenu(menu: Menu) {
		super.onPrepareMenu(menu)
		val isInLibrary = fragment.parentFragment is org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerFragment ||
			fragment.arguments?.getBoolean(LocalListFragment.ARG_IN_LIBRARY) == true
		menu.findItem(R.id.action_filter)?.isVisible = !isInLibrary && fragment.router.isFilterSupported()
	}

	override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
		return when (menuItem.itemId) {
			R.id.action_import -> {
				onImportClick()
				true
			}

			R.id.action_directories -> {
				fragment.router.openDirectoriesSettings()
				true
			}

			R.id.action_filter -> {
				fragment.router.showFilterSheet()
				true
			}

			else -> false
		}
	}
}
