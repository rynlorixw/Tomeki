package org.koitharu.kotatsu.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.fragment.app.viewModels
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.settings.compose.SettingsSwitch
import org.koitharu.kotatsu.sync.ui.SyncEvent
import org.koitharu.kotatsu.sync.ui.SyncSettingsViewModel
import org.koitharu.kotatsu.sync.ui.SyncUiState
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.dialog.showConfirmDialog
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.scrobbling.bulk.BulkTrackFragment
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblerService
import org.koitharu.kotatsu.scrobbling.common.domain.model.TrackerTitleLanguage
import org.koitharu.kotatsu.scrobbling.common.ui.ScrobblerAuthHelper
import org.koitharu.kotatsu.settings.compose.ActionSettingsItem
import org.koitharu.kotatsu.settings.compose.ChoiceDialog
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import org.koitharu.kotatsu.settings.compose.ListSettingsItem
import org.koitharu.kotatsu.settings.compose.NavigationSettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberIntPref
import org.koitharu.kotatsu.settings.compose.rememberStringPref
import org.koitharu.kotatsu.settings.discord.DiscordSettingsFragment
import javax.inject.Inject

@AndroidEntryPoint
class ServicesSettingsFragment : BaseComposeSettingsFragment(R.string.services) {

	@Inject
	lateinit var settings: AppSettings

	@Inject
	lateinit var scrobblerAuthHelper: ScrobblerAuthHelper

	private val syncViewModel by viewModels<SyncSettingsViewModel>()
	private val scrobblerSummary = MutableStateFlow<Map<ScrobblerService, String?>>(emptyMap())

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			KurohaTheme {
				val summaries by scrobblerSummary.collectAsState()
				val syncState by syncViewModel.uiState.collectAsState()
				val isSyncing by syncViewModel.isSyncing.collectAsState(initial = false)
				ServicesScreen(
					scrobblerSummaries = summaries,
					syncState = syncState,
					isSyncing = isSyncing,
					onConfigureSyncYomi = syncViewModel::configureSyncYomi,
					onSyncYomiNow = syncViewModel::syncYomiNow,
					onDisconnectSyncYomi = syncViewModel::disconnectSyncYomi,
					onOpenBulkTrack = {
						(activity as? SettingsActivity)?.openFragment(
							BulkTrackFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
					onOpenSuggestions = {
						(activity as? SettingsActivity)?.openFragment(
							SuggestionsSettingsFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
					onOpenStatistics = router::openStatistic,
					onScrobblerClick = ::handleScrobblerClick,
					onOpenDiscord = {
						(activity as? SettingsActivity)?.openFragment(
							DiscordSettingsFragment::class.java,
							null,
							isFromRoot = false,
						)
					},
				)
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		syncViewModel.events.observeEvent(viewLifecycleOwner) { event ->
			when (event) {
				is SyncEvent.Message ->
					Snackbar.make(requireView(), event.resId, Snackbar.LENGTH_SHORT).show()

				is SyncEvent.Error -> {
					val message = event.message ?: getString(R.string.sync_error)
					showConfirmDialog(
						context = requireContext(),
						icon = R.drawable.ic_sync_problem,
						title = getString(R.string.sync_error),
						message = message,
						secondaryLabel = "Copy",
						onSecondary = {
							val clipboard = requireContext()
								.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
							clipboard.setPrimaryClip(ClipData.newPlainText("sync error", message))
						},
						onConfirm = {},
					)
				}

				else -> Unit
			}
		}
	}

	override fun onResume() {
		super.onResume()
		refreshScrobblers()
	}

	private fun refreshScrobblers() {
		ScrobblerService.values().forEach { svc -> refreshScrobblerSummary(svc) }
	}

	private fun refreshScrobblerSummary(service: ScrobblerService) {
		val current = scrobblerSummary.value.toMutableMap()
		if (!scrobblerAuthHelper.isAuthorized(service)) {
			current[service] = getString(R.string.disabled)
			scrobblerSummary.value = current
			return
		}
		val cached = scrobblerAuthHelper.getCachedUser(service)?.nickname
		if (cached != null) {
			current[service] = getString(R.string.logged_in_as, cached)
			scrobblerSummary.value = current
			return
		}
		current[service] = getString(R.string.loading_)
		scrobblerSummary.value = current
		lifecycleScope.launch {
			val text = withContext(Dispatchers.Default) {
				runCatching {
					val user = scrobblerAuthHelper.getUser(service)
					getString(R.string.logged_in_as, user.nickname)
				}.getOrElse {
					it.printStackTraceDebug()
					it.getDisplayMessage(resources)
				}
			}
			scrobblerSummary.value = scrobblerSummary.value + (service to text)
		}
	}

	private fun handleScrobblerClick(service: ScrobblerService) {
		if (!scrobblerAuthHelper.isAuthorized(service)) {
			confirmScrobblerAuth(service)
		} else {
			router.openScrobblerSettings(service)
		}
	}

	private fun confirmScrobblerAuth(service: ScrobblerService) {
		val context = context ?: return
		showConfirmDialog(
			context = context,
			icon = if (service.isBitmapIcon) R.drawable.ic_sync else service.iconResId,
			title = context.getString(service.titleResId),
			message = context.getString(R.string.scrobbler_auth_intro, context.getString(service.titleResId)),
			confirmLabel = context.getString(R.string.sign_in),
		) {
			scrobblerAuthHelper.startAuth(context, service).onFailure {
				Snackbar.make(
					requireView(),
					it.getDisplayMessage(resources),
					Snackbar.LENGTH_LONG,
				).show()
			}
		}
	}
}

@Composable
private fun ServicesScreen(
	scrobblerSummaries: Map<ScrobblerService, String?>,
	syncState: SyncUiState,
	isSyncing: Boolean,
	onConfigureSyncYomi: (String, String) -> Unit,
	onSyncYomiNow: () -> Unit,
	onDisconnectSyncYomi: () -> Unit,
	onOpenBulkTrack: () -> Unit,
	onOpenSuggestions: () -> Unit,
	onOpenStatistics: () -> Unit,
	onScrobblerClick: (ScrobblerService) -> Unit,
	onOpenDiscord: () -> Unit,
) {
	var showSyncYomiDialog by remember { mutableStateOf(false) }
	var suggestionsEnabled by rememberBooleanPref(AppSettings.KEY_SUGGESTIONS, false)
	var relatedManga by rememberBooleanPref(AppSettings.KEY_RELATED_MANGA, true)
	var statsEnabled by rememberBooleanPref(AppSettings.KEY_STATS_ENABLED, true)
	var readingTime by rememberBooleanPref(AppSettings.KEY_READING_TIME, true)
	var syncTrackingProgress by rememberBooleanPref(AppSettings.KEY_SCROBBLING_PROGRESS_SYNC, true)
	var trackerTitleLanguage by rememberStringPref(
		AppSettings.KEY_TRACKER_TITLE_LANGUAGE,
		TrackerTitleLanguage.ENGLISH.name,
	)

	var eyeReminder by rememberBooleanPref(AppSettings.KEY_EYE_REMINDER, false)
	var eyeReminderInterval by rememberIntPref(
		AppSettings.KEY_EYE_REMINDER_INTERVAL,
		AppSettings.EYE_REMINDER_DEFAULT_INTERVAL,
	)
	var showIntervalDialog by remember { mutableStateOf(false) }
	val resources = LocalContext.current.resources

	val enabledLabel = stringResource(R.string.enabled)
	val disabledLabel = stringResource(R.string.disabled)

	if (showIntervalDialog) {
		val intervals = listOf(15 * 60, 20 * 60, 30 * 60, 45 * 60, 60 * 60)
		ChoiceDialog(
			title = stringResource(R.string.eye_reminder_interval),
			entries = intervals.map { eyeReminderDuration(resources, it) },
			selectedIndex = intervals.indexOf(eyeReminderInterval),
			onSelect = {
				eyeReminderInterval = intervals[it]
				eyeReminder = true
			},
			onDismiss = { showIntervalDialog = false },
			icon = R.drawable.ic_eye_tracking,
		)
	}

	SettingsScaffold {
		item {
			SettingsGroup(title = "General") {
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.suggestions),
						subtitle = if (suggestionsEnabled) enabledLabel else disabledLabel,
						icon = R.drawable.ic_suggestion,
						
						shape = pos.shape,
						onClick = onOpenSuggestions,
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.related_manga),
						subtitle = stringResource(R.string.related_manga_summary),
						checked = relatedManga,
						onCheckedChange = { relatedManga = it },
						icon = R.drawable.ic_heart_outline,
						
						shape = pos.shape,
					)
				}
				item { pos ->
					// Combined row: tapping the row opens the statistics page, the trailing
					// switch (split off by a divider) toggles collection on/off.
					SettingsItem(
						title = stringResource(R.string.reading_stats),
						subtitle = if (statsEnabled) enabledLabel else disabledLabel,
						icon = R.drawable.ic_timelapse,
						shape = pos.shape,
						onClick = onOpenStatistics,
						trailing = {
							Row(verticalAlignment = Alignment.CenterVertically) {
								VerticalDivider(modifier = Modifier.height(32.dp))
								Spacer(Modifier.width(14.dp))
								SettingsSwitch(
									checked = statsEnabled,
									onCheckedChange = { statsEnabled = it },
								)
							}
						},
					)
				}
				item { pos ->
					SwitchSettingsItem(
						title = stringResource(R.string.reading_time_estimation),
						subtitle = stringResource(R.string.reading_time_estimation_summary),
						checked = readingTime,
						onCheckedChange = { readingTime = it },
						icon = R.drawable.ic_timer,

						shape = pos.shape,
					)
				}
				item { pos ->
					// Same split row as reading stats: the row picks the interval, the switch toggles.
					SettingsItem(
						title = stringResource(R.string.eye_reminder),
						subtitle = if (eyeReminder) {
							stringResource(R.string.eye_reminder_summary, eyeReminderDuration(resources, eyeReminderInterval))
						} else {
							disabledLabel
						},
						icon = R.drawable.ic_eye_tracking,
						shape = pos.shape,
						onClick = { showIntervalDialog = true },
						trailing = {
							Row(verticalAlignment = Alignment.CenterVertically) {
								VerticalDivider(modifier = Modifier.height(32.dp))
								Spacer(Modifier.width(14.dp))
								SettingsSwitch(
									checked = eyeReminder,
									onCheckedChange = { eyeReminder = it },
								)
							}
						},
					)
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			Column {
				SettingsGroup(title = stringResource(R.string.tracking)) {
					item { pos ->
						SwitchSettingsItem(
							title = stringResource(R.string.sync_progress_from_tracking),
							subtitle = stringResource(R.string.sync_progress_from_tracking_summary),
							checked = syncTrackingProgress,
							onCheckedChange = { syncTrackingProgress = it },
							icon = R.drawable.ic_sync_alt,
							main = true,
						)
					}
				}
				Spacer(Modifier.height(8.dp).fillMaxWidth())
				SettingsGroup {
					item { pos ->
						NavigationSettingsItem(
							title = stringResource(R.string.bulk_track),
							subtitle = stringResource(R.string.bulk_track_summary),
							icon = R.drawable.ic_bulk_track,
							shape = pos.shape,
							onClick = onOpenBulkTrack,
						)
					}
					item { pos ->
						val languages = TrackerTitleLanguage.entries
						ListSettingsItem(
							title = stringResource(R.string.tracker_title_language),
							entries = languages.map { stringResource(it.titleResId) },
							entryValues = languages.map { it.name },
							selectedValue = trackerTitleLanguage,
							onValueChange = { trackerTitleLanguage = it },
							icon = R.drawable.ic_tracker_language,
							shape = pos.shape,
						)
					}
				}
				Spacer(Modifier.height(8.dp).fillMaxWidth())
				val services = listOf(
					ScrobblerService.ANILIST to R.drawable.ic_anilist,
					ScrobblerService.COMICK to R.drawable.ic_comick,
					ScrobblerService.KITSU to R.drawable.ic_kitsu,
					ScrobblerService.MAL to R.drawable.ic_mal,
					ScrobblerService.MANGABAKA to R.drawable.ic_mangabaka,
					ScrobblerService.SHIKIMORI to R.drawable.ic_shikimori,
				)
				SettingsGroup {
					services.forEach { (svc, icon) ->
						item { pos ->
							ActionSettingsItem(
								title = stringResource(svc.titleResId),
								subtitle = scrobblerSummaries[svc],
								icon = icon,
								tintIcon = !svc.isBitmapIcon,
								shape = pos.shape,
								onClick = { onScrobblerClick(svc) },
							)
						}
					}
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = stringResource(R.string.syncyomi)) {
				item { pos ->
					ActionSettingsItem(
						title = stringResource(R.string.syncyomi_configure),
						subtitle = if (syncState.isSyncYomiConfigured) {
							syncState.syncYomiServerUrl
						} else {
							stringResource(R.string.syncyomi_summary)
						},
						icon = R.drawable.ic_sync,
						shape = pos.shape,
						enabled = !isSyncing,
						onClick = { showSyncYomiDialog = true },
					)
				}
				if (syncState.isSyncYomiConfigured) {
					item { pos ->
						val yomiSubtitle = when {
							isSyncing -> stringResource(R.string.sync_syncing)
							!syncState.syncYomiLastError.isNullOrBlank() -> syncState.syncYomiLastError
							syncState.syncYomiLastSync > 0L -> stringResource(
								R.string.sync_last,
								DateUtils.getRelativeTimeSpanString(syncState.syncYomiLastSync).toString(),
							)
							else -> stringResource(R.string.sync_never)
						}
						val summary = if (!isSyncing && syncState.syncYomiLastError.isNullOrBlank() &&
							syncState.syncYomiSkippedCount > 0
						) {
							stringResource(R.string.syncyomi_partial_summary, yomiSubtitle,
								syncState.syncYomiExportedCount, syncState.syncYomiSkippedCount)
						} else yomiSubtitle
						ActionSettingsItem(
							title = stringResource(R.string.sync_now),
							subtitle = summary,
							icon = R.drawable.ic_sync_alt,
							shape = pos.shape,
							enabled = !isSyncing,
							onClick = onSyncYomiNow,
						)
					}
					item { pos ->
						ActionSettingsItem(
							title = stringResource(R.string.syncyomi_disconnect),
							icon = R.drawable.ic_delete,
							shape = pos.shape,
							enabled = !isSyncing,
							onClick = onDisconnectSyncYomi,
						)
					}
				}
			}
		}
		item { Spacer(Modifier.height(8.dp).fillMaxWidth()) }
		item {
			SettingsGroup(title = "External") {
				item { pos ->
					NavigationSettingsItem(
						title = stringResource(R.string.discord_rpc),
						subtitle = stringResource(R.string.discord_rpc_summary),
						icon = R.drawable.ic_discord,
						
						shape = pos.shape,
						onClick = onOpenDiscord,
					)
				}
			}
		}
		item { Spacer(Modifier.height(24.dp).fillMaxWidth()) }
	}

	if (showSyncYomiDialog) {
		var urlInput by remember { mutableStateOf(syncState.syncYomiServerUrl) }
		var keyInput by remember { mutableStateOf(syncState.syncYomiApiKey) }
		AlertDialog(
			onDismissRequest = { showSyncYomiDialog = false },
			title = { Text(stringResource(R.string.syncyomi)) },
			text = {
				Column {
					OutlinedTextField(
						value = urlInput,
						onValueChange = { urlInput = it },
						label = { Text(stringResource(R.string.syncyomi_server_url)) },
						placeholder = { Text(stringResource(R.string.syncyomi_server_url_hint)) },
						singleLine = true,
						modifier = Modifier.fillMaxWidth(),
					)
					Spacer(Modifier.height(12.dp))
					OutlinedTextField(
						value = keyInput,
						onValueChange = { keyInput = it },
						label = { Text(stringResource(R.string.syncyomi_api_key)) },
						singleLine = true,
						modifier = Modifier.fillMaxWidth(),
					)
				}
			},
			confirmButton = {
				TextButton(
					onClick = {
						showSyncYomiDialog = false
						onConfigureSyncYomi(urlInput, keyInput)
					},
					enabled = urlInput.isNotBlank() && keyInput.isNotBlank(),
				) {
					Text(stringResource(R.string.save))
				}
			},
			dismissButton = {
				TextButton(onClick = { showSyncYomiDialog = false }) {
					Text(stringResource(android.R.string.cancel))
				}
			},
		)
	}
}

private fun eyeReminderDuration(resources: android.content.res.Resources, seconds: Int): String {
	val minutes = seconds / 60
	return if (minutes >= 60) "${minutes / 60}h" else "${minutes}m"
}
