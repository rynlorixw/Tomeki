package org.koitharu.kotatsu.reader.ui

import android.app.assist.AssistContent
import android.content.DialogInterface
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.annotation.MainThread
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.transition.Fade
import androidx.transition.Slide
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.sourcescore.ui.CommunityRatingDelegate
import org.koitharu.kotatsu.sourcescore.ui.CommunityCommentsSheet
import org.koitharu.kotatsu.core.exceptions.resolve.DialogErrorObserver
import org.koitharu.kotatsu.core.exceptions.resolve.SnackbarErrorObserver
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.ReaderMode
import org.koitharu.kotatsu.core.ui.BaseFullscreenActivity
import org.koitharu.kotatsu.core.ui.dialog.buildAlertDialog
import org.koitharu.kotatsu.core.ui.dialog.setCheckbox
import org.koitharu.kotatsu.core.ui.util.MenuInvalidator
import org.koitharu.kotatsu.core.ui.widgets.ZoomControl
import org.koitharu.kotatsu.core.util.IdlingDetector
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.getThemeDimensionPixelOffset
import org.koitharu.kotatsu.core.util.ext.textAndVisible
import org.koitharu.kotatsu.core.util.ext.hasGlobalPoint
import org.koitharu.kotatsu.core.util.ext.isAnimationsEnabled
import org.koitharu.kotatsu.core.util.ext.observe
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.core.util.ext.postDelayed
import org.koitharu.kotatsu.core.util.ext.toUriOrNull
import org.koitharu.kotatsu.core.util.ext.zipWithPrevious
import org.koitharu.kotatsu.databinding.ActivityReaderBinding
import org.koitharu.kotatsu.details.ui.pager.pages.PagesSavedObserver
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.reader.data.TapGridSettings
import org.koitharu.kotatsu.reader.domain.TapGridArea
import org.koitharu.kotatsu.reader.domain.erase.ImageHider
import org.koitharu.kotatsu.reader.domain.indexOfPosition
import org.koitharu.kotatsu.reader.ui.config.ReaderConfigSheet
import org.koitharu.kotatsu.reader.ui.erase.EraseController
import org.koitharu.kotatsu.reader.ui.erase.ErasePageTarget
import org.koitharu.kotatsu.reader.ui.pager.ReaderPage
import org.koitharu.kotatsu.reader.ui.pager.ReaderUiState
import org.koitharu.kotatsu.reader.ui.tapgrid.TapGridDispatcher
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import androidx.appcompat.R as appcompatR

@AndroidEntryPoint
class ReaderActivity :
    BaseFullscreenActivity<ActivityReaderBinding>(),
    TapGridDispatcher.OnGridTouchListener,
    ReaderConfigSheet.Callback,
    ReaderControlDelegate.OnInteractionListener,
    ReaderNavigationCallback,
    IdlingDetector.Callback,
    ZoomControl.ZoomControlListener,
    View.OnClickListener,
    ScrollTimerControlView.OnVisibilityChangeListener {

    @Inject
    lateinit var communityRating: CommunityRatingDelegate

    @Inject
    lateinit var imageHider: ImageHider

    @Inject
    lateinit var settings: AppSettings

    @Inject
    lateinit var tapGridSettings: TapGridSettings

    @Inject
    lateinit var pageSaveHelperFactory: PageSaveHelper.Factory

    @Inject
    lateinit var scrollTimerFactory: ScrollTimer.Factory

    @Inject
    lateinit var screenOrientationHelper: ScreenOrientationHelper

    private val idlingDetector = IdlingDetector(TimeUnit.SECONDS.toMillis(10), this)

    private val viewModel: ReaderViewModel by viewModels()

    override val readerMode: ReaderMode?
        get() = readerManager.currentMode

    private lateinit var scrollTimer: ScrollTimer
    private lateinit var pageSaveHelper: PageSaveHelper
    private lateinit var touchHelper: TapGridDispatcher
    private lateinit var controlDelegate: ReaderControlDelegate
    private var gestureInsets: Insets = Insets.NONE
    private lateinit var readerManager: ReaderManager
    private val hideUiRunnable = Runnable { setUiIsVisible(false) }
    private val hideEInkFlashRunnable = Runnable { einkFlashView.isVisible = false }
    private lateinit var einkFlashView: View
    private var eInkFlashCounter = 0
    private var dockedToolbarHeight = 0
    private var isPanelOffsetAnimating = false
    private var canHideReader = false

    // Tracks whether the foldable device is in an unfolded state (half-opened or flat)
    private var isFoldUnfolded: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(ActivityReaderBinding.inflate(layoutInflater))
        readerManager = ReaderManager(supportFragmentManager, viewBinding.container, settings)
        einkFlashView = createEInkFlashView()
        setDisplayHomeAsUp(isEnabled = true, showUpAsClose = false)
        val surfaceContainer = getThemeColor(com.google.android.material.R.attr.colorSurfaceContainer)
        viewBinding.appbarTop.setBackgroundColor(surfaceContainer)
        viewBinding.appbarTop.setStatusBarForegroundColor(surfaceContainer)
        if (viewBinding.textViewReaderTitle != null) {
            supportActionBar?.setDisplayShowTitleEnabled(false)
        }
        touchHelper = TapGridDispatcher(viewBinding.root, this)
        scrollTimer = scrollTimerFactory.create(resources, this, this)
        pageSaveHelper = pageSaveHelperFactory.create(this)
        controlDelegate = ReaderControlDelegate(resources, settings, tapGridSettings, this)
        viewBinding.zoomControl.listener = this
        viewBinding.actionsView.listener = this
        viewBinding.buttonTimerFab?.setOnClickListener(this)
        idlingDetector.bindToLifecycle(this)
        screenOrientationHelper.applySettings()
        viewModel.isBookmarkAdded.observe(this) { viewBinding.actionsView.isBookmarkAdded = it }
        scrollTimer.isActive.observe(this) {
            updateScrollTimerButton()
            viewBinding.actionsView.setTimerActive(it)
        }
        viewBinding.timerControl.onVisibilityChangeListener = this
        viewBinding.timerControl.attach(scrollTimer, this)
        if (resources.getBoolean(R.bool.is_tablet)) {
            viewBinding.timerControl.updateLayoutParams<CoordinatorLayout.LayoutParams> {
                width = resources.getDimensionPixelSize(R.dimen.reader_timer_control_width_tablet)
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
        }

        val loadingErrorDialog = DialogErrorObserver(
            host = viewBinding.container,
            fragment = null,
            resolver = exceptionResolver,
            onResolved = { isResolved ->
                if (isResolved) {
                    viewModel.reload()
                } else if (viewModel.content.value.pages.isEmpty()) {
                    dispatchNavigateUp()
                }
            },
        )
        viewModel.onLoadingError.observeEvent(this) { error ->
            loadingErrorDialog.emit(error)
        }
        val errorSnackbar = SnackbarErrorObserver(
            host = viewBinding.container,
            fragment = null,
            resolver = exceptionResolver,
            onResolved = null,
        )
        viewModel.onError.observeEvent(this) { error ->
            errorSnackbar.emit(error)
        }
        viewModel.readerMode.observe(this, Lifecycle.State.STARTED, this::onInitReader)
        viewModel.onPageSaved.observeEvent(this, PagesSavedObserver(viewBinding.container))
        viewModel.uiState.zipWithPrevious().observe(this, this::onUiStateChanged)
        viewModel.chapterComments.observe(this) { updateHideReaderAction() }
        combine(
            viewModel.isLoading,
            viewModel.content.map { it.pages.isNotEmpty() }.distinctUntilChanged(),
            ::Pair,
        ).flowOn(Dispatchers.Default)
            .observe(this, this::onLoadingStateChanged)
        viewModel.isKeepScreenOnEnabled.observe(this, this::setKeepScreenOn)
        viewModel.isInfoBarTransparent.observe(this) { viewBinding.infoBar.drawBackground = !it }
        viewModel.isInfoBarEnabled.observe(this, ::onReaderBarChanged)
        viewModel.isBookmarkAdded.observe(this, MenuInvalidator(this))
        viewModel.onAskNsfwIncognito.observeEvent(this) { askForIncognitoMode() }
        viewModel.onShowToast.observeEvent(this) { msgId ->
            Snackbar.make(viewBinding.container, msgId, Snackbar.LENGTH_SHORT)
                .setAnchorView(viewBinding.toolbarDocked)
                .show()
        }
        viewModel.readerSettingsProducer.observe(this) {
            viewBinding.infoBar.applyColorScheme(isBlackOnWhite = it.background.isLight(this))
        }
        viewModel.isZoomControlsEnabled.observe(this) {
            viewBinding.zoomControl.isVisible = it
        }
        addMenuProvider(
            ReaderMenuProvider(
                onOpenMenu = ::openMenu,
                canHideReader = { canHideReader },
                onHideReader = ::hideReader,
                isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
                isTablet = resources.getBoolean(R.bool.is_tablet),
            ),
        )

        observeWindowLayout()

        // Apply initial double-mode considering foldable setting
        applyDoubleModeAuto()
    }

    override fun getParentActivityIntent(): Intent? {
        val manga = viewModel.getMangaOrNull() ?: return null
        return AppRouter.detailsIntent(this, manga)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (!viewBinding.timerControl.isVisible) {
            scrollTimer.onUserInteraction()
        }
        idlingDetector.onUserInteraction()
    }

    override fun onPause() {
        super.onPause()
        viewModel.onPause()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onStop()
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        viewModel.getMangaOrNull()?.publicUrl?.toUriOrNull()?.let { outContent.webUri = it }
    }

    override fun isNsfwContent(): Flow<Boolean> = viewModel.isMangaNsfw

    override fun onIdle() {
        viewModel.saveCurrentState(readerManager.currentReader?.getCurrentState())
        viewModel.onIdle()
    }

    override fun onVisibilityChanged(v: View, visibility: Int) {
        updateScrollTimerButton()
    }

    override fun onZoomIn() {
        readerManager.currentReader?.onZoomIn()
    }

    override fun onZoomOut() {
        readerManager.currentReader?.onZoomOut()
    }

    override fun onClick(v: View) {
        when (v.id) {
            R.id.button_timer_fab -> onScrollTimerClick(isLongClick = false)
        }
    }

    private fun onInitReader(mode: ReaderMode?) {
        if (mode == null) {
            return
        }
        if (readerManager.currentMode != mode) {
            readerManager.replace(mode)
        }
        if (viewBinding.appbarTop.isVisible) {
            lifecycle.postDelayed(TimeUnit.SECONDS.toMillis(1), hideUiRunnable)
        }
        viewBinding.actionsView.setSliderReversed(mode == ReaderMode.REVERSED)
        viewBinding.timerControl.onReaderModeChanged(mode)
    }

    private fun onLoadingStateChanged(value: Pair<Boolean, Boolean>) {
        val (isLoading, hasPages) = value
        val showLoadingLayout = isLoading && !hasPages
        if (viewBinding.layoutLoading.isVisible != showLoadingLayout) {
            val transition = Fade().addTarget(viewBinding.layoutLoading)
            TransitionManager.beginDelayedTransition(viewBinding.root, transition)
            viewBinding.layoutLoading.isVisible = showLoadingLayout
        }
        if (isLoading && hasPages) {
            viewBinding.toastView.show(R.string.loading_)
        } else {
            viewBinding.toastView.hide()
        }
        invalidateOptionsMenu()
    }

    override fun onGridTouch(area: TapGridArea): Boolean {
        return isReaderResumed() && controlDelegate.onGridTouch(area)
    }

    override fun onGridLongTouch(area: TapGridArea) {
        if (isReaderResumed()) {
            controlDelegate.onGridLongTouch(area)
        }
    }

    override fun onProcessTouch(rawX: Int, rawY: Int): Boolean {
        return if (
            rawX <= gestureInsets.left ||
            rawY <= gestureInsets.top ||
            rawX >= viewBinding.root.width - gestureInsets.right ||
            rawY >= viewBinding.root.height - gestureInsets.bottom ||
            viewBinding.appbarTop.hasGlobalPoint(rawX, rawY) ||
            viewBinding.toolbarDocked?.hasGlobalPoint(rawX, rawY) == true
        ) {
            false
        } else {
            val touchables = window.peekDecorView()?.touchables
            touchables?.none { it.hasGlobalPoint(rawX, rawY) } != false
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        touchHelper.dispatchTouchEvent(ev)
        if (!viewBinding.timerControl.hasGlobalPoint(ev.rawX.toInt(), ev.rawY.toInt())) {
            scrollTimer.onTouchEvent(ev)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return controlDelegate.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        return controlDelegate.onKeyUp(keyCode, event) || super.onKeyUp(keyCode, event)
    }

    override fun onChapterSelected(chapter: MangaChapter): Boolean {
        viewModel.switchChapter(chapter.id, 0)
        return true
    }

    override fun onPageSelected(page: ReaderPage): Boolean {
        lifecycleScope.launch(Dispatchers.Default) {
            val pages = viewModel.content.value.pages
            var index = pages.indexOfFirst { it.chapterId == page.chapterId && it.id == page.id }
            if (index == -1) {
                // The page slider counts every page of the chapter, including those since hidden
                index = pages.indexOfPosition(page.chapterId, page.index) ?: -1
            }
            if (index != -1) {
                withContext(Dispatchers.Main) {
                    readerManager.currentReader?.switchPageTo(index, true)
                }
            } else {
                viewModel.switchChapter(page.chapterId, page.index)
            }
        }
        return true
    }

    override fun onReaderModeChanged(mode: ReaderMode) {
        viewModel.saveCurrentState(readerManager.currentReader?.getCurrentState())
        viewModel.switchMode(mode)
        viewBinding.timerControl.onReaderModeChanged(mode)
    }

    override fun onDoubleModeChanged(isEnabled: Boolean) {
        // Combine manual toggle with foldable auto setting
        applyDoubleModeAuto(isEnabled)
    }

    private fun applyDoubleModeAuto(manualEnabled: Boolean? = null) {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        // Auto double-page on foldable when device is unfolded (half-opened or flat)
        val autoFoldable = settings.isReaderDoubleOnFoldable && isFoldUnfolded
        val enabled = manualEnabled ?: settings.isReaderDoubleOnLandscape
        val manualActive = enabled && (!settings.isReaderDoubleLandscapeOnly || isLandscape)
        val autoEnabled = autoFoldable || manualActive
        readerManager.setDoubleReaderMode(autoEnabled)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyDoubleModeAuto()
    }

    private fun setKeepScreenOn(isKeep: Boolean) {
        if (isKeep) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && hasViewBinding()) {
            applyReaderSystemBars()
            updateHideReaderAction()
        }
    }

    private fun applyReaderSystemBars() {
        val fullscreen = settings.isReaderFullscreenEnabled
        viewBinding.infoBar.isTimeVisible = fullscreen
        systemUiController.setSystemUiVisible(viewBinding.appbarTop.isVisible || !fullscreen)
    }

    private fun setUiIsVisible(isUiVisible: Boolean) {
        if (viewBinding.appbarTop.isVisible != isUiVisible) {
            if (isAnimationsEnabled) {
                val transition = TransitionSet()
                    .setOrdering(TransitionSet.ORDERING_TOGETHER)
                    .addTransition(Slide(Gravity.TOP).addTarget(viewBinding.appbarTop))
                    .addTransition(Fade().addTarget(viewBinding.infoBar))
                viewBinding.toolbarDocked?.let {
                    transition.addTransition(Slide(Gravity.BOTTOM).addTarget(it))
                }
                TransitionManager.beginDelayedTransition(viewBinding.root, transition)
            }
            viewBinding.appbarTop.isVisible = isUiVisible
            viewBinding.toolbarDocked?.isVisible = isUiVisible
            viewBinding.infoBar.isGone = isUiVisible || (!viewModel.isInfoBarEnabled.value)
            updateScrollTimerButton()
            updateTimerPanelOffset(animate = true)
            applyReaderSystemBars()
            viewBinding.root.requestApplyInsets()
        }
    }

    override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
        gestureInsets = insets.getInsets(WindowInsetsCompat.Type.systemGestures())
        val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        val tappableInsets = insets.getInsets(WindowInsetsCompat.Type.tappableElement())
        viewBinding.toolbar.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = systemBars.top
            rightMargin = systemBars.right
            leftMargin = systemBars.left
        }
        viewBinding.toolbarDocked?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            val dockedMargin = resources.getDimensionPixelSize(R.dimen.screen_padding)
            bottomMargin = tappableInsets.bottom + dockedMargin
            val isTablet = resources.getBoolean(R.bool.is_tablet)
            if (isTablet) {
                val maxDockWidth = resources.getDimensionPixelSize(R.dimen.reader_floating_toolbar_max_width)
                val availableWidth = v.width - systemBars.left - systemBars.right
                val dockWidth = minOf(maxDockWidth, availableWidth - (dockedMargin * 2))
                width = dockWidth
                val sideMargin = (availableWidth - dockWidth) / 2
                leftMargin = systemBars.left + sideMargin
                rightMargin = systemBars.right + sideMargin
            } else {
                rightMargin = systemBars.right + dockedMargin
                leftMargin = systemBars.left + dockedMargin
            }
        }
        viewBinding.toolbarDocked?.let { docked ->
            dockedToolbarHeight = maxOf(dockedToolbarHeight, docked.height)
            val panelMargin = tappableInsets.bottom + resources.getDimensionPixelSize(R.dimen.screen_padding)
            viewBinding.timerControl.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                if (bottomMargin != panelMargin) {
                    bottomMargin = panelMargin
                }
            }
            updateTimerPanelOffset(animate = false)
        }
        viewBinding.infoBar.updatePadding(
            top = ViewCompat.getRootWindowInsets(v)
                ?.getInsets(WindowInsetsCompat.Type.systemBars())?.top
                ?: systemBars.top,
        )
        val innerInsets = Insets.of(
            systemBars.left,
            if (viewBinding.appbarTop.isVisible) viewBinding.appbarTop.height else systemBars.top,
            systemBars.right,
            viewBinding.toolbarDocked?.takeIf { it.isVisible }?.height ?: systemBars.bottom,
        )
        return WindowInsetsCompat.Builder(insets)
            .setInsets(WindowInsetsCompat.Type.systemBars(), innerInsets)
            .build()
    }

    override fun getPageAt(index: Int): ReaderPage? {
        val page = viewModel.getCurrentChapterPages()?.getOrNull(index) ?: return null
        val chapterId = viewModel.getCurrentState()?.chapterId ?: return null
        return ReaderPage(page, index, chapterId)
    }

    override fun switchPageBy(delta: Int) {
        readerManager.currentReader?.switchPageBy(delta)
    }

    override fun switchChapterBy(delta: Int) {
        viewModel.switchChapterBy(delta)
    }

    override fun openMenu() {
        viewModel.saveCurrentState(readerManager.currentReader?.getCurrentState())
        val currentMode = readerManager.currentMode ?: return
        router.showReaderConfigSheet(currentMode)
    }

    override fun scrollBy(delta: Int, smooth: Boolean): Boolean {
        return readerManager.currentReader?.scrollBy(delta, smooth) == true
    }

    override fun toggleUiVisibility() {
        setUiIsVisible(!viewBinding.appbarTop.isVisible)
    }

    private fun chapterCommentsUrl(): String? {
        if (settings.offlineMode) return null
        // A source may still be resolving the next chapter when the menu is tapped.
        return viewModel.chapterComments.value?.takeIf {
            it.chapterId == viewModel.uiState.value?.chapter?.id
        }?.url
    }

    private fun updateHideReaderAction() {
        val available = chapterCommentsUrl() != null
        if (available != canHideReader) {
            canHideReader = available
            invalidateOptionsMenu()
        }
    }

    private fun hideReader() {
        val url = chapterCommentsUrl() ?: return
        scrollTimer.setActive(false)
        if (viewBinding.timerControl.isVisible) viewBinding.timerControl.hide()
        setUiIsVisible(false)
        router.openChapterComments(url, viewModel.isIncognitoMode.value != false)
    }

    override fun isReaderResumed(): Boolean {
        val reader = readerManager.currentReader ?: return false
        return reader.isResumed && supportFragmentManager.fragments.lastOrNull() === reader
    }

    override fun onBookmarkClick() {
        viewModel.toggleBookmark()
    }

    /**
     * The one place the reader touches the community feature, mirroring the details screen: this file
     * is upstream Kotatsu's and the fork has to keep rebasing onto it.
     *
     * Scoped to the chapter rather than the work - the comments worth reading while you are three
     * pages into chapter 40 are the ones about chapter 40.
     */
    override fun onCommentsClick() {
        if (!communityRating.isAvailable) {
            Snackbar.make(viewBinding.root, R.string.community_comments_unavailable, Snackbar.LENGTH_SHORT).show()
            return
        }
        val manga = viewModel.getMangaOrNull() ?: return
        // The chapter *number*, resolved through the same key the details screen would use. The
        // reading state carries Kotatsu's local chapter id, which is a hash of the source's url and
        // so is unique to this source and this install - scoping a thread to it would have given
        // every reader a private thread and called it a community.
        val localId = viewModel.getCurrentState()?.chapterId
        val number = manga.chapters?.firstOrNull { it.id == localId }?.number
        val chapterId = number?.let { communityRating.chapterKey(it) }
        lifecycleScope.launch {
            val workId = communityRating.workId(manga)
            if (workId == null) {
                Snackbar.make(viewBinding.root, R.string.community_comments_unavailable, Snackbar.LENGTH_SHORT).show()
            } else {
                CommunityCommentsSheet.show(supportFragmentManager, workId, chapterId)
            }
        }
    }

    override fun onSavePageClick() {
        viewModel.saveCurrentPage(pageSaveHelper)
    }

    override fun onScrollTimerClick(isLongClick: Boolean) {
        if (isLongClick) {
            scrollTimer.setActive(!scrollTimer.isActive.value)
        } else {
            viewBinding.timerControl.showOrHide()
        }
    }

    override fun toggleScreenOrientation() {
        if (screenOrientationHelper.toggleScreenOrientation()) {
            Snackbar.make(
                viewBinding.container,
                if (screenOrientationHelper.isLocked) {
                    R.string.screen_rotation_locked
                } else {
                    R.string.screen_rotation_unlocked
                },
                Snackbar.LENGTH_SHORT,
            ).setAnchorView(viewBinding.toolbarDocked)
                .show()
        }
    }

    override fun switchPageTo(index: Int) {
        val pages = viewModel.getCurrentChapterPages()
        val page = pages?.getOrNull(index) ?: return
        val chapterId = viewModel.getCurrentState()?.chapterId ?: return
        onPageSelected(ReaderPage(page, index, chapterId))
    }

    private fun onReaderBarChanged(isBarEnabled: Boolean) {
        viewBinding.infoBar.isVisible = isBarEnabled && viewBinding.appbarTop.isGone
    }

    private fun onUiStateChanged(pair: Pair<ReaderUiState?, ReaderUiState?>) {
        val (previous: ReaderUiState?, uiState: ReaderUiState?) = pair
        if (previous?.chapter != uiState?.chapter) updateHideReaderAction()
        val titleText = uiState?.mangaName ?: getString(R.string.loading_)
        title = titleText
        viewBinding.textViewReaderTitle?.text = titleText
        viewBinding.infoBar.update(uiState)
        if (uiState == null) {
            supportActionBar?.subtitle = null
            viewBinding.textViewReaderSubtitle?.isVisible = false
            viewBinding.actionsView.setSliderValue(0, 1)
            viewBinding.actionsView.isSliderEnabled = false
            viewBinding.actionsView.isScrubPreviewEnabled = false
            return
        }
        viewBinding.actionsView.isScrubPreviewEnabled = uiState.isSliderAvailable() &&
            getPageAt(uiState.currentPage) != null
        val chapterTitle = uiState.getChapterTitle(resources)
        val subtitleText = when {
            uiState.incognito -> getString(R.string.incognito_mode)
            else -> chapterTitle
        }
        supportActionBar?.subtitle = subtitleText
        viewBinding.textViewReaderSubtitle?.textAndVisible = subtitleText
        if (
            settings.isReaderChapterToastEnabled &&
            chapterTitle != previous?.getChapterTitle(resources) &&
            chapterTitle.isNotEmpty()
        ) {
            viewBinding.toastView.showTemporary(chapterTitle, TOAST_DURATION)
        }
        flashOnPageChanged(previous, uiState)
        if (uiState.isSliderAvailable()) {
            viewBinding.actionsView.setSliderValue(
                value = uiState.currentPage,
                max = uiState.totalPages - 1,
            )
        } else {
            viewBinding.actionsView.setSliderValue(0, 1)
        }
        viewBinding.actionsView.isSliderEnabled = uiState.isSliderAvailable()
        viewBinding.actionsView.isNextEnabled = uiState.hasNextChapter()
        viewBinding.actionsView.isPrevEnabled = uiState.hasPreviousChapter()
    }

    private fun createEInkFlashView(): View {
        return View(this).apply {
            isVisible = false
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            viewBinding.root.addView(
                this,
                CoordinatorLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
    }

    @MainThread
    private fun flashOnPageChanged(previous: ReaderUiState?, uiState: ReaderUiState) {
        if (previous == null) {
            return
        }
        if (previous.chapter.id == uiState.chapter.id && previous.currentPage == uiState.currentPage) {
            return
        }
        if (!settings.isEInkFlashEnabled) {
            eInkFlashCounter = 0
            return
        }
        eInkFlashCounter++
        if (eInkFlashCounter % settings.eInkFlashEvery == 0) {
            showEInkFlash()
        }
    }

    private fun showEInkFlash() {
        einkFlashView.removeCallbacks(hideEInkFlashRunnable)
        einkFlashView.animate().cancel()
        einkFlashView.setBackgroundColor(settings.eInkFlashColor.colorInt)
        einkFlashView.bringToFront()
        einkFlashView.isVisible = true
        einkFlashView.postDelayed(hideEInkFlashRunnable, settings.eInkFlashDuration.toLong())
    }

    private fun updateTimerPanelOffset(animate: Boolean) {
        if (viewBinding.toolbarDocked == null) return
        val panels = listOfNotNull<View>(
            viewBinding.timerControl,
            viewBinding.buttonTimerFab,
        )
        if (!animate && isPanelOffsetAnimating) return
        val target = if (viewBinding.appbarTop.isVisible) {
            -(dockedToolbarHeight + resources.getDimensionPixelSize(R.dimen.screen_padding)).toFloat()
        } else {
            0f
        }
        panels.forEach { it.animate().cancel() }
        if (animate && isAnimationsEnabled) {
            isPanelOffsetAnimating = true
            panels.forEach { panel ->
                panel.animate()
                    .translationY(target)
                    .setDuration(PANEL_SLIDE_DURATION)
                    .setInterpolator(AccelerateDecelerateInterpolator())
                    .withEndAction { isPanelOffsetAnimating = false }
                    .start()
            }
        } else {
            isPanelOffsetAnimating = false
            panels.forEach { it.translationY = target }
        }
    }

    private fun updateScrollTimerButton() {
        val button = viewBinding.buttonTimerFab ?: return
        val isButtonVisible = scrollTimer.isActive.value
            && settings.isReaderAutoscrollFabVisible
            && !viewBinding.appbarTop.isVisible
            && !viewBinding.timerControl.isVisible
        if (button.isVisible != isButtonVisible) {
            val transition = Fade().addTarget(button)
            TransitionManager.beginDelayedTransition(viewBinding.root, transition)
            button.isVisible = isButtonVisible
        }
    }

    // Observe foldable window layout to auto-enable double-page if configured
    private fun observeWindowLayout() {
        WindowInfoTracker.getOrCreate(this)
            .windowLayoutInfo(this)
            .onEach { info ->
                val fold = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                val unfolded = when (fold?.state) {
                    FoldingFeature.State.HALF_OPENED, FoldingFeature.State.FLAT -> true
                    else -> false
                }
                if (unfolded != isFoldUnfolded) {
                    isFoldUnfolded = unfolded
                    applyDoubleModeAuto()
                }
            }
            .launchIn(lifecycleScope)
    }

    private fun askForIncognitoMode() {
        showIncognitoModeDialog(
            activity = this,
            onResult = { incognito, dontAskAgain ->
                viewModel.setIncognitoMode(incognito, dontAskAgain)
            },
            onCancel = { finishAfterTransition() },
        )
    }

    companion object {

        private const val TOAST_DURATION = 2000L

        private const val ERASE_TUTORIAL_DELAY_MS = 1_200L

        private const val PANEL_SLIDE_DURATION = 250L
    }
}
