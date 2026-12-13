package org.koitharu.kotatsu.favourites.ui

import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
import androidx.fragment.app.commit
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.FragmentContainerActivity
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel
import org.koitharu.kotatsu.favourites.ui.list.FavouritesFilterSortSheet
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment
import org.koitharu.kotatsu.favourites.ui.list.LibraryGenreFilterSheet
import org.koitharu.kotatsu.local.ui.LocalListFragment

class FavouritesActivity : FragmentContainerActivity(FavouritesListFragment::class.java) {

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val categoryId = intent.getLongExtra(AppRouter.KEY_ID, FavouritesListFragment.NO_ID)
		val categoryTitle = intent.getStringExtra(AppRouter.KEY_TITLE)
		if (categoryTitle != null) {
			title = categoryTitle
		}
		if (categoryId == FavouritesContainerViewModel.ID_LOCAL && savedInstanceState == null) {
			supportFragmentManager.commit {
				setReorderingAllowed(true)
				replace(R.id.container, LocalListFragment.newInstance(inLibrary = true))
			}
		}
		addMenuProvider(
			object : MenuProvider {
				override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
					menu.add(Menu.NONE, MENU_ID_FILTER, 35, R.string.filter).apply {
						setIcon(R.drawable.ic_filter_menu)
						setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
					}
					menu.add(Menu.NONE, MENU_ID_DISPLAY, 40, R.string.display).apply {
						setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
					}
				}

				override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
					MENU_ID_FILTER -> {
						val tag = LibraryGenreFilterSheet.TAG
						if (supportFragmentManager.findFragmentByTag(tag) == null) {
							LibraryGenreFilterSheet.newInstance(
								if (categoryId == FavouritesContainerViewModel.ID_LOCAL) FavouritesListFragment.NO_ID else categoryId,
							).show(supportFragmentManager, tag)
						}
						true
					}

					MENU_ID_DISPLAY -> {
						val tag = "FavouritesFilterSortSheet"
						if (supportFragmentManager.findFragmentByTag(tag) == null) {
							FavouritesFilterSortSheet.newInstance(FavouritesFilterSortSheet.TAB_DISPLAY)
								.show(supportFragmentManager, tag)
						}
						true
					}

					else -> false
				}
			},
		)
	}

	private companion object {
		const val MENU_ID_FILTER = 9001
		const val MENU_ID_DISPLAY = 9002
	}
}
