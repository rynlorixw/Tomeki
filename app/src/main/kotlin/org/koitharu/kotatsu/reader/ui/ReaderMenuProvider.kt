package org.koitharu.kotatsu.reader.ui

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.core.view.MenuProvider
import org.koitharu.kotatsu.R

class ReaderMenuProvider(
	private val onOpenMenu: () -> Unit,
	private val canHideReader: () -> Boolean,
	private val onHideReader: () -> Unit,
	private val isLandscape: Boolean,
	private val isTablet: Boolean = false,
) : MenuProvider {

	override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
		menuInflater.inflate(R.menu.opt_reader, menu)
		menu.findItem(R.id.action_hide_reader)?.isVisible = canHideReader()
		menu.findItem(R.id.action_reader_menu)?.isVisible = !isLandscape || isTablet
	}

	override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
		return when (menuItem.itemId) {
			R.id.action_hide_reader -> {
				onHideReader()
				true
			}

			R.id.action_reader_menu -> {
				onOpenMenu()
				true
			}

			R.id.action_info -> {
				// TODO
				true
			}

			else -> false
		}
	}
}
