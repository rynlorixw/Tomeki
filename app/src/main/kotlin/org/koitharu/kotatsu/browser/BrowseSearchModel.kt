package org.koitharu.kotatsu.browser

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.search.domain.MangaSearchRepository
import javax.inject.Inject

@HiltViewModel
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
class BrowseSearchModel @Inject constructor(
	saved: SavedStateHandle, repository: MangaSearchRepository, settings: AppSettings, sources: MangaSourcesRepository,
) : ViewModel() {
	val input = MutableStateFlow("")
	private val titles = saved.get<ArrayList<String>>(BrowserActivity.TITLES).orEmpty()
	val canLookup = combine(sources.observeEnabledSources(),
		settings.observeAsFlow(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled }) { enabled, disabled ->
		!disabled && enabled.any { it.name.equals("ny_nhentai_net_all", true) }
	}.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)

	val suggestions = combine(input.debounce(80), repository.observeIndex()) { query, index -> query.trim() to index }
		.mapLatest { (text, index) ->
			if (text.isBlank() || BrowserRules.address(text) != null || text.length > 160) return@mapLatest Matches()
			val books = repository.suggestions(index,text)
			val known = titles.filter { name -> name.contains(text,true) && books.none { it.title.equals(name,true) } }
				.sortedBy { !it.startsWith(text,true) }.take(5)
			Matches(text,books,known)
		}.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(0,0), Matches())

	data class Matches(val query:String = "",val books: List<Manga> = emptyList(),val known: List<String> = emptyList())
}
