package org.koitharu.kotatsu.favourites.ui.list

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

		LaunchedEffect(Unit) {
			allGenres = withContext(Dispatchers.IO) {
				val favTags = runCatching { favouritesRepository.findPopularTagTitles(0L, 120) }.getOrDefault(emptyList())
				val localTags = runCatching { localMangaIndex.getAvailableTags(skipNsfw = false) }.getOrDefault(emptyList())
				(favTags + localTags)
					.asSequence()
					.map { normalizeGenreTitle(it) }
					.filter { it.isNotBlank() }
					.distinctBy { it.lowercase() }
					.sortedBy { it.lowercase() }
					.toList()
			}
		}

		val visibleGenres = remember(allGenres, search) {
			val q = search.trim()
			if (q.isEmpty()) allGenres else allGenres.filter { it.contains(q, ignoreCase = true) }
		}

		val sortOptions = remember {
			listOf(
				SortChipOption(R.string.order_added, ListSortOrder.NEWEST, ListSortOrder.OLDEST, "↓", "↑"),
				SortChipOption(R.string.by_name, ListSortOrder.ALPHABETIC, ListSortOrder.ALPHABETIC_REVERSE, "A–Z", "Z–A"),
				SortChipOption(R.string.last_read, ListSortOrder.LAST_READ, ListSortOrder.LONG_AGO_READ, "↓", "↑"),
				SortChipOption(R.string.progress, ListSortOrder.PROGRESS, null, "", ""),
				SortChipOption(R.string.unread, ListSortOrder.UNREAD, null, "", ""),
				SortChipOption(R.string.new_chapters, ListSortOrder.NEW_CHAPTERS, null, "", ""),
				SortChipOption(R.string.remaining_chapters, ListSortOrder.REMAINING_CHAPTERS, ListSortOrder.REMAINING_CHAPTERS_ASC, "↓", "↑"),
				SortChipOption(R.string.total_chapters, ListSortOrder.TOTAL_CHAPTERS, ListSortOrder.TOTAL_CHAPTERS_ASC, "↓", "↑"),
				SortChipOption(R.string.updated, ListSortOrder.UPDATED, null, "", ""),
				SortChipOption(R.string.by_rating, ListSortOrder.RATING, null, "", ""),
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
					text = if (selected.isEmpty()) {
						stringResource(R.string.filter)
					} else {
						"${stringResource(R.string.filter)} (${selected.size})"
					},
					style = MaterialTheme.typography.titleLarge,
					fontWeight = FontWeight.SemiBold,
					color = colors.onSurface,
				)
				if (selected.isNotEmpty()) {
					TextButton(
						onClick = {
							haptic(HapticEffect.CONFIRM)
							selected = emptySet()
							settings.libraryGenreFilters = emptySet()
						},
					) {
						Text(stringResource(R.string.reset))
					}
				}
			}

			Spacer(Modifier.height(12.dp))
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

			if (visibleGenres.isEmpty()) {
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
					visibleGenres.forEach { genre ->
						val isSelected = genre in selected
						FilterChip(
							selected = isSelected,
							onClick = {
								haptic(HapticEffect.CONFIRM)
								val next = selected.toMutableSet()
								if (!next.add(genre)) {
									next.remove(genre)
								}
								selected = next
								settings.libraryGenreFilters = next
							},
							label = {
								Text(
									text = genre,
									fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
								)
							},
							leadingIcon = if (isSelected) {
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
								selectedContainerColor = colors.primary,
								selectedLabelColor = colors.onPrimary,
								selectedLeadingIconColor = colors.onPrimary,
							),
							border = null,
						)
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
