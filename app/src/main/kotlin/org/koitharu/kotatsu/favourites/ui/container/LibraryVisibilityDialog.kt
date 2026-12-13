package org.koitharu.kotatsu.favourites.ui.container

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.parser.bundle.ActiveParsers
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.ComposeAlertDialogFragment
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.domain.LibraryType
import org.koitharu.kotatsu.favourites.domain.observeLibraryVisibility
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.list.domain.ListSortOrder
import javax.inject.Inject

@AndroidEntryPoint
class LibraryVisibilityDialog : ComposeAlertDialogFragment() {

	private val viewModel: LibraryVisibilityViewModel by viewModels()

	@Composable
	override fun Content() {
		val visibility by viewModel.visibility.collectAsState()
		var showHidden by rememberSaveable { mutableStateOf(false) }
		val title = if (showHidden) R.string.tomeki_hidden_titles else R.string.tomeki_library_types

		Surface(
			modifier = Modifier.fillMaxWidth().padding(16.dp),
			shape = MaterialTheme.shapes.large,
			color = MaterialTheme.colorScheme.background,
		) {
			Column(Modifier.padding(16.dp)) {
				Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
				if (showHidden) {
					HiddenTitles()
				} else {
					LazyColumn(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.62f).dp)) {
						items(LibraryType.entries, key = { it.name }) { type ->
							val enabled = type !in visibility.hiddenTypes
							Row(
								Modifier.fillMaxWidth()
									.toggleable(enabled, role = Role.Switch) { viewModel.setTypeShown(type, it) }
									.heightIn(min = 48.dp).padding(vertical = 6.dp),
								verticalAlignment = Alignment.CenterVertically,
							) {
								Text(stringResource(type.label), Modifier.weight(1f))
								Switch(checked = enabled, onCheckedChange = null)
							}
						}
						item {
							TextButton(onClick = { showHidden = true }) {
								Text(stringResource(R.string.tomeki_hidden_titles))
							}
						}
					}
				}
				TextButton(
					onClick = { if (showHidden) showHidden = false else dismiss() },
					modifier = Modifier.align(Alignment.End),
				) {
					Text(stringResource(if (showHidden) R.string.tomeki_library_types else R.string.close))
				}
			}
		}
	}

	@Composable
	private fun HiddenTitles() {
		val hidden by viewModel.hidden.collectAsState()
		val visibility by viewModel.visibility.collectAsState()
		LazyColumn(
			modifier = Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.62f).dp),
			verticalArrangement = Arrangement.spacedBy(4.dp),
		) {
			if (hidden.isEmpty()) {
				item { Text(stringResource(R.string.tomeki_no_hidden_titles), Modifier.padding(vertical = 14.dp)) }
			}
			items(hidden, key = { it.id }) { manga ->
				Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
					Text(manga.title, style = MaterialTheme.typography.titleMedium)
					if (manga.id in visibility.hiddenTitles) {
						TextButton(onClick = { viewModel.showTitle(manga.id) }) {
							Text(stringResource(R.string.tomeki_show_in_library))
						}
					} else {
						Text(stringResource(R.string.tomeki_hidden_by_type), style = MaterialTheme.typography.bodySmall)
					}
				}
			}
			if (viewModel.hasMore(hidden.size)) {
				item {
					TextButton(onClick = viewModel::showMore) { Text(stringResource(R.string.tomeki_show_more)) }
				}
			}
		}
	}

	companion object {
		const val TAG = "library_visibility"
	}
}

@HiltViewModel
class LibraryVisibilityViewModel @Inject constructor(
	private val settings: AppSettings,
	repository: FavouritesRepository,
) : ViewModel() {

	private val limit = MutableStateFlow(32)
	private val sharing = SharingStarted.WhileSubscribed(5_000)
	val visibility = settings.observeLibraryVisibility()
		.stateIn(viewModelScope, sharing, settings.libraryVisibility)

	val hidden = combine(visibility, ActiveParsers.observe(), limit) { current, _, count ->
		current to count
	}.flatMapLatest { (current, count) ->
		repository.observeAll(
			ListSortOrder.ALPHABETIC,
			setOf(ListFilterOption.Visibility(current, showHidden = true)),
			limit = count,
		)
	}.flowOn(Dispatchers.Default).stateIn(viewModelScope, sharing, emptyList())

	fun hasMore(count: Int) = count >= limit.value

	fun showMore() {
		limit.value += 32
	}

	fun showTitle(id: Long) {
		settings.hiddenLibraryTitles = settings.hiddenLibraryTitles - id
	}

	fun setTypeShown(type: LibraryType, shown: Boolean) {
		val hiddenTypes = settings.hiddenLibraryTypes
		settings.hiddenLibraryTypes = if (shown) hiddenTypes - type else hiddenTypes + type
	}
}
