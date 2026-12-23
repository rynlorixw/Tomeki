package org.koitharu.kotatsu.favourites.ui.list

import android.os.Bundle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import org.koitharu.kotatsu.core.prefs.LibraryLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.tracker.domain.TrackingRepository
import org.koitharu.kotatsu.tracker.work.TrackWorker
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.os.bundleOf
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.core.ui.sheet.SheetRows
import org.koitharu.kotatsu.core.util.ext.consume
import org.koitharu.kotatsu.databinding.SheetListModeBinding
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import javax.inject.Inject

@AndroidEntryPoint
class FavouritesFilterSortSheet : BaseAdaptiveSheet<SheetListModeBinding>() {

	@Inject
	lateinit var settings: AppSettings

	override fun onCreateViewBinding(
		inflater: LayoutInflater,
		container: ViewGroup?,
	) = SheetListModeBinding.inflate(inflater, container, false)

	override fun onViewBindingCreated(binding: SheetListModeBinding, savedInstanceState: Bundle?) {
		super.onViewBindingCreated(binding, savedInstanceState)
		binding.composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		binding.composeView.setContent {
			KurohaTheme {
				SheetRows {
					Column(
						modifier = Modifier
							.fillMaxWidth()
							.padding(horizontal = SheetContentPadding)
							.padding(top = 12.dp, bottom = 16.dp),
					) {
						DisplayTab()
					}
				}
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val typeMask = WindowInsetsCompat.Type.systemBars()
		viewBinding?.scrollView?.updatePadding(
			bottom = insets.getInsets(typeMask).bottom,
		)
		return insets.consume(v, typeMask, bottom = true)
	}


	@Inject lateinit var tracking: TrackingRepository
	@Inject lateinit var scheduler: TrackWorker.Scheduler

	@Composable
	private fun DisplayTab() {
		var mode by remember { mutableStateOf(settings.libraryLayout) }
		var alerts by remember { mutableStateOf(settings.allLibraryAlerts) }
		var message by remember { mutableStateOf("") }
		val colors = MaterialTheme.colorScheme
		Text("Library layout", style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
		Spacer(Modifier.height(12.dp))
		LibraryLayout.entries.chunked(2).forEach { pair ->
			Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				for (option in pair) {
					val active = mode == option
					Surface(
						modifier = Modifier.weight(1f).selectable(active, role = Role.RadioButton, onClick = {
							mode = option
							settings.libraryLayout = option
						}),
						shape = MaterialTheme.shapes.medium,
						color = if (active) colors.primaryContainer else colors.surfaceContainerHigh,
						contentColor = if (active) colors.onPrimaryContainer else colors.onSurface,
					) {
						Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
							val tint = LocalContentColor.current
							androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(37.dp)) {
								val rows = if (option == LibraryLayout.COMPACT) 3 else 2
								val gap = 3.dp.toPx()
								val one = option.columns == 1
								val width = if (one) size.width * 0.16f else (size.width + gap) / option.columns - gap
								val height = if (one) (size.height + gap) / rows - gap else size.height * 0.78f
								repeat(if (one) rows else option.columns) { i ->
									val x = if (one) 0f else (width + gap) * i
									val y = if (one) (height + gap) * i else 0f
									drawRoundRect(tint.copy(alpha = 0.48f), androidx.compose.ui.geometry.Offset(x,y),
										androidx.compose.ui.geometry.Size(width,height), androidx.compose.ui.geometry.CornerRadius(gap))
									if (option != LibraryLayout.ICONS) {
										val start = if (one) width + gap * 2 else x
										val base = if (one) y + height / 2 else height + gap
										drawLine(tint, androidx.compose.ui.geometry.Offset(start,base),
											androidx.compose.ui.geometry.Offset(start + (if (one) size.width * .57f else width * .76f),base), 2.dp.toPx())
									}
								}
							}
							Row(verticalAlignment = Alignment.CenterVertically) {
								Text(option.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
								if (active) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp))
							}
						}
					}
				}
			}
		}
		Spacer(Modifier.height(16.dp))
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			Column(Modifier.weight(1f).padding(end = 12.dp)) {
				Text("All library titles", style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
				Text("Check for new chapters in the background, including future additions.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
			}
			Switch(checked = alerts, onCheckedChange = { enabled ->
				alerts = enabled
				settings.allLibraryAlerts = enabled
				message = if (!enabled) "Using category tracking" else "Preparing chapter checks…"
				lifecycleScope.launch {
					try {
						tracking.updateTracks()
						if (settings.isTrackerEnabled) scheduler.schedule()
						message = when {
							!enabled -> "Using category tracking"
							!settings.isTrackerEnabled || settings.trackerFrequencyFactor <= 0 -> "Turn on automatic updates in Settings."
							!settings.isTrackerNotificationsEnabled || !requireContext().checkNotificationPermission(null) ->
								"Allow notifications in Tomeki and Android settings for alerts."
							else -> "Chapter checks scheduled"
						}
					} catch (e: kotlinx.coroutines.CancellationException) { throw e }
					catch (_: Exception) { message = "Could not schedule chapter checks. Try again." }
				}
			})
		}
		if (message.isNotEmpty()) Text(message, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = colors.primary)
	}

	companion object {
		const val TAB_DISPLAY = 0
		private const val ARG_INITIAL_TAB = "initial_tab"

		fun newInstance(initialTab: Int = TAB_DISPLAY) = FavouritesFilterSortSheet().apply {
			arguments = bundleOf(ARG_INITIAL_TAB to initialTab)
		}
	}
}
