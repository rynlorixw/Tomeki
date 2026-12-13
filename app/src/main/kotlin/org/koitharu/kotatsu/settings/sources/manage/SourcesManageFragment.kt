package org.koitharu.kotatsu.settings.sources.manage

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.SearchView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getLocale
import org.koitharu.kotatsu.core.model.titleResId
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.addMenuProvider
import org.koitharu.kotatsu.core.util.ext.getDisplayName
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.settings.SettingsActivity
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import org.koitharu.kotatsu.settings.compose.MultiChoiceDialog
import org.koitharu.kotatsu.settings.compose.PillSegmentedToggle
import org.koitharu.kotatsu.settings.compose.SettingsSwitch
import org.koitharu.kotatsu.settings.compose.TonalFilterPill
import org.koitharu.kotatsu.settings.compose.groupItemShape
import org.koitharu.kotatsu.settings.sources.SourceSettingsFragment
import java.util.Locale
import javax.inject.Inject

private enum class ManageSourcesTab(val label: String) {
	ENABLED("Enabled"),
	ALL("All"),
	DISABLED("Disabled"),
}

@AndroidEntryPoint
class SourcesManageFragment : Fragment() {

	@Inject
	lateinit var settings: AppSettings

	private val viewModel by viewModels<SourcesManageViewModel>()

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	): View = ComposeView(requireContext()).apply {
		setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		setContent {
			KurohaTheme {
				val allSources by viewModel.allBuiltInSources.collectAsState()
				val query by viewModel.searchQuery.collectAsState()
				val selectedTypes by viewModel.selectedContentTypes.collectAsState()
				val selectedLocales by viewModel.selectedLocales.collectAsState()

				SourcesManageScreen(
					sources = allSources,
					query = query,
					availableTypes = viewModel.availableContentTypes,
					initialTypes = selectedTypes,
					availableLocales = viewModel.availableLocales,
					initialLocales = selectedLocales,
					onToggle = { source, enabled -> viewModel.setEnabled(source, enabled) },
					onTogglePin = { source, pinned -> viewModel.setPinned(source, pinned) },
					onOpenSettings = { source ->
						(activity as? SettingsActivity)?.openFragment(
							fragmentClass = SourceSettingsFragment::class.java,
							args = Bundle(1).apply { putString(AppRouter.KEY_SOURCE, source.name) },
							isFromRoot = false,
						)
					},
					onEnableBatch = viewModel::enableBatch,
					onApplyGlobalFilters = viewModel::applySourceFilters,
				)
			}
		}
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
		super.onViewCreated(view, savedInstanceState)
		addMenuProvider(SourcesMenuProvider())
	}

	override fun onResume() {
		super.onResume()
		activity?.setTitle(R.string.manage_sources)
	}

	private inner class SourcesMenuProvider :
		MenuProvider,
		MenuItem.OnActionExpandListener,
		SearchView.OnQueryTextListener {

		override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
			menuInflater.inflate(R.menu.opt_sources, menu)
			val searchMenuItem = menu.findItem(R.id.action_search)
			searchMenuItem.setOnActionExpandListener(this)
			val searchView = searchMenuItem.actionView as SearchView
			searchView.setOnQueryTextListener(this)
			searchView.setIconifiedByDefault(false)
			searchView.queryHint = searchMenuItem.title
		}

		override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
			R.id.action_disable_all -> {
				viewModel.disableAll()
				true
			}

			R.id.action_no_nsfw -> {
				settings.isNsfwContentDisabled = !menuItem.isChecked
				true
			}

			else -> false
		}

		override fun onPrepareMenu(menu: Menu) {
			super.onPrepareMenu(menu)
			menu.findItem(R.id.action_no_nsfw).isChecked = settings.isNsfwContentDisabled
			menu.findItem(R.id.action_disable_all).isVisible = !settings.isAllSourcesEnabled
		}

		override fun onMenuItemActionExpand(item: MenuItem): Boolean {
			(activity as? AppBarOwner)?.appBar?.setExpanded(false, true)
			return true
		}

		override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
			(item.actionView as SearchView).setQuery("", false)
			return true
		}

		override fun onQueryTextSubmit(query: String?): Boolean = false

		override fun onQueryTextChange(newText: String?): Boolean {
			viewModel.performSearch(newText)
			return true
		}
	}
}

@Composable
private fun SourcesManageScreen(
	sources: List<BuiltInSourceEntry>,
	query: String,
	availableTypes: List<ContentType>,
	initialTypes: Set<ContentType>,
	availableLocales: List<Locale>,
	initialLocales: Set<Locale>,
	onToggle: (ParserMangaSource, Boolean) -> Unit,
	onTogglePin: (ParserMangaSource, Boolean) -> Unit,
	onOpenSettings: (ParserMangaSource) -> Unit,
	onEnableBatch: (List<ParserMangaSource>) -> Unit,
	onApplyGlobalFilters: (Set<ContentType>, Set<Locale>) -> Unit,
) {
	val context = LocalContext.current
	val cs = MaterialTheme.colorScheme
	var statusFilter by remember { mutableStateOf(ManageSourcesTab.ENABLED) }
	var filterTypes by remember { mutableStateOf<Set<ContentType>>(emptySet()) }
	var filterLocales by remember { mutableStateOf<Set<Locale>>(emptySet()) }
	var showTypesDialog by remember { mutableStateOf(false) }
	var showLocalesDialog by remember { mutableStateOf(false) }

	if (showTypesDialog) {
		val entries = availableTypes.map { context.getString(it.titleResId) }
		val selectedIndices = availableTypes.indices.filter { availableTypes[it] in filterTypes }.toSet()
		MultiChoiceDialog(
			title = stringResource(R.string.categories),
			entries = entries,
			selectedIndices = selectedIndices,
			onConfirm = { indices ->
				filterTypes = indices.mapTo(HashSet()) { availableTypes[it] }
			},
			onDismiss = { showTypesDialog = false },
			icon = R.drawable.ic_tag,
		)
	}

	if (showLocalesDialog) {
		val entries = availableLocales.map { it.getDisplayName(context) }
		val selectedIndices = availableLocales.indices.filter { availableLocales[it] in filterLocales }.toSet()
		MultiChoiceDialog(
			title = stringResource(R.string.languages),
			entries = entries,
			selectedIndices = selectedIndices,
			onConfirm = { indices ->
				filterLocales = indices.mapTo(HashSet()) { availableLocales[it] }
			},
			onDismiss = { showLocalesDialog = false },
			icon = R.drawable.ic_language,
		)
	}

	val effectiveTab = if (query.isNotEmpty() && statusFilter == ManageSourcesTab.ENABLED) {
		ManageSourcesTab.ALL
	} else {
		statusFilter
	}

	val filtered = remember(sources, query, effectiveTab, filterTypes, filterLocales) {
		val q = query.trim()
		sources.filter { entry ->
			val matchesStatus = when (effectiveTab) {
				ManageSourcesTab.ALL -> true
				ManageSourcesTab.DISABLED -> !entry.isEnabled
				ManageSourcesTab.ENABLED -> entry.isEnabled
			}
			val matchesType = filterTypes.isEmpty() || entry.source.contentType in filterTypes
			val matchesLocale = filterLocales.isEmpty() || entry.source.getLocale() in filterLocales
			val matchesQuery = q.isEmpty() || entry.title.contains(q, ignoreCase = true)
			matchesStatus && matchesType && matchesLocale && matchesQuery
		}
	}

	val categoriesLabel = if (filterTypes.isEmpty()) {
		stringResource(R.string.categories)
	} else {
		"${stringResource(R.string.categories)} (${filterTypes.size})"
	}
	val languagesLabel = if (filterLocales.isEmpty()) {
		stringResource(R.string.languages)
	} else {
		"${stringResource(R.string.languages)} (${filterLocales.size})"
	}

	val disabledInView = remember(filtered) {
		filtered.filter { !it.isEnabled }.map { it.source }
	}

	Column(
		modifier = Modifier
			.fillMaxSize()
			.navigationBarsPadding(),
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 16.dp, vertical = 10.dp),
			verticalArrangement = Arrangement.spacedBy(10.dp),
		) {
			PillSegmentedToggle(
				options = ManageSourcesTab.entries.map { it to it.label },
				selected = effectiveTab,
				onSelect = { statusFilter = it },
			)

			Row(
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				verticalAlignment = Alignment.CenterVertically,
				modifier = Modifier.fillMaxWidth(),
			) {
				TonalFilterPill(
					selected = filterTypes.isNotEmpty(),
					label = categoriesLabel,
					leadingIconRes = R.drawable.ic_tag,
					onClick = { showTypesDialog = true },
					modifier = Modifier.weight(1f),
				)
				TonalFilterPill(
					selected = filterLocales.isNotEmpty(),
					label = languagesLabel,
					leadingIconRes = R.drawable.ic_language,
					onClick = { showLocalesDialog = true },
					modifier = Modifier.weight(1f),
				)
				if (filterTypes.isNotEmpty() || filterLocales.isNotEmpty()) {
					TextButton(
						onClick = {
							val typesToApply = filterTypes.ifEmpty { initialTypes.ifEmpty { setOf(ContentType.MANGA) } }
							val localesToApply = filterLocales.ifEmpty { initialLocales.ifEmpty { setOf(Locale.ROOT) } }
							onApplyGlobalFilters(typesToApply, localesToApply)
						},
					) {
						Text(stringResource(R.string.apply))
					}
				}
			}

			Row(
				verticalAlignment = Alignment.CenterVertically,
				modifier = Modifier.fillMaxWidth(),
			) {
				Text(
					text = "${filtered.size} shown • ${sources.count { it.isEnabled }}/${sources.size} enabled",
					style = MaterialTheme.typography.bodySmall,
					color = cs.onSurfaceVariant,
					modifier = Modifier.weight(1f),
				)
				if (disabledInView.isNotEmpty() && disabledInView.size <= 50) {
					FilledTonalButton(
						onClick = { onEnableBatch(disabledInView) },
						contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
					) {
						Text("Enable (${disabledInView.size})")
					}
				}
			}
		}

		LazyColumn(
			contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 24.dp),
			verticalArrangement = Arrangement.spacedBy(2.dp),
			modifier = Modifier
				.fillMaxWidth()
				.weight(1f),
		) {
			itemsIndexed(filtered, key = { _, entry -> entry.source.name }) { index, entry ->
				Surface(
					onClick = {
						if (entry.isEnabled) {
							onOpenSettings(entry.source)
						} else {
							onToggle(entry.source, true)
						}
					},
					shape = groupItemShape(index, filtered.size),
					color = cs.surfaceContainer,
					modifier = Modifier.fillMaxWidth(),
				) {
					Row(
						verticalAlignment = Alignment.CenterVertically,
						modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
					) {
						Column(modifier = Modifier.weight(1f)) {
							Text(
								text = entry.title,
								style = MaterialTheme.typography.bodyLarge,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
							)
							val subtitle = if (entry.isPinned) {
								"${entry.localeLabel} • ${entry.contentTypeLabel} • Pinned"
							} else {
								"${entry.localeLabel} • ${entry.contentTypeLabel}"
							}
							Text(
								text = subtitle,
								style = MaterialTheme.typography.bodySmall,
								color = cs.onSurfaceVariant,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
							)
						}
						if (entry.isEnabled) {
							IconButton(
								onClick = { onTogglePin(entry.source, !entry.isPinned) },
								modifier = Modifier.size(36.dp),
							) {
								Icon(
									painter = painterResource(R.drawable.ic_pin),
									contentDescription = null,
									tint = if (entry.isPinned) cs.primary else cs.onSurfaceVariant,
									modifier = Modifier.size(18.dp),
								)
							}
							IconButton(
								onClick = { onOpenSettings(entry.source) },
								modifier = Modifier.size(36.dp),
							) {
								Icon(
									painter = painterResource(R.drawable.ic_settings),
									contentDescription = stringResource(R.string.settings),
									tint = cs.onSurfaceVariant,
									modifier = Modifier.size(18.dp),
								)
							}
						}
						Spacer(Modifier.width(6.dp))
						SettingsSwitch(
							checked = entry.isEnabled,
							onCheckedChange = { onToggle(entry.source, it) },
						)
					}
				}
			}
		}
		Spacer(Modifier.height(4.dp))
	}
}
