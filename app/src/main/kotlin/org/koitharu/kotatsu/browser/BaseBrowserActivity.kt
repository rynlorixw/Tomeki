package org.koitharu.kotatsu.browser

import android.os.Bundle
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import org.koitharu.kotatsu.core.network.HostCooldown
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import org.koitharu.kotatsu.R
import kotlinx.coroutines.delay
import android.view.View
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.core.model.MangaSource
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.network.CommonHeaders
import org.koitharu.kotatsu.core.network.proxy.ProxyProvider
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.parser.ParserMangaRepository
import org.koitharu.kotatsu.core.ui.BaseActivity
import org.koitharu.kotatsu.core.util.ext.configureForParser
import org.koitharu.kotatsu.core.util.ext.consumeAll
import org.koitharu.kotatsu.databinding.ActivityBrowserBinding
import org.koitharu.kotatsu.parsers.util.nullIfEmpty
import javax.inject.Inject

@AndroidEntryPoint
abstract class BaseBrowserActivity : BaseActivity<ActivityBrowserBinding>(), BrowserCallback {

	@Inject
	lateinit var proxyProvider: ProxyProvider

	@Inject
	lateinit var mangaRepositoryFactory: dagger.Lazy<MangaRepository.Factory>

	private lateinit var onBackPressedCallback: WebViewBackPressedCallback

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		if (!setContentViewWebViewSafe { ActivityBrowserBinding.inflate(layoutInflater) }) {
			return
		}
		prepareBrowser()
		viewBinding.browserMessages.setContent {
			KurohaTheme {
				limitedPage?.let { page ->
					val host = BrowserRules.page(page)?.host ?: return@let
					var remaining by remember(page) { mutableStateOf(HostCooldown.remaining(host)) }
					LaunchedEffect(page) {
						while (remaining > 0L) {
							delay(minOf(remaining, 1000L))
							remaining = HostCooldown.remaining(host)
						}
					}
					AlertDialog(
						onDismissRequest = { limitedPage = null },
						title = { Text(stringResource(R.string.tmk_cooldown)) },
						text = {
							androidx.compose.foundation.layout.Column {
								Text(host, style = MaterialTheme.typography.labelLarge)
								Text(if (remaining > 0) stringResource(R.string.tmk_wait, (remaining - 1) / 1000 + 1)
									else stringResource(R.string.tmk_ready))
								TextButton(onClick = { openExternalPage(page) }) { Text(stringResource(R.string.open_in_browser)) }
							}
						},
						confirmButton = {
							Button(enabled = remaining == 0L, onClick = {
								limitedPage = null
								retryLimitedPage(page)
							}) { Text(stringResource(R.string.try_again)) }
						},
						dismissButton = { TextButton(onClick = { limitedPage = null }) { Text(stringResource(R.string.close)) } },
					)
				}
				externalConfirm?.let { url ->
					AlertDialog(
						onDismissRequest = { externalConfirm = null },
						title = { Text(stringResource(R.string.open_in_browser)) },
						text = { Text(stringResource(R.string.tmk_private_external)) },
						confirmButton = { Button(onClick = {
							externalConfirm = null
							sendPage(url)
						}) { Text(stringResource(R.string.open_in_browser)) } },
						dismissButton = { TextButton(onClick = { externalConfirm = null }) { Text(stringResource(R.string.cancel)) } },
					)
				}
			}
		}
		viewBinding.webView.webChromeClient = ProgressChromeClient(viewBinding.progressBar)
		onBackPressedCallback = WebViewBackPressedCallback(viewBinding.webView)
		onBackPressedDispatcher.addCallback(onBackPressedCallback)

		val mangaSource = MangaSource(intent?.getStringExtra(AppRouter.KEY_SOURCE))
		val repository = if (intent.hasExtra(AppRouter.KEY_SOURCE)) {
			mangaRepositoryFactory.get().create(mangaSource) as? ParserMangaRepository
		} else null
		val userAgent = intent?.getStringExtra(AppRouter.KEY_USER_AGENT)?.nullIfEmpty()
			?: repository?.getRequestHeaders()?.get(CommonHeaders.USER_AGENT)
		viewBinding.webView.configureForParser(userAgent)

		onCreate2(savedInstanceState, mangaSource, repository)
	}

	private var limitedPage by mutableStateOf<String?>(null)
	private var externalConfirm by mutableStateOf<String?>(null)

	internal open fun rateLimited(url: String) {
		limitedPage = url
	}

	protected open fun retryLimitedPage(url: String) {
		if (allowedPage(url)) viewBinding.webView.loadUrl(url)
	}

	protected fun allowedPage(value: String): Boolean {
		if (entryPoint.settings.offlineMode) {
			android.widget.Toast.makeText(this, org.koitharu.kotatsu.R.string.tmk_offline_unavailable, android.widget.Toast.LENGTH_SHORT).show()
			return false
		}
		val url = BrowserRules.page(value) ?: return false
		if (HostCooldown.remaining(url.host) == 0L) return true
		rateLimited(url.toString())
		return false
	}

	protected fun openExternalPage(value: String) {
		val url = BrowserRules.page(value)?.toString() ?: return
		if (intent.getBooleanExtra(BrowserActivity.PRIVATE, false)) externalConfirm = url else sendPage(url)
	}

	private fun sendPage(url: String) {
		if (!router.openExternalBrowser(url, getString(R.string.open_in_browser))) {
			android.widget.Toast.makeText(this, R.string.operation_not_supported, android.widget.Toast.LENGTH_SHORT).show()
		}
	}

	protected open fun prepareBrowser() = Unit

	protected abstract fun onCreate2(
		savedInstanceState: Bundle?,
		source: MangaSource,
		repository: ParserMangaRepository?
	)

	override fun onApplyWindowInsets(
		v: View,
		insets: WindowInsetsCompat
	): WindowInsetsCompat {
		if (!hasViewBinding()) return insets
		val type = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
		val barsInsets = insets.getInsets(type)
		viewBinding.browserHome.updatePadding(
			left = barsInsets.left, right = barsInsets.right, bottom = barsInsets.bottom,
		)
		viewBinding.browserActions.updatePadding(left = barsInsets.left, right = barsInsets.right, bottom = barsInsets.bottom)
		viewBinding.webView.updatePadding(
			left = barsInsets.left,
			right = barsInsets.right,
			bottom = if (viewBinding.browserActions.isVisible) 0 else barsInsets.bottom,
		)
		viewBinding.appbar.updatePadding(
			left = barsInsets.left,
			right = barsInsets.right,
			top = barsInsets.top,
		)
		return insets.consumeAll(type)
	}

	override fun onPause() {
		if (hasViewBinding()) viewBinding.webView.onPause()
		super.onPause()
	}

	override fun onResume() {
		super.onResume()
		if (hasViewBinding()) viewBinding.webView.onResume()
	}

	override fun onDestroy() {
		super.onDestroy()
		if (hasViewBinding()) {
			viewBinding.webView.stopLoading()
			viewBinding.webView.destroy()
		}
	}

	override fun onLoadingStateChanged(isLoading: Boolean) {
		viewBinding.progressBar.isVisible = isLoading
	}

	override fun onTitleChanged(title: CharSequence, subtitle: CharSequence?) {
		this.title = title
		supportActionBar?.subtitle = subtitle
	}

	override fun onHistoryChanged() {
		onBackPressedCallback.onHistoryChanged()
	}
}
