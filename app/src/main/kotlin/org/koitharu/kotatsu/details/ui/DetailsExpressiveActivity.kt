package org.koitharu.kotatsu.details.ui

import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.settings.compose.GoogleSans
import android.app.assist.AssistContent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.ReaderIntent
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.os.AppShortcutManager
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.ui.util.ReversibleActionObserver
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.favourites.ui.categories.select.DefaultCategoryDialog
import org.koitharu.kotatsu.core.util.ext.toUriOrNull
import org.koitharu.kotatsu.parsers.util.nullIfEmpty
import org.koitharu.kotatsu.databinding.ActivityDetailsExpressiveBinding
import org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet
import org.koitharu.kotatsu.download.ui.worker.DownloadStartedObserver
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.rememberBooleanPref
import org.koitharu.kotatsu.settings.compose.rememberDetailsBackdropBlurPref
import coil3.ImageLoader
import javax.inject.Inject

/**
 * Brand-new Material 3 Expressive details screen, rendered entirely with Jetpack Compose. It shares
 * [DetailsViewModel] and the [org.koitharu.kotatsu.details.ui.pager.ChaptersPagesSheet] bottom sheet
 * with the legacy [DetailsActivity], but lays everything out fresh: a frosted cover backdrop, an
 * oversized rounded poster, playful stat pills, and large tactile cards.
 */
@AndroidEntryPoint
class DetailsExpressiveActivity :
	BaseActivity<ActivityDetailsExpressiveBinding>() {

	@Inject lateinit var coil: ImageLoader
	@Inject lateinit var settings: AppSettings
	@Inject lateinit var shortcutManager: AppShortcutManager

	private val readingLog by viewModels<ReadingLogViewModel>()
	private val viewModel: DetailsViewModel by viewModels()

	/** The quick-add button asked for a default category; the title is added once one is picked. */
	private var isQuickFavouritePending = false
	private lateinit var menuProvider: DetailsMenuProvider

	/** Where the chapters popup's top edge opens, on screen (px); NaN until laid out. */
	var chaptersSheetTop = Float.NaN
		private set

	private val topInset = mutableIntStateOf(0)
	private val bottomInset = mutableIntStateOf(0)
	private var lastTopInset = -1
	private var lastBottomInset = -1
	private var isDarkTheme = false

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		// Resolve the three variable-font weights used by the title, status and
		// progress in parallel with view inflation. Compose shares the typeface
		// cache across activities. Never block first draw waiting for this work.
		val app = applicationContext
		lifecycleScope.launch(Dispatchers.Default) {
			val fonts = createFontFamilyResolver(app)
			fonts.resolve(GoogleSans, FontWeight.Bold)
			fonts.resolve(GoogleSans, FontWeight.SemiBold)
			fonts.resolve(GoogleSans, FontWeight.Normal)
		}
		setContentView(ActivityDetailsExpressiveBinding.inflate(layoutInflater))
		WindowCompat.setDecorFitsSystemWindows(window, false)
		isDarkTheme = ColorUtils.calculateLuminance(getThemeColor(android.R.attr.colorBackground)) <= 0.5
		WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = !isDarkTheme
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)
		supportActionBar?.setDisplayShowTitleEnabled(false)
		setupChaptersPane()
		setupContent()

		menuProvider = DetailsMenuProvider(
			activity = this,
			viewModel = viewModel,
			snackbarHost = viewBinding.composeView,
			appShortcutManager = shortcutManager,
		)
		addMenuProvider(menuProvider)

		viewModel.isStatsAvailable.observe(this) { menuProvider.refreshIfChanged() }
		viewModel.remoteManga.observe(this) { menuProvider.refreshIfChanged() }
		viewModel.favouriteCategories.observe(this) { menuProvider.refreshIfChanged() }
		viewModel.history.observe(this) { menuProvider.refreshIfChanged() }
		readingLog.correctedChapter.observe(this) { id ->
			viewModel.mangaDetails.value?.allChapters?.firstOrNull { it.id == id }?.let { chapter ->
				viewModel.setSelectedBranch(chapter.branch)
			}
		}
		viewModel.dismissedIndex.observe(this) { menuProvider.refreshIfChanged() }
		viewModel.mangaDetails.observe(this) { details ->
			val name = details?.toManga()?.title
			if (name != null && name != title) title = name
			menuProvider.refreshIfChanged()
		}
		viewModel.onTrackingProgressSynced.observeEvent(this) { chapter ->
			Toast.makeText(
				this,
				getString(R.string.tracking_progress_synced, chapter),
				Toast.LENGTH_SHORT,
			).show()
		}
		viewModel.onActionDone
			.filterNot { router.isChapterPagesSheetShown() }
			.observeEvent(this, ReversibleActionObserver(viewBinding.composeView))
		viewModel.onError
			.filterNot { router.isChapterPagesSheetShown() }
			.observeEvent(
				this,
				DetailsErrorObserver(
					activity = this,
					snackbarHost = viewBinding.composeView,
					bottomSheet = null,
					viewModel = viewModel,
					resolver = exceptionResolver,
				),
			)
		viewModel.onMangaRemoved.observeEvent(this) { finishAfterTransition() }
		viewModel.onQuickFavouriteBlocked.observeEvent(this) { hasCategories ->
			if (hasCategories) {
				// First use: ask for the default category, then finish the add.
				isQuickFavouritePending = true
				router.showDefaultCategoryDialog()
			} else {
				viewModel.getMangaOrNull()?.let { router.showFavoriteDialog(it) }
			}
		}
		supportFragmentManager.setFragmentResultListener(DefaultCategoryDialog.REQUEST_KEY, this) { _, _ ->
			if (isQuickFavouritePending) {
				isQuickFavouritePending = false
				viewModel.quickFavourite()
			}
		}
		viewModel.onDownloadStarted
			.filterNot { router.isChapterPagesSheetShown() }
			.observeEvent(this, DownloadStartedObserver(viewBinding.composeView))
	}

	override fun onProvideAssistContent(outContent: AssistContent) {
		super.onProvideAssistContent(outContent)
		viewModel.getMangaOrNull()?.publicUrl?.toUriOrNull()?.let { outContent.webUri = it }
	}

	override fun isNsfwContent(): Flow<Boolean> =
		viewModel.manga.map { it?.contentRating == ContentRating.ADULT }

	private fun setupContent() {
		val actions = DetailsExpressiveActions(
			onCoverClick = { manga ->
				val url = viewModel.coverUrl.value ?: return@DetailsExpressiveActions
				router.openImage(url = url, source = manga.source)
			},
			onTitleClick = { title ->
				router.showMangaTitleDialog(
					title.nullIfEmpty() ?: return@DetailsExpressiveActions,
					viewModel.getMangaOrNull()?.source ?: return@DetailsExpressiveActions,
				)
			},
			onAlternatives = { router.openAlternatives(it) },
			onSourceClick = { manga -> router.openList(manga.source, null, null) },
			onLocalClick = { manga -> router.showLocalInfoDialog(manga) },
			onFavoriteClick = { manga -> router.showFavoriteDialog(manga) },
			onQuickFavoriteClick = viewModel::quickFavourite,
			onAuthorClick = { author ->
				router.showAuthorDialog(author, viewModel.getMangaOrNull()?.source ?: return@DetailsExpressiveActions)
			},
			onTagClick = { tag -> router.showTagDialog(tag) },
			onScrobblingMore = {
				router.showScrobblingSelectorSheet(
					manga = viewModel.getMangaOrNull() ?: return@DetailsExpressiveActions,
					scrobblerService = viewModel.scrobblingInfo.value.firstOrNull()?.scrobbler,
				)
			},
			onScrobblingCardClick = { index -> router.showScrobblingInfoSheet(index) },
			onRelatedMore = { manga -> router.openRelated(manga) },
			onRelatedClick = { manga -> router.openDetails(manga) },
			onReadClick = { openReader(isIncognitoMode = false) },
			onReadOnlineClick = { openReader(isIncognitoMode = false, online = true) },
			onIncognitoClick = { openReader(isIncognitoMode = true) },
			onForgetHistoryClick = { viewModel.removeFromHistory() },
			// The two-pane layout always shows the chapters, so there's nothing to open.
			onChaptersClick = if (viewBinding.containerChapters == null) {
				{ router.showChapterPagesSheet() }
			} else {
				null
			},
			onChaptersSheetAnchorMoved = { chaptersSheetTop = it },
		)
		viewBinding.composeView.setViewCompositionStrategy(
			ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
		)
		viewBinding.composeView.setContent {
			org.koitharu.kotatsu.settings.compose.KurohaTheme {
				val density = androidx.compose.ui.platform.LocalDensity.current
				// Read cover and title from the same snapshot. Independent collectors
				// previously rebuilt the screen with a stale cover during refresh.
				val details by viewModel.mangaDetails.collectAsStateWithLifecycle()
				val history by viewModel.historyInfo.collectAsStateWithLifecycle()
				val loading by viewModel.showLoading.collectAsStateWithLifecycle()
				val favs by viewModel.favouriteCategories.collectAsStateWithLifecycle()
				val scrob by viewModel.scrobblingInfo.collectAsStateWithLifecycle()
				val related by viewModel.relatedManga.collectAsStateWithLifecycle()
				val localSize by viewModel.localSize.collectAsStateWithLifecycle()
				val coverRefreshes by viewModel.coverRefreshes.collectAsStateWithLifecycle()
				val tags by viewModel.tags.collectAsStateWithLifecycle()
				val favLabel = remember(favs) { favs.takeIf { it.isNotEmpty() }?.joinToString { it.title } }

				val isBackdropEnabled by rememberBooleanPref(AppSettings.KEY_DETAILS_BACKDROP, false)
				val backdropBlurAmount = if (isBackdropEnabled) {
					rememberDetailsBackdropBlurPref(AppSettings.KEY_DETAILS_BACKDROP_BLUR_AMOUNT, 2).value
				} else 0

				DetailsExpressiveScreen(
					readingLog = readingLog,
					details = details,
					tags = tags,
					historyInfo = history,
					isLoading = loading,
					sourceFailed = viewModel.sourceFailed.collectAsStateWithLifecycle().value,
					favouriteCount = favs.size,
					favouriteLabel = favLabel,
					scrobblings = scrob,
					related = related,
					localSize = localSize,
					imageLoader = coil,
					coverUrl = details?.coverUrl,
					coverRefreshes = coverRefreshes,
					backdropUrl = details?.backdropUrl,
					isBackdropEnabled = isBackdropEnabled,
					backdropBlurAmount = backdropBlurAmount,
					style = settings.detailsUiMode,
					topInset = with(density) { topInset.intValue.toDp() },
					bottomContentPadding = with(density) { bottomInset.intValue.toDp() },
					onRefresh = viewModel::reload,
					actions = actions,
				)
			}
		}
	}

	/**
	 * Wide screens get the chapters sheet embedded as a permanent right pane. After a rotation or resize
	 * into the single-column layout the restored pane has no container any more, so it's dropped before
	 * the fragment manager tries to create its view.
	 */
	private fun setupChaptersPane() {
		val fm = supportFragmentManager
		val pane = fm.findFragmentByTag(TAG_CHAPTERS_PANE)
		if (viewBinding.containerChapters == null) {
			if (pane != null) fm.commitNow { remove(pane) }
		} else if (pane == null) {
			fm.commit { add(R.id.container_chapters, ChaptersPagesSheet(), TAG_CHAPTERS_PANE) }
		}
	}

	// Opens the reader for the current/first chapter, mirroring the read button's behaviour: it bails
	// out with a hint if the last-read chapter is no longer available, and surfaces a toast when an
	// incognito session is started so the mode change is obvious.
	private fun openReader(isIncognitoMode: Boolean, online: Boolean = false) {
		val manga = viewModel.getMangaOrNull() ?: return
		if (viewModel.historyInfo.value.isChapterMissing) {
			Snackbar.make(viewBinding.composeView, R.string.chapter_is_missing, Snackbar.LENGTH_SHORT).show()
			return
		}
		val intentBuilder = ReaderIntent.Builder(this)
			.manga(manga)
			.branch(viewModel.selectedBranchValue)
		if (online) intentBuilder.online()
		if (isIncognitoMode) {
			intentBuilder.incognito()
		}
		router.openReader(intentBuilder.build())
		if (isIncognitoMode) {
			Toast.makeText(this, R.string.incognito_mode, Toast.LENGTH_SHORT).show()
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
		if (bars.top != lastTopInset || bars.bottom != lastBottomInset) {
			lastTopInset = bars.top
			lastBottomInset = bars.bottom
			topInset.intValue = bars.top
			bottomInset.intValue = bars.bottom
			if (viewBinding.appbar.paddingTop != bars.top) {
				viewBinding.appbar.updatePadding(top = bars.top)
			}
			viewBinding.containerChapters?.let {
				if (it.paddingTop != bars.top) {
					it.updatePadding(top = bars.top)
				}
			}
		}
		return insets
	}

	private companion object {
		const val TAG_CHAPTERS_PANE = "chapters_pane"
	}

}
