package org.koitharu.kotatsu.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.github.AppUpdateRepository
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.settings.compose.NavigationSettingsItem
import org.koitharu.kotatsu.settings.compose.SwitchSettingsItem
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.about.AboutSettingsFragment
import org.koitharu.kotatsu.settings.compose.BaseComposeSettingsFragment
import org.koitharu.kotatsu.settings.compose.CategoryPalette
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import org.koitharu.kotatsu.settings.compose.SettingsGroup
import org.koitharu.kotatsu.settings.compose.SettingsItem
import org.koitharu.kotatsu.settings.compose.SettingsScaffold
import org.koitharu.kotatsu.settings.search.SettingsSearchMenuProvider
import org.koitharu.kotatsu.settings.search.SettingsSearchViewModel
import org.koitharu.kotatsu.settings.sources.SourcesSettingsFragment
import org.koitharu.kotatsu.settings.tracker.TrackerSettingsFragment
import org.koitharu.kotatsu.sync.SyncFeature
import javax.inject.Inject

/**
 * Modern M3 Compose settings landing screen for Kuroha.
 * Uses M3 LargeTopAppBar and rounded SettingsGroup with dynamic-corner-radius pattern.
 */
@AndroidEntryPoint
class RootSettingsFragment : BaseComposeSettingsFragment(R.string.settings) {

	@Inject
	lateinit var appUpdateRepository: AppUpdateRepository

	private val searchViewModel: SettingsSearchViewModel by activityViewModels()

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			KurohaTheme {
				val update by appUpdateRepository.observeAvailableUpdate().collectAsState()
				RootSettingsContent(
					appVersion = BuildConfig.VERSION_NAME,
					updateAvailable = update != null,
					onSectionClick = { section -> openSection(section) },
					onUpdateClick = { router.openAppUpdate() },
					onOpenCategories = router::openFavoriteCategories,

				)
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		requireActivity().addMenuProvider(
			SettingsSearchMenuProvider(searchViewModel),
			viewLifecycleOwner,
		)
	}


	private fun openSection(section: SettingsSection) {
		val activity = activity as? SettingsActivity ?: return
		activity.openFragment(section.fragmentClass ?: return, null, isFromRoot = true)
	}
}

enum class SettingsSection(
	val titleRes: Int,
	val iconRes: Int,
	val paletteKey: String,
	val summaryRes: IntArray,
	val fragmentClass: Class<out Fragment>?,
) {
	SYNC(
		R.string.google_drive_sync, R.drawable.ic_gdrive, "sync",
		intArrayOf(R.string.sync_sign_in, R.string.sync_frequency),
		SyncFeature.settingsFragmentClass,
	),
	APPEARANCE(
		R.string.appearance, R.drawable.ic_appearance, "appearance",
		intArrayOf(R.string.theme, R.string.list_mode, R.string.language),
		AppearanceSettingsFragment::class.java,
	),
	SOURCES(
		R.string.sources_and_extensions, R.drawable.ic_manga_source, "sources",
		intArrayOf(R.string.manage_sources, R.string.extensions_catalog, R.string.sort_order),
		SourcesSettingsFragment::class.java,
	),
	READER(
		R.string.reader_settings, R.drawable.ic_auto_stories, "reader",
		intArrayOf(R.string.read_mode, R.string.scale_mode, R.string.switch_pages),
		ReaderSettingsFragment::class.java,
	),
	STORAGE(
		R.string.storage_and_network, R.drawable.ic_storage, "storage",
		intArrayOf(R.string.storage_usage, R.string.proxy, R.string.prefetch_content),
		StorageAndNetworkSettingsFragment::class.java,
	),
	DOWNLOADS(
		R.string.downloads, R.drawable.ic_download, "downloads",
		intArrayOf(R.string.manga_save_location, R.string.downloads_wifi_only),
		DownloadsSettingsFragment::class.java,
	),
	BACKUP(
		R.string.backup_restore, R.drawable.ic_backup_restore, "backup",
		intArrayOf(R.string.restore_backup),
		BackupSettingsFragment::class.java,
	),
	TRACKER(
		R.string.check_for_new_chapters, R.drawable.ic_notification, "tracker",
		intArrayOf(R.string.track_sources, R.string.notifications_settings),
		TrackerSettingsFragment::class.java,
	),
	SERVICES(
		R.string.services, R.drawable.ic_services, "services",
		intArrayOf(R.string.suggestions, R.string.tracking),
		ServicesSettingsFragment::class.java,
	),
	PRIVACY(
		R.string.privacy_and_content, R.drawable.ic_shield, "privacy",
		intArrayOf(R.string.app_security, R.string.adult_content),
		PrivacySettingsFragment::class.java,
	),
	ABOUT(
		R.string.about, R.drawable.ic_info_outline, "about",
		IntArray(0),
		AboutSettingsFragment::class.java,
	),
}


@Composable
private fun RootSettingsContent(
	appVersion: String,
	updateAvailable: Boolean,
	onSectionClick: (SettingsSection) -> Unit,
	onUpdateClick: () -> Unit,
	onOpenCategories: () -> Unit,
) {
	var checkDuplicates by rememberBooleanPref(AppSettings.KEY_CHECK_DUPLICATES, true)
	SettingsScaffold {
		if (updateAvailable) {
			item {
				UpdateBanner(onClick = onUpdateClick)
			}
			item { Spacer(Modifier.height(12.dp).fillMaxWidth()) }
		}
		for ((heading, sections) in settingsGroups) {
			item {
				val standalone = heading == R.string.about
				SettingsGroup(
					modifier = if (standalone) Modifier.padding(top = 12.dp) else Modifier,
					title = if (standalone) null else stringResource(heading),
				) {
					if (heading == R.string.tmk_settings_library) {
						item { pos ->
							NavigationSettingsItem(
								title = stringResource(R.string.manage_categories),
								icon = R.drawable.ic_label,
								shape = pos.shape,
								onClick = onOpenCategories,
							)
						}
						item { pos ->
							SwitchSettingsItem(
								title = stringResource(R.string.duplicates_check),
								subtitle = stringResource(R.string.duplicates_check_summary),
								checked = checkDuplicates,
								onCheckedChange = { checkDuplicates = it },
								icon = R.drawable.ic_duplicate,
								shape = pos.shape,
							)
						}
					}
					sections.filter { it.fragmentClass != null }.forEach { section ->
						item { pos ->
							val subtitle = if (section == SettingsSection.ABOUT) {
								appVersion
							} else {
								section.summaryRes.map { stringResource(it) }.joinToString()
							}
							SettingsItem(
								title = stringResource(section.titleRes),
								subtitle = subtitle,
								icon = section.iconRes,
								iconColors = CategoryPalette.forKey(section.paletteKey),
								shape = pos.shape,
								onClick = { onSectionClick(section) },
							)
						}
					}
				}
			}
		}
	}
}

private val settingsGroups = listOf(
	R.string.tmk_settings_reading to listOf(SettingsSection.APPEARANCE, SettingsSection.READER, SettingsSection.TRACKER),
	R.string.tmk_settings_library to listOf(SettingsSection.SOURCES, SettingsSection.DOWNLOADS, SettingsSection.STORAGE, SettingsSection.BACKUP),
	R.string.tmk_settings_privacy to listOf(SettingsSection.PRIVACY, SettingsSection.SYNC, SettingsSection.SERVICES),
	R.string.about to listOf(SettingsSection.ABOUT),
)

@Composable
private fun UpdateBanner(onClick: () -> Unit) {
	val cs = MaterialTheme.colorScheme
	Surface(
		modifier = Modifier.fillMaxWidth(),
		shape = RoundedCornerShape(24.dp),
		color = cs.primaryContainer,
		onClick = onClick,
	) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 16.dp, vertical = 16.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(
				painter = painterResource(R.drawable.ic_app_update),
				contentDescription = null,
				tint = cs.onPrimaryContainer,
				modifier = Modifier.size(28.dp),
			)
			Spacer(Modifier.width(16.dp))
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = stringResource(R.string.app_update_available),
					style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.SemiBold,
					color = cs.onPrimaryContainer,
				)
				Text(
					text = stringResource(R.string.update),
					style = MaterialTheme.typography.bodySmall,
					color = cs.onPrimaryContainer.copy(alpha = 0.8f),
				)
			}
			Spacer(Modifier.width(8.dp))
			Icon(
				painter = painterResource(R.drawable.ic_arrow_forward),
				contentDescription = null,
				tint = cs.onPrimaryContainer,
				modifier = Modifier.size(22.dp),
			)
		}
	}
}
