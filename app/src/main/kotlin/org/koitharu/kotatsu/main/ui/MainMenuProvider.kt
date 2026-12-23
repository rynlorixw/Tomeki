package org.koitharu.kotatsu.main.ui

import android.view.Menu
import android.widget.Toast
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.AppRouter

class MainMenuProvider(
	private val context: android.content.Context,
	private val router: AppRouter,
	private val viewModel: MainViewModel,
) : MenuProvider {

	override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
		menuInflater.inflate(R.menu.opt_main, menu)
	}

	override fun onPrepareMenu(menu: Menu) {
		menu.findItem(R.id.action_incognito)?.isChecked =
			viewModel.isIncognitoModeEnabled.value
		menu.findItem(R.id.action_offline_mode)?.isChecked = viewModel.offlineMode
		val hasAppUpdate = viewModel.appUpdate.value != null
		menu.findItem(R.id.action_app_update)?.isVisible = hasAppUpdate
	}

	override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
		R.id.action_tomeki_history -> {
			router.openHistory()
			true
		}
		R.id.action_offline_library -> {
			router.openFavorites(FavouritesContainerViewModel.ID_LOCAL, menuItem.title.toString())
			true
		}
		R.id.action_offline_mode -> {
			viewModel.offlineMode = !viewModel.offlineMode
			val message = if (viewModel.offlineMode) R.string.tmk_offline_enabled else R.string.tmk_offline_disabled
			Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
			true
		}
		R.id.action_tomeki_downloads -> {
			router.openDownloads()
			true
		}
		R.id.action_tomeki_bookmarks -> {
			router.openBookmarks()
			true
		}
		R.id.action_tomeki_updates -> {
			router.openMangaUpdates()
			true
		}
		R.id.action_settings -> {
			router.openSettings()
			true
		}

		R.id.action_incognito -> {
			viewModel.setIncognitoMode(!menuItem.isChecked)
			true
		}

		R.id.action_app_update -> {
			router.openAppUpdate()
			true
		}

		else -> false
	}
}
