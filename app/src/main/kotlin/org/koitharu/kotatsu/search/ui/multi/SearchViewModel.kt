package org.koitharu.kotatsu.search.ui.multi

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import androidx.collection.ArraySet
import androidx.collection.LongSet
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.core.model.LocalMangaSource
import org.koitharu.kotatsu.core.model.UnknownMangaSource
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.prefs.ListMode
import org.koitharu.kotatsu.core.ui.BaseViewModel
import kotlinx.coroutines.flow.update
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.toLocale
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.explore.data.MangaSourcesRepository
import org.koitharu.kotatsu.explore.data.SourcePresetsRepository
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.domain.LibraryVisibility
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.list.domain.MangaListMapper
import org.koitharu.kotatsu.list.ui.model.ButtonFooter
import org.koitharu.kotatsu.list.ui.model.EmptyState
import org.koitharu.kotatsu.list.ui.model.ListModel
import org.koitharu.kotatsu.list.ui.model.LoadingFooter
import org.koitharu.kotatsu.list.ui.model.LoadingState
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.search.domain.SearchKind
import org.koitharu.kotatsu.search.domain.SearchV2Helper
import org.koitharu.kotatsu.sourcescore.domain.SourceRanker
import java.util.Locale
import javax.inject.Inject

private const val MAX_PARALLELISM = 4
private const val SOURCES_PER_BATCH = 8

/** Highest value [SearchViewModel.priority] returns: +2 for a locale match. */
private const val MAX_LOCALE_PRIORITY = 2.0

@HiltViewModel
class SearchViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val mangaListMapper: MangaListMapper,
	private val searchHelperFactory: SearchV2Helper.Factory,
	private val sourcesRepository: MangaSourcesRepository,
	private val historyRepository: HistoryRepository,
	private val favouritesRepository: FavouritesRepository,
	private val settings: AppSettings,
	private val presetsRepository: SourcePresetsRepository,
	private val sourceRanker: SourceRanker,
	private val localBooks: LocalMangaRepository,
) : BaseViewModel() {

	val query = savedStateHandle.get<String>(AppRouter.KEY_QUERY).orEmpty()
	val kind = savedStateHandle.get<SearchKind>(AppRouter.KEY_KIND) ?: SearchKind.SIMPLE

	private var includeDisabledSources = MutableStateFlow(false)
	private var pinnedOnly = MutableStateFlow(false)
	private var hideEmpty = MutableStateFlow(false)
	val isPinnedOnly: Boolean get() = pinnedOnly.value
	val isHideEmpty: Boolean get() = hideEmpty.value
	private val results = MutableStateFlow<List<SearchResultsListModel>>(emptyList())
	private val order = ResultOrder<Pair<String, Int>>()
	fun holdOrder(rows: List<ListModel>) {
		order.hold(rows.filterIsInstance<SearchResultsListModel>().map { it.source.name to it.titleResId })
	}
	private val remainingSources = MutableStateFlow<List<MangaSource>>(emptyList())

	/**
	 * Where each source's results belong on screen, keyed by source name. Sources answer in whatever
	 * order the network allows; without this a fast obscure source would push a slow popular one
	 * down the page. Filled in before a sweep starts, so every result finds its entry.
	 */
	private val displayRanks = java.util.concurrent.ConcurrentHashMap<String, DisplayRank>()

	private val galleryNumber = org.koitharu.kotatsu.browser.BrowserRules.explicitGallery(query) != null
	private fun restricted(source: MangaSource) =
		(settings.isNsfwContentDisabled && source.isNsfw()) || (galleryNumber && source.name.equals("ny_nhentai_net_all", true))

	val sourcePicker = MutableStateFlow<List<ParserMangaSource>?>(null)
	fun chooseSource() {
		sourcePicker.value = sourcesRepository.allMangaSources.asSequence()
			.filterNot { it.isBroken || restricted(it) }
			.sortedByDescending { it.locale.toLocale().language == Locale.getDefault().language }
			.take(4).toList()
	}

	private val offerSourcePicker = MutableStateFlow(false)
	val needsSources get() = offerSourcePicker.value
	private var searchJob: Job? = null

	val list: StateFlow<List<ListModel>> = combine(
		results,
		isLoading,
		includeDisabledSources,
		hideEmpty,
		combine(remainingSources, offerSourcePicker) { remaining, offer -> remaining to offer },
	) { list, loading, includeDisabled, hideEmptyVal, (remaining, offer) ->
		val errorsOnly = list.isNotEmpty() && list.all { it.list.isEmpty() } && list.any { it.error != null }
		val nextAction = when {
			offer -> R.string.choose_source
			remaining.isNotEmpty() -> R.string.tomeki_search_more_sources
			includeDisabled || pinnedOnly.value -> 0
			else -> R.string.search_disabled_sources
		}
		val filteredList = if (hideEmptyVal && !errorsOnly) {
			list.filter { it.list.isNotEmpty() || it.error is org.koitharu.kotatsu.core.exceptions.InteractiveActionRequiredException }
		} else {
			list
		}.sortedForDisplay().let { ranked -> order.arrange(ranked) { it.source.name to it.titleResId } }
		when {
			filteredList.isEmpty() -> listOf(
				when {
					loading && !offer -> LoadingState()
					else -> EmptyState(
						icon = R.drawable.ic_empty_common,
						textPrimary = if (offer) R.string.choose_source_first else R.string.nothing_found,
						textSecondary = if (offer) R.string.source_setup_hint else R.string.text_search_holder_secondary,
						actionStringRes = nextAction,
					)
				},
			)

			loading && !offer -> filteredList + LoadingFooter()
			nextAction == 0 -> filteredList
			else -> filteredList + ButtonFooter(nextAction)
		}
	}.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, listOf(LoadingState()))

	init {
		doSearch()
	}

	fun getItems(ids: LongSet): Set<Manga> {
		val snapshot = results.value
		val result = ArraySet<Manga>(ids.size)
		snapshot.forEach { x ->
			for (item in x.list) {
				if (item.id in ids) {
					result.add(item.manga)
				}
			}
		}
		return result
	}

	fun retry() {
		order.reset()
		searchJob?.cancel()
		results.value = emptyList()
		remainingSources.value = emptyList()
		displayRanks.clear()
		includeDisabledSources.value = false
		doSearch()
	}

	fun setPinnedOnly(value: Boolean) {
		if (pinnedOnly.value != value) {
			pinnedOnly.value = value
			retry()
		}
	}

	fun setHideEmpty(value: Boolean) {
		hideEmpty.value = value
	}

	fun continueSearch() {
		if (searchJob?.isActive == true) return
		searchJob = launchLoadingJob(Dispatchers.Default) {
			val sources = remainingSources.value.ifEmpty {
				if (includeDisabledSources.value || pinnedOnly.value) return@launchLoadingJob
				includeDisabledSources.value = true
				sourcesRepository.getDisabledSources().filterNot(::restricted).rankedForSweep(batch = 1)
			}
			searchBatch(sources)
		}
	}

	private fun doSearch() {
		offerSourcePicker.value = false
		val prevJob = searchJob
		searchJob = launchLoadingJob(Dispatchers.Default) {
			prevJob?.cancelAndJoin()
			// Retire any late results from the previous source selection before launching this one.
			results.value = emptyList()
			remainingSources.value = emptyList()
			// Start the source sweep without waiting for a scan of local downloads.
			// Keep the loading indicator active until all four searches finish.
			coroutineScope {
				launch { appendResult(searchHistory()) }
				launch { appendResult(searchFavorites()) }
				launch(Dispatchers.IO) { appendResult(searchLocal()) }
				// A slow extension scan or local index must not strand the user on a spinner.
				val offerWhileWaiting = launch {
					delay(2_500)
					if (!pinnedOnly.value) offerSourcePicker.value = true
				}
				val sources = try {
					getPresetSourcesOrDefault().filterNot(::restricted)
				} finally {
					offerWhileWaiting.cancelAndJoin()
				}
				offerSourcePicker.value = sources.isEmpty() && !pinnedOnly.value
				searchBatch(sources.rankedForSweep(batch = 0))
			}
		}
	}

	private suspend fun searchBatch(sources: List<MangaSource>) = kotlinx.coroutines.coroutineScope {
		remainingSources.value = sources.drop(SOURCES_PER_BATCH)
		val semaphore = Semaphore(MAX_PARALLELISM)
		sources.take(SOURCES_PER_BATCH).map { source ->
			launch { semaphore.withPermit { appendResult(searchSource(source)) } }
		}.joinAll()
	}

	// impl

	private suspend fun searchSource(source: MangaSource): SearchResultsListModel? = runCatchingCancellable {
		val searchHelper = searchHelperFactory.create(source)
		// Null is a valid empty response. Only a timed-out source should show a retry.
		val response = withTimeoutOrNull(15_000L) { Result.success(searchHelper(query, kind)) }
			?: throw java.net.SocketTimeoutException()
		response.getOrNull()
	}.fold(
		onSuccess = { result ->
			if (result == null || result.manga.isEmpty()) {
				null
			} else {
				val row = SearchResultsListModel(
					titleResId = 0,
					source = source,
					list = emptyList(),
					error = null,
					listFilter = result.listFilter,
					sortOrder = result.sortOrder,
					isHot = displayRanks[source.name]?.isHot == true,
				)
				mapProgressively(row, result.manga)
			}
		},
		onFailure = { error ->
			error.printStackTraceDebug()
			if (source is ParserMangaSource && source.isBroken) {
				null
			} else {
				SearchResultsListModel(
					titleResId = 0,
					source = source,
					listFilter = null,
					sortOrder = null,
					list = emptyList(),
					error = error,
					isHot = displayRanks[source.name]?.isHot == true,
				)
			}
		},
	)

	private suspend fun searchHistory(): SearchResultsListModel? = runCatchingCancellable {
		historyRepository.search(query, kind, Int.MAX_VALUE).visibleInGlobalSearch(settings.libraryVisibility, settings.isNsfwContentDisabled)
	}.fold(
		onSuccess = { result ->
			if (result.isNotEmpty()) {
				SearchResultsListModel(
					titleResId = R.string.history,
					source = UnknownMangaSource,
					list = mangaListMapper.toListModelList(manga = result, mode = ListMode.GRID),
					error = null,
					listFilter = null,
					sortOrder = null,
				)
			} else {
				null
			}
		},
		onFailure = { error ->
			SearchResultsListModel(
				titleResId = R.string.history,
				source = UnknownMangaSource,
				list = emptyList(),
				error = error,
				listFilter = null,
				sortOrder = null,
			)
		},
	)

	private suspend fun searchFavorites(): SearchResultsListModel? = runCatchingCancellable {
		favouritesRepository.search(query, kind, Int.MAX_VALUE).visibleInGlobalSearch(settings.libraryVisibility, settings.isNsfwContentDisabled)
	}.fold(
		onSuccess = { result ->
			if (result.isNotEmpty()) {
				val row = SearchResultsListModel(
					titleResId = R.string.favourites,
					source = UnknownMangaSource,
					list = emptyList(),
					error = null,
					listFilter = null,
					sortOrder = null,
				)
				mapProgressively(row, result.toList(), MangaListMapper.NO_FAVORITE)
			} else {
				null
			}
		},
		onFailure = { error ->
			SearchResultsListModel(
				titleResId = R.string.favourites,
				source = UnknownMangaSource,
				list = emptyList(),
				error = error,
				listFilter = null,
				sortOrder = null,
			)
		},
	)

	private suspend fun searchLocal(): SearchResultsListModel? = runCatchingCancellable {
		val result = searchHelperFactory.create(LocalMangaSource).invoke(query, kind) ?: return@runCatchingCancellable null
		result.copy(manga = result.manga.visibleLocalResults(
			settings.libraryVisibility, settings.isNsfwContentDisabled, localBooks::getRemoteManga,
		))
	}.fold(
		onSuccess = { result ->
			if (result != null && result.manga.isNotEmpty()) {
				SearchResultsListModel(
					titleResId = 0,
					source = LocalMangaSource,
					list = mangaListMapper.toListModelList(
						manga = result.manga,
						mode = ListMode.GRID,
						flags = MangaListMapper.NO_SAVED,
					),
					error = null,
					listFilter = result.listFilter,
					sortOrder = result.sortOrder,
				)
			} else {
				null
			}
		},
		onFailure = { error ->
			SearchResultsListModel(
				titleResId = 0,
				source = LocalMangaSource,
				list = emptyList(),
				error = error,
				listFilter = null,
				sortOrder = null,
			)
		},
	)

	private suspend fun mapProgressively(
		row: SearchResultsListModel,
		items: List<Manga>,
		flags: Int = MangaListMapper.DEFAULTS,
	): SearchResultsListModel {
		// Show the first screen while Room maps badges and progress for the rest.
		val limit = if (items.size > 12) 6 else items.size
		val first = mangaListMapper.toListModelList(items.take(limit), ListMode.GRID, flags)
		if (limit == items.size) return row.copy(list = first)
		appendResult(row.copy(list = first))
		val rest = mangaListMapper.toListModelList(items.drop(limit), ListMode.GRID, flags)
		return row.copy(list = first + rest)
	}

	private fun appendResult(item: SearchResultsListModel?) {
		if (item == null) return
		results.update { rows ->
			val index = rows.indexOfFirst { it.areItemsTheSame(item) }
			if (index < 0) rows + item else rows.toMutableList().apply { set(index, item) }
		}
	}

	private fun MangaSource.priority(): Int {
		var res = 0
		if (this is ParserMangaSource) {
			if (locale.toLocale().language == Locale.getDefault().language) res += 2
		}
		return res
	}

	/**
	 * Orders a sweep so the sources most likely to answer are asked first.
	 *
	 * The semaphore below already serialises work in list order, so ordering the list *is* the
	 * scheduling - no queue rewrite needed. Results therefore surface best-source-first instead of
	 * in whatever order the source table happened to return.
	 *
	 * [SourceRanker.RankingSnapshot.order] also reserves a slot for an under-sampled source, which is
	 * what stops a newly added source from never being queried and therefore never earning a score.
	 *
	 * Falls back to the previous locale heuristic if the community database cannot be read.
	 */
	private suspend fun List<MangaSource>.rankedForSweep(batch: Int): List<MangaSource> {
		if (isEmpty()) return this
		val snapshot = runCatchingCancellable { sourceRanker.snapshot() }.getOrNull()
			?: return sortedByDescending { it.priority() }
		val ranked = snapshot.order(
			sources = this,
			affinityOf = { source -> source.priority() / MAX_LOCALE_PRIORITY },
		)
		ranked.forEach { displayRanks[it.source.name] = DisplayRank(batch, it.isHot, it.composite) }
		val pins = sourcesRepository.getPinnedSources().mapTo(hashSetOf()) { it.name }
		return ranked.map { it.source }.sortedByDescending { it.name in pins }
	}

	/**
	 * History, favourites and local results keep their place at the top. Source results follow by
	 * rank: popular sources first, then best score. Deliberately not the sweep order, which puts a
	 * random under-sampled source near the front to let it earn a score - right for querying, wrong
	 * for what the user reads first.
	 *
	 * The sort is stable, so anything without a rank (the ranker was unavailable) keeps arrival order.
	 */
	private fun List<SearchResultsListModel>.sortedForDisplay(): List<SearchResultsListModel> = sortedWith(
		compareBy<SearchResultsListModel> {
			when {
				it.titleResId == R.string.history -> -4
				it.titleResId == R.string.favourites -> -3
				it.source == LocalMangaSource -> -2
				else -> displayRanks[it.source.name]?.batch ?: -1
			}
		}
			.thenByDescending { displayRanks[it.source.name]?.isHot == true }
			.thenByDescending { displayRanks[it.source.name]?.composite ?: 0.0 },
	)

	private data class DisplayRank(
		/** 0 for the user's own sources, 1 for the "search disabled sources" follow-up, which stays below. */
		val batch: Int,
		val isHot: Boolean,
		val composite: Double,
	)

	private suspend fun getPresetSourcesOrDefault(): List<MangaSource> {
		val presetId = settings.activeSourcePresetId
		if (presetId != 0L) {
			val preset = presetsRepository.getById(presetId)
			if (preset != null) {
				if (preset.sources.isEmpty()) return emptyList()
				val pins = if (pinnedOnly.value) {
					sourcesRepository.getPinnedSources().mapTo(hashSetOf()) { it.name }
				} else null
				return (sourcesRepository.allMangaSources + sourcesRepository.getMihonSources()).distinctBy { it.name }.filter { source ->
					inSearchPreset(source.name, preset.sources, pins)
				}
			}
		}
		return if (pinnedOnly.value) {
			sourcesRepository.getPinnedSources().toList()
		} else {
			sourcesRepository.getEnabledSources()
		}
	}
}

internal suspend fun List<Manga>.visibleLocalResults(
	visibility: LibraryVisibility,
	hideAdult: Boolean,
	original: suspend (Manga) -> Manga?,
): List<Manga> {
	if (!hideAdult && visibility.hiddenTitles.isEmpty() && visibility.hiddenTypes.isEmpty()) return this
	return filter { local ->
		if (local.id in visibility.hiddenTitles || (hideAdult && local.isNsfw())) return@filter false
		val book = original(local) ?: local
		!visibility.isHidden(book) && !(hideAdult && book.isNsfw())
	}
}

internal fun inSearchPreset(name: String, preset: Set<String>, pins: Set<String>?): Boolean =
	name in preset && (pins == null || name in pins)

internal fun List<Manga>.visibleInGlobalSearch(visibility: LibraryVisibility, hideAdult: Boolean): List<Manga> =
	filterNot { visibility.isHidden(it) || hideAdult && it.isNsfw() }
