package org.koitharu.kotatsu.browser

import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.koitharu.kotatsu.core.exceptions.CloudFlareProtectedException
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.browser.cloudflare.CloudFlareActivity
import org.koitharu.kotatsu.main.ui.dashboard.DashboardViewModel
import org.koitharu.kotatsu.main.ui.dashboard.LinkIntakeDialog
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.activity.viewModels
import androidx.activity.addCallback
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import android.view.WindowManager
import android.webkit.WebSettings
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koitharu.kotatsu.core.nav.ReaderIntent
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import java.io.ByteArrayInputStream
import javax.inject.Inject
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContract
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.exceptions.InteractiveActionRequiredException
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.parser.ParserMangaRepository
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.model.MangaSource

@AndroidEntryPoint
class BrowserActivity : BaseBrowserActivity() {

	@Inject lateinit var coverLoader: dagger.Lazy<coil3.ImageLoader>
	@Inject lateinit var smartReader: dagger.Lazy<SmartReader>
	private lateinit var webReader: WebChapterReader
	private val readerBars by lazy { org.koitharu.kotatsu.core.ui.util.SystemUiController(window) }
	private val chapterComments by lazy { intent.getBooleanExtra(CHAPTER_COMMENTS, false) }
	private val smart by lazy { intent.getBooleanExtra(SMART, false) }
	private val prefs by lazy { getSharedPreferences("smart_browser", MODE_PRIVATE) }
	private val books by viewModels<BrowserBookModel>()
	private var menuVisible by mutableStateOf(false)
	private var loading by mutableStateOf(false)
	private var imeVisible by mutableStateOf(false)
	private val mainFrame = MainFrameFailure()
	private var history = emptyList<BrowserTabs.Position>()
	private var restore: BrowserTabs.Position? = null
	private var challenge by mutableStateOf<CloudFlareProtectedException?>(null)
	private var verifiedPage: String? = null
	private val verification = registerForActivityResult(CloudFlareActivity.Contract()) { verified ->
		val url = verifiedPage
		verifiedPage = null
		if (verified && url != null && viewBinding.webView.url == url) inspect(url, manual = true)
	}
	private val searchModel by viewModels<BrowseSearchModel>()
	private val intake by viewModels<DashboardViewModel>()
	private val pendingLinks = mutableStateOf<String?>(null)
	private val session by viewModels<BrowserTabs>()
	private val addressVisible = mutableStateOf(false)
	private val privateMode by lazy { intent.getBooleanExtra(PRIVATE, false) || entryPoint.settings.isIncognitoModeEnabled }
	private var privateProfile: String? = null
	private var atHome by mutableStateOf(false)
	private var tabsVisible by mutableStateOf(false)
	private var newTabRequest by mutableIntStateOf(0)
	private var forceNewTab = false
	private var webFallback: String? = null
	private var readWhenLoaded: String? = null
	private var pendingLink: BrowserTabs.Position? = null
	private var navigatingBack = false
	private var resetHistory = false
	private var lookup: Job? = null
	private var lastAttempt: String? = null
	private var resolvingUrl: String? = null
	private var returnUrl: String? = null
	@Volatile private var blockAds = true

	override fun prepareBrowser() {
		if (smart || privateMode || chapterComments) viewBinding.webView.isSaveEnabled = false
		if (!privateMode) return
		intent.putExtra(PRIVATE, true)
		window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
		if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
			val name = "tomeki-private-" + java.util.UUID.randomUUID()
			runCatching { WebViewCompat.setProfile(viewBinding.webView, name) }
				.onSuccess { privateProfile = name }
		}
	}

	override fun onDestroy() {
		super.onDestroy()
		privateProfile?.let { name ->
			runCatching { ProfileStore.getInstance().deleteProfile(name) }
		}
	}

	private fun rememberTab() {
		if (atHome || resolvingUrl != null || returnUrl != null) return
		val web = viewBinding.webView
		val url = web.url ?: return
		session.rememberPosition(url, restore?.takeIf { it.url == url }?.scroll ?: web.scrollY, history)
	}

	private fun clearPage() {
		webReader.reset()
		lookup?.cancel()
		books.clear()
		pageCaption.value = ""
		challenge = null
	}

	private fun showHome() {
		rememberTab()
		clearPage()
		atHome = true
		webFallback = null
		readWhenLoaded = null
		restore = null
		pendingLink = null
		forceNewTab = false
		addressVisible.value = false
		lookup?.cancel()
		resolvingUrl = null
		returnUrl = null
		lastAttempt = null
		with(viewBinding) {
			webView.stopLoading()
			if (webView.url != null) webView.loadUrl("about:blank")
			webView.isVisible = false
			browserControls.isVisible = false
			progressBar.isVisible = false
			browserHome.isVisible = true
		}
	}

	private fun showPage(url: String, restoring: Boolean = false) {
		if (!allowedPage(url)) {
			// Don't leave the outgoing document under the newly selected tab's URL.
			atHome = true
			showHome()
			return
		}
		viewBinding.browserHome.clearFocus()
		ViewCompat.getWindowInsetsController(viewBinding.root)?.hide(WindowInsetsCompat.Type.ime())
		viewBinding.webView.stopLoading()
		pendingLink = null
		navigatingBack = false
		forceNewTab = false
		atHome = false
		resetHistory = true
		history = session.previousPages()
		restore = session.restoredScroll(url)?.let { BrowserTabs.Position(url, it) }
		viewBinding.browserHome.isVisible = false
		viewBinding.browserControls.isVisible = true
		viewBinding.webView.isVisible = true
		navigate(url, restoring || restore != null)
	}

	@Composable
	private fun TabSwitcher() {
		val state by session.state.collectAsState()
		BrowserTabSwitcher(
			urls = state.urls, titles = state.titles, current = state.current, privateMode = privateMode,
			dismiss = { tabsVisible = false },
			select = { index ->
				tabsVisible = false
				if (index in state.urls.indices && (atHome || index != session.current)) {
					rememberTab()
					showPage(session.select(index))
				}
			},
			close = { index ->
				val active = index == session.current
				val next = session.close(index)
				if (next == null) {
					tabsVisible = false
					showHome()
				} else if (active && !atHome) {
					tabsVisible = false
					showPage(next)
				}
			},
			newTab = {
				tabsVisible = false
				showHome()
				forceNewTab = true
				searchModel.input.value = ""
				newTabRequest++
			},
		)
	}

	private fun configureSmartBrowser() {
		val web = viewBinding.webView
		webReader = WebChapterReader(viewBinding, { entryPoint.settings.isReaderFullscreenEnabled }, { readerBars }) {
			restore = null
		}
		viewBinding.toolbar.isVisible = false
		session.connect(privateMode, prefs.getString("session", null)) { value ->
			prefs.edit { putString("session", value) }
		}
		onBackPressedDispatcher.addCallback(this) {
			when {
				webReader.mode == WebChapterReader.Mode.COMMENTS -> webReader.resume()
				webReader.mode == WebChapterReader.Mode.READING -> webReader.close()
				atHome -> closeBrowser()
				!resetHistory && resolvingUrl == null && web.canGoBack() -> {
					navigatingBack = true
					pendingLink = null
					history = history.dropLast(1)
					web.goBack()
				}
				history.isNotEmpty() -> {
					restore = history.last()
					history = history.dropLast(1)
					resetHistory = true
					navigate(requireNotNull(restore).url, restoring = true)
				}
				intent.data != null -> closeBrowser()
				else -> showHome()
			}
		}
		viewBinding.browserHome.setContent {
			KurohaTheme {
				BrowserHome(
					model = searchModel,
					search = { router.openSearch(it) },
					details = { router.openDetails(it) },
					review = { pendingLinks.value = it },
					session = session, privateMode = privateMode, isolated = privateProfile != null,
					onExit = ::closeBrowser,
					onPrivate = {
						if (privateMode) closeBrowser()
						else startActivity(Intent(this, BrowserActivity::class.java)
							.putExtra(SMART, true).putExtra(PRIVATE, true))
					},
					open = { url ->
						session.open(url, forceNewTab)
						showPage(url)
					},
					onTabs = { tabsVisible = true },
					newTabRequest = newTabRequest,
				)
				if (atHome && tabsVisible) TabSwitcher()
				pendingLinks.value?.let { links ->
					LinkIntakeDialog(
						reviewLinks = intake::reviewLinks, addTitles = { router.showFavoriteDialog(it) },
						openExisting = { router.openDetails(it) }, close = { pendingLinks.value = null }, initial = links,
					)
				}
			}
		}
		blockAds = prefs.getBoolean("ads", true)
		web.settings.apply {
			if (privateMode) cacheMode = WebSettings.LOAD_NO_CACHE
			allowFileAccess = false
			javaScriptCanOpenWindowsAutomatically = false
			mediaPlaybackRequiresUserGesture = true
			// The chrome client declines new windows. Otherwise WebView redirects the current tab.
			setSupportMultipleWindows(blockAds)
		}
		web.webViewClient = object : BrowserClient(this) {
			override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
				if (atHome || url == "about:blank") return
				if (url != webFallback) webFallback = null
				if (url != readWhenLoaded) readWhenLoaded = null
				clearPage()
				mainFrame.started(url)
				super.onPageStarted(view, url, favicon)
			}

			override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
				if (request.isForMainFrame) {
					val message = when (error.errorCode) {
						ERROR_TIMEOUT -> R.string.tmk_timed_out
						ERROR_CONNECT, ERROR_HOST_LOOKUP -> R.string.tmk_connection
						else -> R.string.page_not_loaded
					}
					mainFrame.record(request.url.toString(), message)
				}
				super.onReceivedError(view, request, error)
			}

			override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
				if (request.isForMainFrame) {
					val message = when (response.statusCode) {
						403 -> R.string.tmk_denied
						404, 410 -> R.string.tmk_missing_page
						429 -> 0
						in 500..599 -> R.string.tmk_server
						else -> R.string.page_not_loaded
					}
					mainFrame.record(request.url.toString(), message)
				}
				super.onReceivedHttpError(view, request, response)
			}

			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
				if (super.shouldOverrideUrlLoading(view, request)) return true
				val uri = request.url
				if (uri.scheme !in listOf("https", "http") ||
					(blockAds && BrowserRules.blocked(uri.host.orEmpty()))) return true
				if (!request.isForMainFrame || !request.hasGesture() || request.method != "GET") return false
				val prior = view.url?.let { BrowserTabs.Position(it, view.scrollY) }
				if (tryDirect(uri.toString())) {
					if (prior != null && prior.url != uri.toString()) history = (history + prior).takeLast(12)
					return true
				}
				pendingLink = prior
				return false
			}

			override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
				if (!blockAds || request.isForMainFrame || !BrowserRules.blocked(request.url.host.orEmpty())) return null
				return WebResourceResponse("text/plain", "utf-8", 204, "No Content",
					emptyMap(), ByteArrayInputStream(ByteArray(0)))
			}

			override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
				if (atHome || url == "about:blank") return
				if (view?.url != url) return
				val old = session.state.value.urls.getOrNull(session.current)
				if (!resetHistory && !isReload && !navigatingBack && old != null && old != url && resolvingUrl == null && returnUrl == null) {
					val prior = pendingLink?.takeIf { it.url == old } ?: BrowserTabs.Position(old, 0)
					if (history.lastOrNull()?.url != old) history = (history + prior).takeLast(12)
					clearPage()
					if (url != null && !loading && !mainFrame.failed) inspect(url)
				}
				pendingLink = null
				navigatingBack = false
				if (resetHistory) {
					view?.clearHistory()
					resetHistory = false
				}
				super.doUpdateVisitedHistory(view, url, isReload)
				// Includes same-document navigation, where onPageFinished may never run.
				if (url != null && resolvingUrl == null && returnUrl == null && BrowserRules.siteLabel(url) != null) {
					session.visit(url)
				}
			}

			override fun onPageFinished(webView: WebView, url: String) {
				if (atHome || url == "about:blank") return
				super.onPageFinished(webView, url)
				if (resolvingUrl != null || returnUrl != null || webView.url != url || BrowserRules.address(url) == null) return
				session.visit(url)
				val fallback = webFallback == url
				val readNow = readWhenLoaded == url
				webFallback = null
				readWhenLoaded = null
				mainFrame.finish(url)?.let { failure ->
					if (failure != 0) Snackbar.make(webView, failure, Snackbar.LENGTH_LONG)
						.setAction(R.string.open_in_browser) { openExternalPage(url) }.show()
					return
				}
				session.record(url)
				session.title(url, webView.title.orEmpty())
				val position = restore
				if (position?.url == url) restorePosition(position) else restore = null
				if (fallback) tryWebReader(url, manual = readNow)
				else if (readNow) inspect(url, manual = true, readNow = true)
				else if (!addressVisible.value) inspect(url)
			}
		}
		viewBinding.browserControls.setContent {
			KurohaTheme {
				val snapshot = session.state.collectAsState().value
				val tabs = snapshot.urls
				when (webReader.mode) {
					WebChapterReader.Mode.READING -> WebReaderHeader(
						pageAddress.value, webReader::close, webReader::showComments,
					)
					WebChapterReader.Mode.COMMENTS -> PageHeader(
						pageAddress.value, pageCaption.value, webReader::resume, true,
					) { openExternalPage(web.url.orEmpty()) }
					WebChapterReader.Mode.OFF -> BrowserHeader(
						url = tabs.getOrNull(snapshot.current).orEmpty(),
						tabCount = tabs.size.coerceAtLeast(1),
						privateMode = privateMode,
						onClose = ::showHome,
						onTabs = { tabsVisible = true },
						onAddress = {
							finishPendingNavigation()
							lookup?.cancel()
							addressVisible.value = true
						},
						title = pageCaption.value,
						onMore = { menuVisible = true },
					)
				}
				if (!atHome && tabsVisible) TabSwitcher()
				if (menuVisible) PageMenu(
					privateMode = privateMode,
					pinned = web.url.orEmpty() in snapshot.favorites,
					loading = loading || resolvingUrl != null,
					forward = web.canGoForward(),
					automatic = prefs.getBoolean("auto", true),
					blocking = blockAds,
					dismiss = { menuVisible = false },
					run = ::command,
				)
				challenge?.let { problem ->
					AlertDialog(
						onDismissRequest = { challenge = null },
						title = { Text(stringResource(R.string.tmk_verify_title)) },
						text = { Text(stringResource(R.string.tmk_verify_text)) },
						confirmButton = { Button(onClick = {
							challenge = null
							verifiedPage = web.url
							verification.launch(problem)
						}) { Text(stringResource(R.string.tmk_verify)) } },
						dismissButton = { TextButton(onClick = { challenge = null }) { Text(stringResource(R.string.cancel)) } },
					)
				}
				if (addressVisible.value) {
					BrowserAddress(
						dismiss = { addressVisible.value = false },
						url = tabs.getOrNull(snapshot.current).orEmpty(),
						recentQueries = if (privateMode) emptyList() else snapshot.queries,
						rememberQuery = session::searched,
						canLookup = searchModel.canLookup.collectAsState().value,
						search = {
							addressVisible.value = false
							session.searched(it)
							router.openSearch(it)
						},
						review = {
							showHome()
							pendingLinks.value = it
						},
						navigate = { target, newTab ->
							addressVisible.value = false
							if (newTab) {
								rememberTab()
								session.visit(target, true)
								showPage(target)
							} else navigate(target)
						},
					)
				}
			}
		}
	}

	private fun restorePosition(position: BrowserTabs.Position, remaining: Int = 8) {
		val web = viewBinding.webView
		web.postDelayed({
			if (restore !== position || web.url != position.url || atHome) return@postDelayed
			web.scrollTo(0, position.scroll)
			if (web.scrollY < position.scroll && remaining > 0) {
				restorePosition(position, remaining - 1)
			} else restore = null
		}, if (remaining == 8) 0L else 150L)
	}

	private fun navigate(target: String, restoring: Boolean = false) {
		if (!allowedPage(target)) return
		if (!restoring) restore = null
		readWhenLoaded = null
		webFallback = null
		if (!resetHistory) {
			val old = viewBinding.webView.url
			if (old != null && old != target && BrowserRules.page(old) != null) {
				history = (history + BrowserTabs.Position(old, viewBinding.webView.scrollY)).takeLast(12)
			}
		}
		clearPage()
		lastAttempt = null
		resolvingUrl = null
		if (restoring || !tryDirect(target)) {
			if (restoring) lastAttempt = target
			session.visit(target)
			viewBinding.webView.loadUrl(target)
		}
	}

	private fun tryDirect(url: String): Boolean {
		if (!prefs.getBoolean("auto", true) || addressVisible.value) return false
		val page = BrowserRules.address(url) ?: return false
		if (!BrowserRules.canOpenDirectly(page) || BrowserRules.detailsCandidate(page)) return false
		lookup?.cancel()
		resolvingUrl = url
		lastAttempt = url
		session.visit(url)
		viewBinding.webView.stopLoading()
		super.onLoadingStateChanged(true)
		lookup = lifecycleScope.launch {
			val result = withTimeoutOrNull(5000L) {
				withContext(Dispatchers.IO) {
					runCatchingCancellable { smartReader.get().resolve(page, automatic = true) }
				}
			}
			if (tabsVisible) snapshotFlow { tabsVisible }.first { !it }
			lifecycle.withResumed {
				if (resolvingUrl != url || isFinishing) return@withResumed
				resolvingUrl = null
				onLoadingStateChanged(false)
				val target = result?.getOrNull()
				if (target == null) {
					if (allowedPage(url)) {
						// lastAttempt prevents repeating the native lookup. Still inspect the loaded
						// chapter images once on a miss, without retrying a blocked source.
						webFallback = url.takeIf { permitsWebReader(result?.exceptionOrNull()) }
						viewBinding.webView.loadUrl(url)
					}
				} else {
					// Delay WebView's requests until the user returns from the reader.
					returnUrl = url
					session.record(url)
					openTarget(target, url)
				}
			}
		}
		return true
	}

	private fun openTarget(target: SmartReader.Target, chapterUrl: String? = null) {
		val builder = ReaderIntent.Builder(this).manga(target.manga).state(target.state)
		if (chapterUrl != null && target.state != null) builder.browserChapter(chapterUrl, target.state.chapterId)
		if (privateMode) builder.incognito()
		router.openReader(builder.build())
	}

	override fun onResume() {
		super.onResume()
		if (!hasViewBinding()) return
		if (smart) {
			webReader.onResume()
			books.refreshProgress()
		}
		returnUrl?.let { url ->
			returnUrl = null
			if (allowedPage(url)) viewBinding.webView.loadUrl(url)
		}
	}

	override fun onLoadingStateChanged(isLoading: Boolean) {
		if (isLoading) {
			lookup?.cancel()
			resolvingUrl = null
		} else if (resolvingUrl != null) return
		loading = isLoading
		super.onLoadingStateChanged(isLoading)
	}

	private fun inspect(url: String, manual: Boolean = false, readNow: Boolean = false) {
		val page = BrowserRules.page(url) ?: return
		if (mainFrame.failed || atHome || webReader.mode != WebChapterReader.Mode.OFF || !allowedPage(url)) return
		val details = BrowserRules.detailsCandidate(page)
		if (!manual && lastAttempt == url && !details) return
		val automatic = !manual && !details
		if (automatic && (BrowserRules.isCommentsLink(page) || !prefs.getBoolean("auto", true))) return
		lastAttempt = url
		lookup?.cancel()
		if (manual) message(R.string.smart_resolving)
		lookup = lifecycleScope.launch {
			val result = runCatchingCancellable {
				withTimeoutOrNull(15_000L) {
					if (!manual && details) delay(220)
					val target = withContext(Dispatchers.IO) { smartReader.get().resolve(page, automatic) }
						?: return@withTimeoutOrNull false
					if (atHome || viewBinding.webView.url != url || mainFrame.failed) return@withTimeoutOrNull false
					if (automatic || readNow) {
						if (tabsVisible) snapshotFlow { tabsVisible }.first { !it }
						if (!addressVisible.value && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) openTarget(target, url.takeUnless { details })
					} else {
						val manga = target.manga
						val cover = if (ToonGodCover.matches(url, manga.publicUrl)) {
							ToonGodCover.find(viewBinding.webView, url)
						} else null
						if (atHome || viewBinding.webView.url != url || mainFrame.failed) return@withTimeoutOrNull false
						val candidate = if (cover == null) manga else manga.copy(coverUrl = cover)
						books.present(url, candidate, repairSaved = !privateMode)
					}
					true
				}
			}
			if (viewBinding.webView.url != url || atHome || isFinishing) return@launch
			if (result.getOrNull() != true) {
				when (val error = result.exceptionOrNull()) {
					is SmartReader.Filtered -> if (manual) message(R.string.smart_unavailable)
					is BrowserBookModel.Ambiguous -> message(R.string.tmk_title_conflict)
					is TooManyRequestExceptions -> rateLimited(url)
					is CloudFlareProtectedException -> {
						if (manual && !privateMode && BrowserRules.page(error.url)?.host == page.host) challenge = error
						else if (manual) message(R.string.captcha_required_message)
					}
					else -> when {
						readNow || (!manual && prefs.getBoolean("auto", true) && !BrowserRules.isCommentsLink(page)) ->
							tryWebReader(url, manual = readNow)
						manual -> message(R.string.smart_unavailable)
					}
				}
			}
		}
	}

	private fun tryWebReader(url: String, manual: Boolean) {
		webReader.tryOpen(url, manual, allowed = {
			!atHome && !mainFrame.failed && !addressVisible.value && !menuVisible && !tabsVisible &&
				!entryPoint.settings.offlineMode && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
				(manual || (prefs.getBoolean("auto", true) && viewBinding.webView.scrollY == 0))
		}, unavailable = { message(R.string.smart_unavailable) })
	}

	private fun message(label: Int) {
		Snackbar.make(viewBinding.webView, label, Snackbar.LENGTH_LONG)
			.setAnchorView(viewBinding.browserActions.takeIf { it.isVisible }).show()
	}

	private fun configureActions() {
		with(viewBinding) {
			browserActions.setContent {
				KurohaTheme {
					books.book.collectAsState().value?.let { book ->
						BookActions(
							saved = book.saved, saving = book.saving, resume = book.resume != null,
							available = if (book.resume != null) true else book.manga.chapters?.isNotEmpty(),
							add = {
								if (book.page == webView.url && book == books.book.value) {
									if (book.saved) router.openDetails(book.manga)
									else books.save(book, { router.showFavoriteDialog(it) }, { category ->
										Snackbar.make(webView, R.string.saved_book, Snackbar.LENGTH_LONG)
											.setAnchorView(browserActions)
											.setAction(R.string.undo) {
												lifecycleScope.launch {
													if (!books.undo(category)) message(R.string.tmk_save_failed)
												}
											}.show()
									}, { message(R.string.tmk_save_failed) })
								}
							},
							read = {
								if (book.page == webView.url && book == books.book.value) {
									val target = book.readerTarget()
									if (target != null) openTarget(target) else inspect(book.page, manual = true)
								}
							},
						)
					}
				}
			}
			if (!privateMode) lifecycleScope.launch {
				repeatOnLifecycle(Lifecycle.State.STARTED) {
					books.book.map { book -> book?.takeIf { it.saved } }
						.distinctUntilChanged { a, b -> a?.page == b?.page && a?.manga?.id == b?.manga?.id }
						.collectLatest { book ->
							if (book != null && ToonGodCover.matches(book.page, book.manga.publicUrl)) {
								val disk = coverLoader.get().diskCache ?: return@collectLatest
								ToonGodCover.cache(webView, book.page, book.manga.id, disk)
							}
						}
				}
			}
			lifecycleScope.launch {
				repeatOnLifecycle(Lifecycle.State.STARTED) {
					snapshotFlow { !imeVisible && !addressVisible.value && !menuVisible && !tabsVisible && webReader.mode == WebChapterReader.Mode.OFF }
						.collectLatest { allowed ->
							books.book.collectLatest { book ->
								browserActions.isVisible = allowed && book != null
								ViewCompat.requestApplyInsets(root)
							}
						}
				}
			}
		}
	}

	override fun onApplyWindowInsets(v: android.view.View, insets: WindowInsetsCompat): WindowInsetsCompat {
		imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
		return super.onApplyWindowInsets(v, insets)
	}

	@Suppress("DEPRECATION")
	private fun command(command: PageCommand) {
		val web = viewBinding.webView
		if (command == PageCommand.RELOAD && (loading || resolvingUrl != null)) {
			webFallback = null
			readWhenLoaded = null
			lookup?.cancel()
			resolvingUrl = null
			web.stopLoading()
			onLoadingStateChanged(false)
			return
		}
		val url = finishPendingNavigation() ?: web.url ?: return
		if (BrowserRules.page(url) == null) return
		if (command == PageCommand.READER && (loading || web.url != url)) {
			readWhenLoaded = url
			return
		}
		when (command) {
			PageCommand.FORWARD -> if (web.canGoForward()) web.goForward()
			PageCommand.RELOAD -> if (allowedPage(url)) { lastAttempt = null; web.reload() }
			PageCommand.PIN -> session.toggleFavorite(url)
			PageCommand.RECENT -> showHome()
			PageCommand.READER -> inspect(url, manual = true, readNow = true)
			PageCommand.IDENTIFY -> inspect(url, manual = true)
			PageCommand.AUTO -> {
				val enabled = !prefs.getBoolean("auto", true)
				prefs.edit { putBoolean("auto", enabled) }
				if (enabled) { lastAttempt = null; inspect(url) }
			}
			PageCommand.ADS -> {
				blockAds = !blockAds
				prefs.edit { putBoolean("ads", blockAds) }
				web.settings.setSupportMultipleWindows(blockAds)
				if (allowedPage(url)) web.reload()
			}
			PageCommand.EXTERNAL -> openExternalPage(url)
			PageCommand.SHARE -> if (!privateMode) {
				val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
				runCatching { startActivity(Intent.createChooser(share, getString(R.string.share))) }
					.onFailure { message(R.string.operation_not_supported) }
			}
			PageCommand.COPY -> if (!privateMode) {
				val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
				clipboard.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.tmk_page_address), url))
			}
			PageCommand.FIND -> if (!web.showFindDialog(null, true)) message(R.string.operation_not_supported)
		}
	}

	override fun retryLimitedPage(url: String) {
		if (!smart) super.retryLimitedPage(url) else if (atHome) showPage(url) else navigate(url)
	}

	private val pageCaption = mutableStateOf("")
	private val pageAddress = mutableStateOf("")

	override fun onTitleChanged(title: CharSequence, subtitle: CharSequence?) {
		pageCaption.value = title.toString()
		pageAddress.value = viewBinding.webView.url ?: subtitle?.toString().orEmpty()
	}

	private fun configurePageHeader() {
		viewBinding.toolbar.isVisible = false
		viewBinding.browserControls.isVisible = true
		viewBinding.browserControls.setContent {
			KurohaTheme {
				PageHeader(pageAddress.value, pageCaption.value, ::closeBrowser, chapterComments) {
					openExternalPage(viewBinding.webView.url.orEmpty())
				}
			}
		}
	}

	override fun onCreate2(savedInstanceState: Bundle?, source: MangaSource, repository: ParserMangaRepository?) {
		setDisplayHomeAsUp(isEnabled = true, showUpAsClose = true)
		if (smart) {
			if (savedInstanceState == null) {
				if (intent.data == null) newTabRequest++
				intent.getStringExtra(PREFILL)?.takeIf { it.length <= 32768 }?.let { searchModel.input.value = it }
				intent.removeExtra(PREFILL)
			}
			configureSmartBrowser()
			configureActions()
			showHome()
		} else {
			configurePageHeader()
			val web = viewBinding.webView
			web.webViewClient = if (chapterComments) {
				blockAds = prefs.getBoolean("ads", true)
				web.settings.allowFileAccess = false
				web.settings.setSupportMultipleWindows(blockAds)
				if (privateMode) web.settings.cacheMode = WebSettings.LOAD_NO_CACHE
				ChapterCommentsClient(this, blockAds)
			} else BrowserClient(this)
		}
		lifecycleScope.launch {
			try {
				proxyProvider.applyWebViewConfig()
			} catch (e: Exception) {
				e.printStackTraceDebug()
				Snackbar.make(viewBinding.webView, e.getDisplayMessage(resources), Snackbar.LENGTH_LONG).show()
			}
			if (smart) {
				val link = intent.dataString?.let(BrowserRules::page)?.toString()
				if (atHome && link != null && savedInstanceState == null) {
					session.open(link)
					showPage(link)
				} else if (atHome && !privateMode && savedInstanceState?.getBoolean("showPage") == true) {
					val url = session.state.value.urls.getOrNull(session.current) ?: return@launch
					showPage(url, restoring = true)
				}
			} else if (savedInstanceState == null || chapterComments) {
				val url = intent?.dataString
				if (url == null || BrowserRules.page(url) == null) {
					finishAfterTransition()
				} else {
					onTitleChanged(
						intent?.getStringExtra(AppRouter.KEY_TITLE) ?: getString(R.string.loading_),
						url,
					)
					if (allowedPage(url)) viewBinding.webView.loadUrl(url)
				}
			}
		}
	}

	override fun onSaveInstanceState(outState: Bundle) {
		if (smart && !privateMode && hasViewBinding()) {
			rememberTab()
			session.checkpoint(!atHome)
			outState.putBoolean("showPage", !atHome)
		}
		super.onSaveInstanceState(outState)
	}

	private fun finishPendingNavigation(): String? {
		// A manual browser action during lookup must still have a real page to act on.
		val url = resolvingUrl ?: return null
		lookup?.cancel()
		resolvingUrl = null
		if (allowedPage(url)) viewBinding.webView.loadUrl(url)
		return url
	}

	private fun closeBrowser() {
		lookup?.cancel()
		viewBinding.webView.stopLoading()
		finishAfterTransition()
	}

	class Contract : ActivityResultContract<InteractiveActionRequiredException, Unit>() {
		override fun createIntent(
			context: Context,
			input: InteractiveActionRequiredException
		): Intent = AppRouter.browserIntent(
			context = context,
			url = input.url,
			source = input.source,
			title = null,
		)

		override fun parseResult(resultCode: Int, intent: Intent?): Unit = Unit
	}

	companion object {

		internal fun permitsWebReader(error: Throwable?) = error !is SmartReader.Filtered &&
			error !is CloudFlareProtectedException && error !is TooManyRequestExceptions

		const val TITLES = "discovery_titles"
		const val PREFILL = "smart_prefill"
		internal const val CHAPTER_COMMENTS = "chapter_comments"
		const val SMART = "smart_browser"
		internal const val PRIVATE = "smart_private"
		const val TAG = "BrowserActivity"
	}
}
