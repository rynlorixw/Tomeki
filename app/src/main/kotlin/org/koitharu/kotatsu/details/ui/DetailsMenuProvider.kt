package org.koitharu.kotatsu.details.ui

import android.app.Activity
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.MenuProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.os.AppShortcutManager
import org.koitharu.kotatsu.core.ui.dialog.buildAlertDialog
import org.koitharu.kotatsu.core.ui.util.applyTonalTopBarStyle
import org.koitharu.kotatsu.core.util.ext.isHttpUrl
import org.koitharu.kotatsu.core.util.ext.setOptionalIconsVisibleCompat

class DetailsMenuProvider(
	private val activity: FragmentActivity,
	private val viewModel: DetailsViewModel,
	private val snackbarHost: View,
	private val appShortcutManager: AppShortcutManager,
) : MenuProvider, ActivityResultCallback<ActivityResult> {

	private val activityForResultLauncher = activity.registerForActivityResult(
		ActivityResultContracts.StartActivityForResult(),
		this,
	)

	private val router: AppRouter
		get() = activity.router

	override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
		menuInflater.inflate(R.menu.opt_details, menu)
		menu.setOptionalIconsVisibleCompat(true)
	}

	// Loading chapters, updating a cover and receiving the initial Room snapshot
	// used to reinflate the entire toolbar during entrance, even for identical actions.
	private data class Visibility(
		val share: Boolean,
		val save: Boolean,
		val local: Boolean,
		val browser: Boolean,
		val online: Boolean,
		val stats: Boolean,
		val dismiss: Boolean,
	)

	private fun visibility(): Visibility {
		val manga = viewModel.getMangaOrNull()
		return Visibility(
			share = manga != null && AppRouter.isShareSupported(manga),
			save = manga != null && manga.source != LocalMangaSource,
			local = manga?.source == LocalMangaSource,
			browser = manga?.publicUrl?.isHttpUrl() == true,
			online = viewModel.remoteManga.value != null,
			stats = viewModel.isStatsAvailable.value,
			dismiss = manga != null && viewModel.favouriteCategories.value.isEmpty() &&
				viewModel.history.value == null && !viewModel.dismissedIndex.value.matches(manga),
		)
	}

	private var applied: Visibility? = null

	internal fun refreshIfChanged() {
		// Null means the first preparation or another refresh is already pending.
		val previous = applied ?: return
		if (previous != visibility()) {
			applied = null
			activity.invalidateOptionsMenu()
		}
	}

	override fun onPrepareMenu(menu: Menu) {
		val current = visibility()
		applied = current
		menu.findItem(R.id.action_share).isVisible = current.share
		menu.findItem(R.id.action_save).isVisible = current.save
		menu.findItem(R.id.action_delete).isVisible = current.local
		menu.findItem(R.id.action_browser).isVisible = current.browser
		menu.findItem(R.id.action_alternatives).isVisible = !current.local
		menu.findItem(R.id.action_replace_source).isVisible = !current.local
		activity.findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)?.let { toolbar ->
			toolbar.post { toolbar.applyTonalTopBarStyle() }
		}
		menu.findItem(R.id.action_shortcut).isVisible = appShortcutManager.isPinShortcutSupported
		menu.findItem(R.id.action_scrobbling).isVisible = viewModel.isScrobblingAvailable
		menu.findItem(R.id.action_online).isVisible = current.online
		menu.findItem(R.id.action_stats).isVisible = current.stats
		menu.findItem(R.id.action_not_interested).isVisible = current.dismiss
	}

	override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
		val manga = viewModel.getMangaOrNull() ?: return false
		when (menuItem.itemId) {
			R.id.action_share -> {
				router.showShareDialog(manga)
			}

			R.id.action_delete -> {
				buildAlertDialog(activity) {
					setTitle(R.string.delete_manga)
					setMessage(activity.getString(R.string.text_delete_local_manga, manga.title))
					setPositiveButton(R.string.delete) { _, _ -> viewModel.deleteLocal() }
					setNegativeButton(android.R.string.cancel, null)
				}.show()
			}

			R.id.action_save -> {
				router.showDownloadDialog(manga, snackbarHost)
			}

			R.id.action_browser -> {
				router.openBrowser(url = manga.publicUrl, source = manga.source, title = manga.title)
			}

			R.id.action_online -> {
				router.openDetails(viewModel.remoteManga.value ?: return false)
			}

			R.id.action_related -> {
				router.openSearch(manga.title)
			}

			R.id.action_alternatives -> {
				router.openAlternatives(manga)
			}

			R.id.action_replace_source -> {
				router.openSourceReplacement(listOf(manga))
			}

			R.id.action_stats -> {
				router.showStatisticSheet(manga)
			}

			R.id.action_scrobbling -> {
				router.showScrobblingSelectorSheet(manga, null)
			}

			R.id.action_not_interested -> {
				viewModel.dismissFromSuggestions()
			}

			R.id.action_shortcut -> {
				activity.lifecycleScope.launch {
					if (!appShortcutManager.requestPinShortcut(manga)) {
						Snackbar.make(snackbarHost, R.string.operation_not_supported, Snackbar.LENGTH_SHORT)
							.show()
					}
				}
			}

			R.id.action_edit_override -> {
				val intent = AppRouter.overrideEditIntent(activity, manga)
				activityForResultLauncher.launch(intent)
			}

			else -> return false
		}
		return true
	}

	override fun onActivityResult(result: ActivityResult) {
		if (result.resultCode == Activity.RESULT_OK) {
			viewModel.reload()
		}
	}
}
