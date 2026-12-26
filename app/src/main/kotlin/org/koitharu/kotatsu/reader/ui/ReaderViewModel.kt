package org.koitharu.kotatsu.reader.ui

import android.net.Uri
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.MangaHistory
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.bookmarks.domain.BookmarksRepository
import org.koitharu.kotatsu.browser.BrowserRules
import org.koitharu.kotatsu.core.exceptions.EmptyMangaException
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaAutoResolveCoordinator
import org.koitharu.kotatsu.core.model.getPreferredBranch
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.nav.MangaIntent
import org.koitharu.kotatsu.core.nav.ReaderIntent
import org.koitharu.kotatsu.core.os.AppShortcutManager
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ReaderMode
import org.koitharu.kotatsu.core.prefs.TriStateOption
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.prefs.observeAsStateFlow
import org.koitharu.kotatsu.core.util.ext.MutableEventFlow
import org.koitharu.kotatsu.core.util.ext.call
import org.koitharu.kotatsu.core.util.ext.firstNotNull
import org.koitharu.kotatsu.core.util.ext.findCloudFlareException
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.requireValue
import org.koitharu.kotatsu.details.data.MangaDetails
import org.koitharu.kotatsu.details.domain.DetailsInteractor
import org.koitharu.kotatsu.details.domain.DetailsLoadUseCase
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesViewModel
import org.koitharu.kotatsu.details.ui.pager.EmptyMangaReason
import org.koitharu.kotatsu.download.ui.worker.DownloadWorker
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.history.domain.HistoryUpdateUseCase
import org.koitharu.kotatsu.history.data.reachedSingleChapterEnd
import org.koitharu.kotatsu.core.util.ext.processLifecycleScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.list.domain.ReadingProgress
import org.koitharu.kotatsu.list.domain.ReadingProgress.Companion.PROGRESS_NONE
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.domain.DeleteLocalMangaUseCase
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.util.ifNullOrEmpty
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.parsers.util.sizeOrZero
import org.koitharu.kotatsu.reader.domain.ChaptersLoader
import org.koitharu.kotatsu.reader.domain.DetectReaderModeUseCase
import org.koitharu.kotatsu.reader.domain.PageLoader
import org.koitharu.kotatsu.reader.ui.config.ReaderSettings
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import org.koitharu.kotatsu.reader.ui.pager.ReaderUiState
import org.koitharu.kotatsu.scrobbling.discord.ui.DiscordRpc
import org.koitharu.kotatsu.stats.domain.StatsCollector
import org.koitharu.kotatsu.tracker.domain.TrackingRepository
import java.time.Instant
import javax.inject.Inject

private const val BOUNDS_PAGE_OFFSET = 2
private const val PREFETCH_LIMIT = 5

internal fun <T> List<T>.pagesAhead(upperPos: Int): List<T> {
    if (upperPos !in indices) return emptyList()
    val start = upperPos + 1
    return subList(start, minOf(size, start + PREFETCH_LIMIT))
}

internal fun <T> List<T>.pagesBehind(lowerPos: Int): List<T> {
    if (lowerPos !in indices) return emptyList()
    return subList((lowerPos - PREFETCH_LIMIT).coerceAtLeast(0), lowerPos).asReversed()
}

private const val MAX_DETAILS_VERIFICATION_RETRIES = 2L
private const val NEIGHBOUR_WAIT_MS = 1500L

@HiltViewModel
class ReaderViewModel @Inject constructor(
    private val captchaAutoResolveCoordinator: CaptchaAutoResolveCoordinator,
    private val savedStateHandle: SavedStateHandle,
    private val dataRepository: MangaDataRepository,
    private val mangaRepositoryFactory: MangaRepository.Factory,
    private val historyRepository: HistoryRepository,
    private val trackingRepository: TrackingRepository,
    private val bookmarksRepository: BookmarksRepository,
    settings: AppSettings,
    private val pageLoader: PageLoader,
    private val chaptersLoader: ChaptersLoader,
    private val appShortcutManager: AppShortcutManager,
    private val detailsLoadUseCase: DetailsLoadUseCase,
    private val historyUpdateUseCase: HistoryUpdateUseCase,
    private val detectReaderModeUseCase: DetectReaderModeUseCase,
    private val statsCollector: StatsCollector,
    private val discordRpc: DiscordRpc,
    @LocalStorageChanges localStorageChanges: SharedFlow<LocalManga?>,
    interactor: DetailsInteractor,
    deleteLocalMangaUseCase: DeleteLocalMangaUseCase,
    downloadScheduler: DownloadWorker.Scheduler,
    readerSettingsProducerFactory: ReaderSettings.Producer.Factory,
) : ChaptersPagesViewModel(
    settings = settings,
    interactor = interactor,
    bookmarksRepository = bookmarksRepository,
    historyRepository = historyRepository,
    downloadScheduler = downloadScheduler,
    deleteLocalMangaUseCase = deleteLocalMangaUseCase,
    localStorageChanges = localStorageChanges,
) {
    private val intent = MangaIntent(savedStateHandle)
    private val browserUrl = savedStateHandle.get<Any>(ReaderIntent.EXTRA_BROWSER_URL) as? String
    private val browserChapter = savedStateHandle.get<Any>(ReaderIntent.EXTRA_BROWSER_CHAPTER) as? Long

    private var loadingJob: Job? = null
    private var pageSaveJob: Job? = null
    private var bookmarkJob: Job? = null
    private var stateChangeJob: Job? = null
    private var previousFirstPage: ReaderPage? = null
    private var previousLastId: Long? = null
    private var goingBack = false

    init {
        mangaDetails.value = intent.manga?.let { MangaDetails(it) }
    }

    val readerMode = MutableStateFlow<ReaderMode?>(null)
    val onPageSaved = MutableEventFlow<Collection<Uri>>()
    val onLoadingError = MutableEventFlow<Throwable>()
    val onShowToast = MutableEventFlow<Int>()
    val onAskNsfwIncognito = MutableEventFlow<Unit>()
    val uiState = MutableStateFlow<ReaderUiState?>(null)

    internal data class ChapterComments(val chapterId: Long, val url: String)

    internal val chapterComments = combine(
        uiState.map { it?.chapter }.distinctUntilChanged(),
        settings.observeAsFlow(AppSettings.KEY_OFFLINE_MODE) { offlineMode },
    ) { chapter, offline -> chapter.takeUnless { offline } }
        .mapLatest { chapter ->
            if (chapter == null) return@mapLatest null
            val book = getMangaOrNull() ?: return@mapLatest null
            val openedPage = browserUrl.takeIf { browserChapter == chapter.id }
            val local = chapter.source.isLocal || book.source.isLocal
            if (local && openedPage == null) return@mapLatest null
            val publicChapter = if (!local && openedPage == null && chapter.source.name.startsWith("MIHON_")) {
                runCatchingCancellable {
                    mangaRepositoryFactory.create(chapter.source).getChapterUrl(book, chapter)
                }.getOrNull()
            } else null
            BrowserRules.commentPage(book.publicUrl, if (local) "" else chapter.url, openedPage, publicChapter)
                ?.let { ChapterComments(chapter.id, it) }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Lazily, null)

    val isIncognitoMode = MutableStateFlow(savedStateHandle.get<Boolean>(ReaderIntent.EXTRA_INCOGNITO))

    val content = MutableStateFlow(ReaderContent(emptyList(), null))
    private val contentLock = Mutex()
    @Volatile private var soleChapterId: Long? = null
    @Volatile private var offlineProgress: OfflineProgress? = null
    private var completionRequested = false

    val pageAnimation = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_ANIMATION,
        valueProducer = { readerAnimation },
    )

    val isInfoBarEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_BAR,
        valueProducer = { isReaderBarEnabled },
    )

    val isInfoBarTransparent = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_BAR_TRANSPARENT,
        valueProducer = { isReaderBarTransparent },
    )

    val isKeepScreenOnEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_READER_SCREEN_ON,
        valueProducer = { isReaderKeepScreenOn },
    )

    val isWebtoonZooEnabled = observeIsWebtoonZoomEnabled()
        .stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, false)

    val isWebtoonGapsEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_WEBTOON_GAPS,
        valueProducer = { isWebtoonGapsEnabled },
    )

    val isWebtoonPullGestureEnabled = settings.observeAsStateFlow(
        scope = viewModelScope + Dispatchers.Default,
        key = AppSettings.KEY_WEBTOON_PULL_GESTURE,
        valueProducer = { isWebtoonPullGestureEnabled },
    )

    val defaultWebtoonZoomOut = observeIsWebtoonZoomEnabled().flatMapLatest {
        if (it) {
            observeWebtoonZoomOut()
        } else {
            flowOf(0f)
        }
    }.flowOn(Dispatchers.Default)

    val isZoomControlsEnabled = getObserveIsZoomControlEnabled().flatMapLatest { zoom ->
        if (zoom) {
            combine(readerMode, isWebtoonZooEnabled) { mode, ze -> ze || mode != ReaderMode.WEBTOON }
        } else {
            flowOf(false)
        }
    }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Lazily, false)

    val readerSettingsProducer = readerSettingsProducerFactory.create(
        manga.mapNotNull { it?.id },
    )

    val isMangaNsfw = manga.map { it?.contentRating == ContentRating.ADULT }

    val isBookmarkAdded = readingState.flatMapLatest { state ->
        val manga = mangaDetails.value?.toManga()
        if (state == null || manga == null) {
            flowOf(false)
        } else {
            bookmarksRepository.observeBookmark(manga, state.chapterId, state.page)
                .map {
                    it != null && it.chapterId == state.chapterId && it.page == state.page
                }
        }
    }.stateIn(viewModelScope + Dispatchers.Default, SharingStarted.Eagerly, false)

    init {
        initIncognitoMode()
        loadImpl()
        launchJob(Dispatchers.Default) {
            pageLoader.imageHider.cuts.collect { found ->
                // A strip slices images wherever it likes, so the rest of this one is on the page next door
                val neighbour = chaptersLoader.findNeighbour(found.pageId, isBefore = found.cut.isAtTop)
                if (neighbour != null) {
                    runCatchingCancellable {
                        val page = neighbour.toMangaPage()
                        if (!pageLoader.imageHider.hasRemainder(page, found.cut)) {
                            pageLoader.imageHider.hideRemainder(page, pageLoader.loadPage(page, force = false), found.cut)
                        }
                    }.onFailure { it.printStackTraceDebug() }
                }
            }
        }
        launchJob(Dispatchers.Default) {
            chaptersLoader.observeHiddenPages().drop(1).collect {
                contentLock.withLock {
                    val pages = chaptersLoader.snapshot()
                    // Empty means a chapter switch is under way, and it brings its own pages and position
                    content.update { current ->
                        if (current.pages.isEmpty()) current else ReaderContent(pages, null)
                    }
                }
            }
        }
        launchJob(Dispatchers.Default) {
            val mangaId = manga.filterNotNull().first().id
            if (!isIncognitoMode.firstNotNull()) {
                appShortcutManager.notifyMangaOpened(mangaId)
            }
        }
    }

    fun reload() {
        loadingJob?.cancel()
        loadImpl()
    }

    fun onPause() {
        getMangaOrNull()?.let {
            statsCollector.onPause(it.id)
        }
    }

    fun onStop() {
        discordRpc.clearRpc()
    }

    fun onIdle() {
        discordRpc.setIdle()
    }

    fun switchMode(newMode: ReaderMode) {
        launchJob {
            val manga = checkNotNull(getMangaOrNull())
            dataRepository.saveReaderMode(
                manga = manga,
                mode = newMode,
            )
            readerMode.value = newMode
            content.update {
                it.copy(state = getCurrentState())
            }
        }
    }

    fun saveCurrentState(state: ReaderState? = null) {
        if (state != null) {
            readingState.value = state
            savedStateHandle[ReaderIntent.EXTRA_STATE] = state
        }
        if (isIncognitoMode.value != false) {
            return
        }
        val readerState = state ?: readingState.value ?: return
        historyUpdateUseCase.invokeAsync(
            manga = offlineProgress?.book ?: getMangaOrNull() ?: return,
            readerState = readerState,
            percent = computePercent(readerState.chapterId, readerState.page),
        )
    }

    fun getCurrentState() = readingState.value

    /**
     * The files of the pages either side of [page]. Usually already preloaded; one that is not gets a moment
     * and is otherwise left out, since this is only to compare against and someone is waiting on it.
     */
    suspend fun loadNeighbourImages(page: ReaderPage): List<Uri> {
        val pages = content.value.pages
        val index = pages.indexOfFirst { it.id == page.id && it.chapterId == page.chapterId }
        if (index < 0) {
            return emptyList()
        }
        return listOfNotNull(pages.getOrNull(index - 1), pages.getOrNull(index + 1)).mapNotNull { neighbour ->
            withTimeoutOrNull(NEIGHBOUR_WAIT_MS) {
                runCatchingCancellable { pageLoader.loadPage(neighbour.toMangaPage(), force = false) }.getOrNull()
            }
        }
    }

    fun getCurrentChapterPages(): List<MangaPage>? {
        val chapterId = readingState.value?.chapterId ?: return null
        return chaptersLoader.getPages(chapterId)
    }

    fun saveCurrentPage(
        pageSaveHelper: PageSaveHelper
    ) {
        val prevJob = pageSaveJob
        pageSaveJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            val state = checkNotNull(getCurrentState())
            val currentManga = manga.requireValue()
            val task = PageSaveHelper.Task(
                manga = currentManga,
                chapterId = state.chapterId,
                pageNumber = state.page + 1,
                page = checkNotNull(getCurrentPage()) { "Cannot find current page" },
            )
            val dest = pageSaveHelper.save(setOf(task))
            onPageSaved.call(dest)
        }
    }

    fun getCurrentPage(): MangaPage? {
        val state = readingState.value ?: return null
        return content.value.pages.find {
            it.chapterId == state.chapterId && it.index == state.page
        }?.toMangaPage()
    }

    fun switchChapter(id: Long, page: Int) {
        val prevJob = loadingJob
        loadingJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            content.value = ReaderContent(emptyList(), null)
            chaptersLoader.loadSingleChapter(id)
            val newState = ReaderState(id, page, 0)
            publishPages(newState)
            saveCurrentState(newState)
        }
    }

    fun switchChapterBy(delta: Int) {
        val prevJob = loadingJob
        loadingJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            val prevState = readingState.requireValue()
            val newChapterId = if (delta != 0) {
                val allChapters = mangaDetails.requireValue().allChapters
                var index = allChapters.indexOfFirst { x -> x.id == prevState.chapterId }
                if (index < 0) {
                    return@launchLoadingJob
                }
                index += delta
                (allChapters.getOrNull(index) ?: return@launchLoadingJob).id
            } else {
                prevState.chapterId
            }
            content.value = ReaderContent(emptyList(), null)
            chaptersLoader.loadSingleChapter(newChapterId)
            val newState = ReaderState(
                chapterId = newChapterId,
                page = if (delta == 0) prevState.page else 0,
                scroll = if (delta == 0) prevState.scroll else 0,
            )
            publishPages(newState)
            saveCurrentState(newState)
        }
    }

    @MainThread
    fun onCurrentPageChanged(lowerPos: Int, upperPos: Int) {
        val prevJob = stateChangeJob
        val pages = content.value.pages
        if (lowerPos !in 0..upperPos || upperPos !in pages.indices) return
        val first = pages[lowerPos]
        val last = pages[upperPos]
        if (!completionRequested && upperPos == pages.lastIndex &&
            reachedSingleChapterEnd(isIncognitoMode.value, soleChapterId, last.chapterId,
                computePercent(last.chapterId, last.index))) {
            getMangaOrNull()?.let { book ->
                completionRequested = true
                // A quick Back immediately after the final page must not cancel the status write.
                processLifecycleScope.launch(Dispatchers.IO) {
                    runCatchingCancellable { historyRepository.completeDoujinshi(book, last.chapterId) }
                        .onFailure { it.printStackTraceDebug() }
                }
            }
        }
        val previous = previousFirstPage
        if (first === previous && pages[upperPos].id == previousLastId && prevJob?.isActive == true) return
        // Chapter insertions can shift every adapter position. Compare page indices within a chapter.
        goingBack = when {
            previous == null || previous.chapterId != first.chapterId -> false
            first.index == previous.index -> goingBack
            else -> first.index < previous.index
        }
        val backwards = goingBack
        previousFirstPage = first
        previousLastId = pages[upperPos].id
        stateChangeJob = launchJob(Dispatchers.Default) {
            prevJob?.cancelAndJoin()
            ensureActive()
            if (pages !== content.value.pages) return@launchJob
            val upcoming = if (backwards) pages.pagesBehind(lowerPos) else pages.pagesAhead(upperPos)
            pageLoader.prefetch(upcoming, pages.subList(lowerPos, upperPos + 1))
            loadingJob?.join()
            val centerPos = (lowerPos + upperPos) / 2
            if (content.value.pages.getOrNull(centerPos)?.id != pages[centerPos].id) return@launchJob
            pages.getOrNull(centerPos)?.let { page ->
                readingState.update { cs ->
                    cs?.copy(chapterId = page.chapterId, page = page.index)
                }
            }
            notifyStateChanged()
            if (pages.isEmpty() || loadingJob?.isActive == true) {
                return@launchJob
            }
            ensureActive()
            val autoLoadAllowed = readerMode.value != ReaderMode.WEBTOON || !isWebtoonPullGestureEnabled.value
            if (autoLoadAllowed) {
                if (upperPos >= pages.lastIndex - BOUNDS_PAGE_OFFSET) {
                    loadPrevNextChapter(pages.last().chapterId, isNext = true)
                }
                if (lowerPos <= BOUNDS_PAGE_OFFSET) {
                    loadPrevNextChapter(pages.first().chapterId, isNext = false)
                }
            }
        }
    }

    fun toggleBookmark() {
        if (bookmarkJob?.isActive == true) {
            return
        }
        bookmarkJob = launchJob(Dispatchers.Default) {
            loadingJob?.join()
            val state = checkNotNull(getCurrentState())
            if (isBookmarkAdded.value) {
                val manga = requireManga()
                bookmarksRepository.removeBookmark(manga.id, state.chapterId, state.page)
                onShowToast.call(R.string.bookmark_removed)
            } else {
                val page = checkNotNull(getCurrentPage()) { "Page not found" }
                val bookmark = Bookmark(
                    manga = requireManga(),
                    pageId = page.id,
                    chapterId = state.chapterId,
                    page = state.page,
                    scroll = state.scroll,
                    imageUrl = page.preview.ifNullOrEmpty { page.url },
                    createdAt = Instant.now(),
                    percent = computePercent(state.chapterId, state.page),
                )
                bookmarksRepository.addBookmark(bookmark)
                onShowToast.call(R.string.bookmark_added)
            }
        }
    }

    fun setIncognitoMode(value: Boolean, dontAskAgain: Boolean) {
        isIncognitoMode.value = value
        if (dontAskAgain) {
            settings.incognitoModeForNsfw = if (value) TriStateOption.ENABLED else TriStateOption.DISABLED
        }
    }

    private fun loadImpl() {
        loadingJob = launchLoadingJob(Dispatchers.Default + EventExceptionHandler(onLoadingError)) {
            var exception: Exception? = null
            var loadedDetails: MangaDetails? = null
            try {
                detailsLoadUseCase(
                    intent, force = false, onlineOnly = savedStateHandle.get<Boolean>(ReaderIntent.EXTRA_ONLINE) == true,
                ) { getStateFromIntent(it)?.chapterId }
                    .retryWhen { cause, attempt ->
                        val cf = cause.findCloudFlareException()
                        attempt < MAX_DETAILS_VERIFICATION_RETRIES && cf is CloudFlareProtectedException &&
                            captchaAutoResolveCoordinator.resolveIfEnabled(cf)
                    }
                    .collect { details ->
                        // Check all branches before the reader narrows the list to one translation.
                        val cached = if (details.isLocal) {
                            dataRepository.findMangaById(details.id, withChapters = true)?.chapters
                        } else null
                        offlineProgress = offlineProgressFor(details.toManga(), cached)
                        soleChapterId = (offlineProgress?.book?.chapters ?: details.allChapters).singleOrNull()?.id
                        loadedDetails = details
                        if (mangaDetails.value == null) {
                            mangaDetails.value = details
                        }
                        chaptersLoader.init(details)
                        val manga = details.toManga()
                        // obtain state
                        if (readingState.value == null) {
                            val newState = getStateFromIntent(manga)
                            if (newState == null) {
                                return@collect // manga not loaded yet if cannot get state
                            }
                            readingState.value = newState
                            val branch = chaptersLoader.peekChapter(newState.chapterId)?.branch
                            selectedBranch.value = branch
                            try {
                                chaptersLoader.loadSingleChapter(newState.chapterId)
                            } catch (e: Exception) {
                                readingState.value = null // try next time
                                exception = e.mergeWith(exception)
                                return@collect
                            }
                            readerMode.value = runCatchingCancellable {
                                detectReaderModeUseCase(manga, newState)
                            }.getOrDefault(settings.defaultReaderMode)
                        }
                        mangaDetails.value = details.filterChapters(selectedBranch.value)
                        notifyStateChanged()
                        publishPages(readingState.value)

                        // save state, once the pages are on their way: this rewrites the whole chapter list
                        if (!isIncognitoMode.firstNotNull()) {
                            readingState.value?.let {
                                val percent = computePercent(it.chapterId, it.page)
                                historyUpdateUseCase(offlineProgress?.book ?: manga, it, percent)
                            }
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                exception = e.mergeWith(exception)
            }
            if (readingState.value == null) {
                val loadedManga = loadedDetails // for smart cast
                if (loadedManga != null) {
                    mangaDetails.value = loadedManga.filterChapters(selectedBranch.value)
                }
                val loadingError = when {
                    exception != null -> exception
                    loadedManga == null || !loadedManga.isLoaded -> null
                    loadedManga.isRestricted -> EmptyMangaException(
                        EmptyMangaReason.RESTRICTED,
                        loadedManga.toManga(),
                        null,
                    )

                    loadedManga.allChapters.isEmpty() -> EmptyMangaException(
                        EmptyMangaReason.NO_CHAPTERS,
                        loadedManga.toManga(),
                        null,
                    )

                    else -> null
                } ?: IllegalStateException("Unable to load manga. This should never happen. Please report")
                onLoadingError.call(loadingError)
            } else exception?.let { e ->
                // manga has been loaded but error occurred
                errorEvent.call(e)
            }
        }
    }

    /**
     * Puts the current pages on screen. Reading them and publishing them go together, one writer at a time: a
     * list read just before a page was found to be hidden, and published just after, would bring that page back
     * for good, as nothing is going to change again to correct it.
     */
    private suspend fun publishPages(state: ReaderState?) = contentLock.withLock {
        content.value = ReaderContent(chaptersLoader.snapshot(), state)
    }

    @AnyThread
    private fun loadPrevNextChapter(currentId: Long, isNext: Boolean) {
        val prevJob = loadingJob
        loadingJob = launchLoadingJob(Dispatchers.Default) {
            prevJob?.join()
            chaptersLoader.loadPrevNextChapter(
                manga = mangaDetails.requireValue(),
                currentId = currentId,
                isNext = isNext,
                readingChapterId = readingState.value?.chapterId,
            )
            publishPages(null)
        }
    }

    @WorkerThread
    private fun notifyStateChanged() {
        val state = getCurrentState() ?: return
        val chapter = chaptersLoader.peekChapter(state.chapterId) ?: return
        val m = mangaDetails.value ?: return
        val chapterIndex = m.chapters[chapter.branch]?.indexOfFirst { it.id == chapter.id } ?: -1
        val newState = ReaderUiState(
            mangaName = m.toManga().title,
            chapter = chapter,
            chapterIndex = chapterIndex,
            chaptersTotal = m.chapters[chapter.branch].sizeOrZero(),
            totalPages = chaptersLoader.getPagesCount(chapter.id),
            currentPage = state.page,
            percent = computePercent(state.chapterId, state.page),
            incognito = isIncognitoMode.value == true,
        )
        uiState.value = newState
        if (isIncognitoMode.value == false) {
            statsCollector.onStateChanged(
                m.id, state, chapterComplete = isChapterEnd(state.chapterId, state.page, newState.totalPages),
            )
            discordRpc.updateRpc(m.toManga(), newState)
        }
    }

    private fun computePercent(chapterId: Long, pageIndex: Int): Float {
        val branch = chaptersLoader.peekChapter(chapterId)?.branch
        val chapters = offlineProgress?.branches?.get(branch)
            ?: mangaDetails.value?.chapters?.get(branch) ?: return PROGRESS_NONE
        val chaptersCount = chapters.size
        val chapterIndex = chapters.indexOfFirst { x -> x.id == chapterId }
        val pagesCount = chaptersLoader.getPagesCount(chapterId)
        if (chapterIndex < 0 || pagesCount <= 0) {
            return PROGRESS_NONE
        }
        val effectiveIndex = if (isChapterEnd(chapterId, pageIndex, pagesCount)) pagesCount - 1 else pageIndex
        val pagePercent = (effectiveIndex + 1) / pagesCount.toFloat()
        val ppc = 1f / chaptersCount
        return ppc * chapterIndex + ppc * pagePercent
    }

    private fun isChapterEnd(chapterId: Long, pageIndex: Int, pagesCount: Int): Boolean {
        if (pagesCount <= 0) return false
        // A hidden last page should not keep the chapter from being counted.
        val lastVisibleIndex = content.value.pages.lastOrNull { it.chapterId == chapterId }?.index
        return pageIndex == (lastVisibleIndex ?: pagesCount - 1)
    }

    private fun observeIsWebtoonZoomEnabled() = settings.observeAsFlow(
        key = AppSettings.KEY_WEBTOON_ZOOM,
        valueProducer = { isWebtoonZoomEnabled },
    )

    private fun observeWebtoonZoomOut() = settings.observeAsFlow(
        key = AppSettings.KEY_WEBTOON_ZOOM_OUT,
        valueProducer = { defaultWebtoonZoomOut },
    )

    private fun getObserveIsZoomControlEnabled() = settings.observeAsFlow(
        key = AppSettings.KEY_READER_ZOOM_BUTTONS,
        valueProducer = { isReaderZoomButtonsEnabled },
    )

    private fun initIncognitoMode() {
        if (isIncognitoMode.value != null) {
            return
        }
        launchJob(Dispatchers.Default) {
            interactor.observeIncognitoMode(manga)
                .collect {
                    when (it) {
                        TriStateOption.ENABLED -> isIncognitoMode.value = true
                        TriStateOption.ASK -> {
                            onAskNsfwIncognito.call(Unit)
                            return@collect
                        }

                        TriStateOption.DISABLED -> isIncognitoMode.value = false
                    }
                }
        }
    }

    private suspend fun getStateFromIntent(manga: Manga): ReaderState? {
        // check if we have at least some chapters loaded
        if (manga.chapters.isNullOrEmpty()) {
            return null
        }
        // specific state is requested
        val requestedState: ReaderState? = savedStateHandle[ReaderIntent.EXTRA_STATE]
        if (requestedState != null) {
            return if (manga.findChapterById(requestedState.chapterId) != null) {
                requestedState
            } else {
                null
            }
        }

        val requestedBranch: String? = savedStateHandle[ReaderIntent.EXTRA_BRANCH]
        // continue reading
        val history = historyRepository.getOne(manga)
        if (history != null) {
            val chapter = manga.findChapterById(history.chapterId) ?: return null
            // specified branch is requested
            return if (ReaderIntent.EXTRA_BRANCH in savedStateHandle) {
                if (chapter.branch == requestedBranch) {
                    getTrackedUnreadState(manga, history, chapter) ?: ReaderState(history)
                } else {
                    ReaderState(manga, requestedBranch)
                }
            } else {
                getTrackedUnreadState(manga, history, chapter) ?: ReaderState(history)
            }
        }

        // start from beginning
        val preferredBranch = requestedBranch ?: manga.getPreferredBranch(null)
        return ReaderState(manga, preferredBranch)
    }

    private suspend fun getTrackedUnreadState(
        manga: Manga,
        history: MangaHistory,
        historyChapter: MangaChapter,
    ): ReaderState? {
        val newChapters = trackingRepository.getNewChaptersCount(manga.id)
        if (newChapters <= 0) {
            return null
        }
        // Auto-jump only on the first open after the new chapters were detected.
        // The saved percent counts the page currently on screen as read, so a position
        // on a chapter's last page — or anywhere inside a single-page long-strip
        // chapter — is indistinguishable from a finished chapter. Once the user has
        // read anything after the detection, their exact saved position must win;
        // otherwise every reopen silently advances one more chapter.
        val detectedAt = trackingRepository.getLastUpdateTime(manga.id)
        if (detectedAt <= 0L || history.updatedAt.toEpochMilli() >= detectedAt) {
            return null
        }
        if (history.scroll > 0) {
            // Mid-page scroll position (webtoon strip) would be discarded by the jump
            return null
        }
        val chapters = manga.getChapters(historyChapter.branch)
        if (chapters.isEmpty()) {
            return null
        }
        val firstUnreadIndex = (chapters.size - newChapters).coerceIn(0, chapters.lastIndex)
        val historyIndex = chapters.indexOfFirst { it.id == history.chapterId }
        if (historyIndex != firstUnreadIndex - 1) {
            return null
        }
        if (history.estimatedReadChaptersCount() < firstUnreadIndex) {
            return null
        }
        return ReaderState(
            chapterId = chapters[firstUnreadIndex].id,
            page = 0,
            scroll = 0,
        )
    }

    private fun MangaHistory.estimatedReadChaptersCount(): Int {
        if (chaptersCount <= 0 || !ReadingProgress.isValid(percent)) {
            return 0
        }
        return if (ReadingProgress.isCompleted(percent)) {
            chaptersCount
        } else {
            (percent * chaptersCount).toInt().coerceIn(0, chaptersCount)
        }
    }

    private fun Exception.mergeWith(other: Exception?): Exception = if (other == null) {
        this
    } else {
        other.addSuppressed(this)
        other
    }
}
