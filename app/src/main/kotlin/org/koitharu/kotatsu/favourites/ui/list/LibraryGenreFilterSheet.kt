package org.koitharu.kotatsu.favourites.ui.list

import org.koitharu.kotatsu.favourites.domain.ShelfSelection
import org.koitharu.kotatsu.favourites.domain.ShelfPreset
import org.koitharu.kotatsu.favourites.domain.ShelfPresets
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus
import org.koitharu.kotatsu.favourites.domain.LibraryType
import org.koitharu.kotatsu.core.model.getTitle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koitharu.kotatsu.core.model.MangaSource as sourceOf
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.bundleOf
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet
import org.koitharu.kotatsu.core.ui.sheet.SheetContentPadding
import org.koitharu.kotatsu.core.ui.sheet.SheetRows
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.consume
import org.koitharu.kotatsu.core.util.ext.rememberHapticEffect
import org.koitharu.kotatsu.databinding.SheetListModeBinding
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.ui.container.FavouritesContainerViewModel.Companion.ID_TRACKING
import org.koitharu.kotatsu.favourites.ui.list.FavouritesListFragment.Companion.NO_ID
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.local.data.index.LocalMangaIndex
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import javax.inject.Inject

@AndroidEntryPoint
class LibraryGenreFilterSheet : BaseAdaptiveSheet<SheetListModeBinding>() {

	@Inject
	lateinit var settings: AppSettings

	@Inject
	lateinit var favouritesRepository: FavouritesRepository

	@Inject
	lateinit var localMangaIndex: LocalMangaIndex


	@Composable
	private fun ShelfMenu(label: String, items: List<String>, choose: (Int) -> Unit) {
		var open by remember { mutableStateOf(false) }
		Box {
			TextButton(onClick = { open = true }) {
				Text(label)
				Icon(painterResource(R.drawable.ic_expand_more), null)
			}
			DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
				items.forEachIndexed { index, item ->
					DropdownMenuItem(text = { Text(item) }, onClick = { open = false; choose(index) })
				}
			}
		}
	}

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
					FilterContent()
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

	@OptIn(ExperimentalLayoutApi::class)
	@Composable
	private fun FilterContent() {
		val colors = MaterialTheme.colorScheme
		val haptic = rememberHapticEffect()
		val scope = rememberCoroutineScope()
		val categoryId = remember { arguments?.getLong(ARG_CATEGORY_ID, NO_ID) ?: NO_ID }

		val lens by settings.shelfSelection.collectAsStateWithLifecycle()
		var excludeMode by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
		val types = remember { LibraryType.entries.filterNot { it in settings.libraryVisibility.hiddenTypes } }
		val prefs = remember { requireContext().getSharedPreferences("saved_shelf", 0) }
		val legacyName = stringResource(R.string.tmk_shelf_previous)
		val presets = remember(prefs, legacyName) { ShelfPresets(prefs, legacyName) }
		var sources by remember { mutableStateOf<List<org.koitharu.kotatsu.parsers.model.MangaSource>>(emptyList()) }
		val context = requireContext()
		val currentShelf = remember(categoryId) {
			parentFragmentManager.fragments.filterIsInstance<FavouritesListFragment>()
				.firstOrNull { it.categoryId == categoryId }?.getListViewModel()
		}
		val quick = currentShelf?.appliedFilterOptions?.collectAsStateWithLifecycle()?.value.orEmpty()
		var optionsFailed by remember { mutableStateOf(false) }
		var sourcesReady by remember { mutableStateOf(false) }
		LaunchedEffect(categoryId) {
			sources = runCatchingCancellable {
				withContext(Dispatchers.IO) {
					favouritesRepository.filterValues(categoryId == ID_TRACKING, tags = false)
						.map { sourceOf(it) }
						.filterNot { settings.isNsfwContentDisabled && it.isNsfw() }
						.distinctBy { it.name }.sortedBy { it.getTitle(context).lowercase() }
				}
			}.getOrElse { optionsFailed = true; emptyList() }
			sourcesReady = true
		}
		var allGenres by remember { mutableStateOf<List<String>>(emptyList()) }
		var selected by remember {
			mutableStateOf<Set<String>>(settings.libraryGenreFilters.mapTo(LinkedHashSet()) { normalizeGenreTitle(it) })
		}
		var search by remember { mutableStateOf("") }
		var sortOrder by remember { mutableStateOf(settings.allFavoritesSortOrder) }

		LaunchedEffect(categoryId) {
			if (categoryId != NO_ID && categoryId != ID_TRACKING) {
				val catOrder = withContext(Dispatchers.IO) {
					runCatching { favouritesRepository.getCategory(categoryId)?.order }.getOrNull()
				}
				if (catOrder != null) {
					sortOrder = catOrder
				}
			}
		}

		var loadedGenres by remember { mutableStateOf(false) }
		LaunchedEffect(categoryId) {
			allGenres = runCatchingCancellable {
				withContext(Dispatchers.IO) {
					val favTags = favouritesRepository.filterValues(categoryId == ID_TRACKING, tags = true)
					val visibility = settings.libraryVisibility
					val localTags = if (visibility.hiddenTitles.isEmpty() && visibility.hiddenTypes.isEmpty()) {
						runCatchingCancellable { localMangaIndex.getAvailableTags(skipNsfw = settings.isNsfwContentDisabled) }
							.getOrDefault(emptyList())
					} else emptyList()
					(favTags + localTags).asSequence().map { normalizeGenreTitle(it) }
						.filter { it.isNotBlank() }.distinctBy { it.lowercase() }
						.sortedBy { it.lowercase() }.toList()
				}
			}.getOrElse { optionsFailed = true; emptyList() }
			loadedGenres = true
		}

		var shown by remember(search) { mutableStateOf(30) }
		val visibleGenres = remember(allGenres, search) {
			val q = search.trim()
			if (q.isEmpty()) allGenres else allGenres.filter { it.contains(q, ignoreCase = true) }
		}

		val filterCount = selected.size + lens.count + quick.size
		val sortOptions = remember {
			listOf(
				SortChipOption(R.string.tomeki_recent_activity, ListSortOrder.RECENT_ACTIVITY, null, "", ""),
				SortChipOption(R.string.order_added, ListSortOrder.NEWEST, ListSortOrder.OLDEST, "↓", "↑"),
				SortChipOption(R.string.by_name, ListSortOrder.ALPHABETIC, ListSortOrder.ALPHABETIC_REVERSE, "A–Z", "Z–A"),
				SortChipOption(R.string.last_read, ListSortOrder.LAST_READ, ListSortOrder.LONG_AGO_READ, "↓", "↑"),
				SortChipOption(R.string.progress, ListSortOrder.PROGRESS, null, "", ""),
				SortChipOption(R.string.unread, ListSortOrder.UNREAD, null, "", ""),
				SortChipOption(R.string.new_chapters, ListSortOrder.NEW_CHAPTERS, null, "", ""),
				SortChipOption(R.string.remaining_chapters, ListSortOrder.REMAINING_CHAPTERS, ListSortOrder.REMAINING_CHAPTERS_ASC, "↓", "↑"),
				SortChipOption(R.string.total_chapters, ListSortOrder.TOTAL_CHAPTERS, ListSortOrder.TOTAL_CHAPTERS_ASC, "↓", "↑"),
				SortChipOption(R.string.updated, ListSortOrder.UPDATED, null, "", ""),
				SortChipOption(R.string.tmk_shelf_source_score, ListSortOrder.RATING, null, "", ""),
				SortChipOption(R.string.tmk_shelf_my_score, ListSortOrder.PERSONAL_RATING, null, "", ""),
			)
		}

		Column(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = SheetContentPadding)
				.padding(top = 12.dp, bottom = 20.dp),
		) {
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.SpaceBetween,
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					modifier = Modifier.weight(1f),
					text = if (filterCount == 0) {
						stringResource(R.string.filter)
					} else {
						"${stringResource(R.string.filter)} ($filterCount)"
					},
					style = MaterialTheme.typography.titleLarge,
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurface,
				)
				if (filterCount > 0 || lens.group || search.isNotBlank()) {
					TextButton(
						onClick = {
							haptic(HapticEffect.CONFIRM)
							currentShelf?.clearFilter()
							selected = emptySet()
							excludeMode = false
							settings.shelfSelection.value = ShelfSelection()
							search = ""
							settings.libraryGenreFilters = emptySet()
						},
					) {
						Text(stringResource(R.string.tmk_shelf_clear))
					}
				}
			}

			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
				for (option in quick) {
					FilterChip(selected = true, label = { Text(stringResource(option.titleResId)) },
						onClick = { currentShelf?.toggleFilterOption(option) })
				}
				val allTypes = stringResource(R.string.any_type)
				val allSources = stringResource(R.string.any_site)
				ShelfMenu(lens.type?.let { stringResource(it.label) } ?: allTypes,
					listOf(allTypes) + types.map { stringResource(it.label) }) { i ->
					settings.shelfSelection.value = lens.copy(type = types.getOrNull(i - 1))
				}
				ShelfMenu(lens.source?.getTitle(context) ?: allSources,
					listOf(allSources) + sources.map { it.getTitle(context) }) { i ->
					settings.shelfSelection.value = lens.copy(source = sources.getOrNull(i - 1))
				}
			}
			FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				ChapterRangeFilter(lens.rules.range) { range ->
					settings.shelfSelection.value = lens.copy(rules = lens.rules.copy(range = range))
				}
				FilterChip(selected = lens.group, label = { Text(stringResource(R.string.group_galleries)) },
					onClick = { settings.shelfSelection.value = lens.copy(group = !lens.group) })
				val status = quick.filterIsInstance<ListFilterOption.TrackingStatus>().singleOrNull()?.status
				ShelfPresetPicker(
					store = presets,
					current = ShelfPreset("", selected, lens.type?.name, lens.source?.name, lens.group, status?.name,
						downloaded = ListFilterOption.Downloaded in quick, rules = lens.rules),
					ready = sourcesReady,
				) { preset ->
					val canUseStatus = currentShelf != null && (categoryId == NO_ID || categoryId == ID_TRACKING)
					val statuses = if (canUseStatus) ScrobblingStatus.entries.map { it.name }.toSet() else emptySet()
					if (!preset.isAvailable(types.map { it.name }.toSet(), sources.map { it.name }.toSet(), statuses)) {
						val message = if ((preset.status != null || preset.downloaded) && !canUseStatus) R.string.tmk_shelf_status_scope
							else R.string.missing_source_filter
						android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
						false
					} else {
						search = ""
						selected = preset.genres
						excludeMode = false
						settings.libraryGenreFilters = selected
						settings.shelfSelection.value = ShelfSelection(
							types.find { it.name == preset.type }, sources.find { it.name == preset.source }, preset.group,
							rules = preset.rules,
						)
						if (canUseStatus) {
							currentShelf?.toggleFilterOption(ListFilterOption.All)
							if (preset.downloaded) currentShelf?.setFilterOption(ListFilterOption.Downloaded, true)
							else preset.status?.let { currentShelf?.setFilterOption(ListFilterOption.TrackingStatus(ScrobblingStatus.valueOf(it)), true) }
						}
						true
					}
				}
			}
			Spacer(Modifier.height(8.dp))
			Text(
				text = stringResource(R.string.sort),
				style = MaterialTheme.typography.labelLarge,
				fontWeight = FontWeight.SemiBold,
				color = colors.primary,
				modifier = Modifier.padding(bottom = 8.dp),
			)
			FlowRow(
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				verticalArrangement = Arrangement.spacedBy(6.dp),
				modifier = Modifier.fillMaxWidth(),
			) {
				sortOptions.forEach { option ->
					val isPrimary = sortOrder == option.primary
					val isReverse = option.reverse != null && sortOrder == option.reverse
					val isSelected = isPrimary || isReverse
					val baseLabel = stringResource(option.labelResId)
					val label = when {
						isReverse && option.reverseDir.isNotEmpty() -> "$baseLabel ${option.reverseDir}"
						isPrimary && option.primaryDir.isNotEmpty() -> "$baseLabel ${option.primaryDir}"
						else -> baseLabel
					}
					FilterChip(
						selected = isSelected,
						onClick = {
							haptic(HapticEffect.CONFIRM)
							val nextOrder = when {
								isPrimary && option.reverse != null -> option.reverse
								else -> option.primary
							}
							sortOrder = nextOrder
							if (categoryId != NO_ID && categoryId != ID_TRACKING) {
								scope.launch(Dispatchers.IO) {
									favouritesRepository.setCategoryOrder(categoryId, nextOrder)
								}
							} else {
								settings.allFavoritesSortOrder = nextOrder
							}
						},
						label = {
							Text(
								text = label,
								fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
							)
						},
						shape = RoundedCornerShape(50),
						colors = FilterChipDefaults.filterChipColors(
							containerColor = colors.surfaceContainer,
							labelColor = colors.onSurfaceVariant,
							selectedContainerColor = colors.primary,
							selectedLabelColor = colors.onPrimary,
							selectedLeadingIconColor = colors.onPrimary,
						),
						border = null,
					)
				}
			}

			Spacer(Modifier.height(16.dp))
			Text(
				text = stringResource(R.string.genres),
				style = MaterialTheme.typography.labelLarge,
				fontWeight = FontWeight.SemiBold,
				color = colors.primary,
				modifier = Modifier.padding(bottom = 8.dp),
			)

			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				FilterChip(!excludeMode, { excludeMode = false }, label = { Text(stringResource(R.string.tmk_include_genre)) })
				FilterChip(excludeMode, { excludeMode = true }, label = { Text(stringResource(R.string.tmk_exclude_genre)) })
			}
			if (optionsFailed) Text(stringResource(R.string.tmk_shelf_missing_options), color = colors.error)
			if (allGenres.size > 10) {
				OutlinedTextField(
					value = search,
					onValueChange = { search = it },
					label = { Text(stringResource(R.string.search)) },
					singleLine = true,
					shape = RoundedCornerShape(20.dp),
					modifier = Modifier
						.fillMaxWidth()
						.padding(bottom = 12.dp),
				)
			}

			if (loadedGenres && visibleGenres.isEmpty()) {
				Text(
					text = stringResource(R.string.nothing_found),
					style = MaterialTheme.typography.bodyMedium,
					color = colors.onSurfaceVariant,
					modifier = Modifier.padding(vertical = 12.dp),
				)
			} else {
				FlowRow(
					horizontalArrangement = Arrangement.spacedBy(8.dp),
					verticalArrangement = Arrangement.spacedBy(6.dp),
					modifier = Modifier.fillMaxWidth(),
				) {
					visibleGenres.take(shown).forEach { genre ->
						val excluded = genre in lens.rules.excluded
						val isSelected = genre in selected || excluded
						FilterChip(
							selected = isSelected,
							onClick = {
								haptic(HapticEffect.CONFIRM)
								val next = if (!excludeMode && genre !in selected) selected + genre else selected - genre
								val omit = if (excludeMode && !excluded) lens.rules.excluded + genre else lens.rules.excluded - genre
								settings.shelfSelection.value = lens.copy(rules = lens.rules.copy(excluded = omit))
								selected = next
								settings.libraryGenreFilters = next
							},
							label = {
								Text(
									text = if (excluded) "− $genre" else genre,
									fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
								)
							},
							leadingIcon = if (excluded) {
								{ Text(stringResource(R.string.tmk_excluded_genre), style = MaterialTheme.typography.labelSmall) }
							} else if (isSelected) {
								{
									Icon(
										painter = painterResource(R.drawable.ic_check),
										contentDescription = null,
										modifier = Modifier.size(16.dp),
									)
								}
							} else {
								null
							},
							shape = RoundedCornerShape(50),
							colors = FilterChipDefaults.filterChipColors(
								containerColor = colors.surfaceContainer,
								labelColor = colors.onSurfaceVariant,
								selectedContainerColor = if (excluded) colors.errorContainer else colors.primary,
								selectedLabelColor = if (excluded) colors.onErrorContainer else colors.onPrimary,
								selectedLeadingIconColor = if (excluded) colors.onErrorContainer else colors.onPrimary,
							),
							border = null,
						)
					}
				}
				if (visibleGenres.size > shown) {
					TextButton(onClick = { shown += 30 }) {
						Text(stringResource(R.string.tmk_shelf_load_more, visibleGenres.size - shown))
					}
				}
			}
		}
	}

	private data class SortChipOption(
		val labelResId: Int,
		val primary: ListSortOrder,
		val reverse: ListSortOrder?,
		val primaryDir: String,
		val reverseDir: String,
	)

	companion object {
		const val TAG = "LibraryGenreFilterSheet"
		private const val ARG_CATEGORY_ID = "category_id"
		private val TAG_PREFIX_REGEX = Regex(
			"^(?:theme|format|genre|content|demographic|origin|tag)\\s*:\\s*",
			RegexOption.IGNORE_CASE,
		)
		private val WHITESPACE_REGEX = Regex("\\s+")

		fun normalizeGenreTitle(raw: String): String {
			val stripped = raw.trim().replace(TAG_PREFIX_REGEX, "").replace('_', ' ').trim()
			if (stripped.isEmpty()) return raw.trim()
			return stripped.split(WHITESPACE_REGEX).joinToString(" ") { word ->
				word.split("-").joinToString("-") { part ->
					part.replaceFirstChar { ch ->
						if (ch.isLowerCase()) ch.titlecase(java.util.Locale.ROOT) else ch.toString()
					}
				}
			}
		}

		fun newInstance(categoryId: Long = NO_ID) = LibraryGenreFilterSheet().apply {
			arguments = bundleOf(ARG_CATEGORY_ID to categoryId)
		}
	}
}
