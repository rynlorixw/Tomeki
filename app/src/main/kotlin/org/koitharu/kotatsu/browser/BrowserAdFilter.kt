package org.koitharu.kotatsu.browser

import android.content.Context
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.koitharu.kotatsu.core.prefs.AppSettings
import java.io.ByteArrayInputStream

/** Owned by one browser WebView. No JavaScript bridge, tracking or remote rule downloads. */
internal class BrowserAdFilter {
    @Volatile var enabled = false
        private set
    private var script: ScriptHandler? = null

    fun configure(web: WebView, block: Boolean) {
        enabled = block
        web.settings.javaScriptCanOpenWindowsAutomatically = false
        // With multi-window support on, WebChromeClient declines pop-ups instead of
        // WebView silently reusing the current tab, even for a tap-triggered window.
        web.settings.setSupportMultipleWindows(block)
        script?.remove()
        script = null
        if (block && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            script = WebViewCompat.addDocumentStartJavaScript(web, STYLE, setOf("*"))
        }
    }

    fun applyFallback(web: WebView?) {
        if (enabled && script == null) web?.evaluateJavascript(STYLE, null)
    }

    companion object {
        // Keep the previous Smart Browser choice until either switch is changed.
        fun legacyDefault(context: Context): Boolean =
            context.getSharedPreferences("smart_browser", Context.MODE_PRIVATE).getBoolean("ads", true)

        fun isEnabled(context: Context): Boolean =
            PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(AppSettings.KEY_ADBLOCK, legacyDefault(context))

        fun setEnabled(context: Context, value: Boolean) {
            PreferenceManager.getDefaultSharedPreferences(context).edit { putBoolean(AppSettings.KEY_ADBLOCK, value) }
        }

        // A stylesheet also covers ads inserted later by infinite scrolling. Avoid
        // generic banners, modal dialogs, age checks, comment frames and paywalls.
        internal const val STYLE = """
            (() => {
                if (!/^https?:$/.test(location.protocol)) return;
                const install = () => {
                    if (!document.documentElement) return false;
                    if (document.getElementById('tomeki-ad-style')) return true;
                    const style = document.createElement('style');
                    style.id = 'tomeki-ad-style';
                    style.textContent = `
                        ins.adsbygoogle, [data-ad-slot], [data-ad-client], [data-ad-unit],
                        [id^="div-gpt-ad-"], [id^="google_ads_"], iframe[id^="aswift_"],
                        [aria-label="Advertisement" i], iframe[title="Advertisement" i],
                        .advertisement, .advertisements, .ad-container, .ads-container,
                        .ad-wrapper, .ads-wrapper, .ad-slot, .ad-unit, .ad-placement,
                        .ad-banner, .ads-banner, .banner-ad, .banner-ads, .adsbox,
                        .sticky-ad, .sticky-ads, .floating-ad, .floating-ads,
                        .ad-popup, .ads-popup, .popup-ad, .popup-ads, .ad-overlay,
                        .ad-interstitial, .interstitial-ad, .fullscreen-ad, .full-screen-ad,
                        .ad-modal, .ads-modal, .modal-ad, .ads-overlay, .overlay-ad,
                        .ad-backdrop, .ad-cover, .ad-popunder, .popup-ads-container,
                        .chapter-ads, .reading-ads, .reader-ads,
                        #ad-container, #ads-container, #ad-overlay, #ad-popup, #popup-ads,
                        #ads-overlay, #popup-ad, #ads-popup, #ad-modal, #ad-backdrop, #ad-cover,
                        #ad-banner, #sticky-ad, #floating-ad, #advertisement,
                        a[href*="//ads." i][target="_blank"][rel~="sponsored"] {
                            display: none !important;
                            visibility: hidden !important;
                            pointer-events: none !important;
                        }
                        /* An empty fixed wrapper can still intercept every tap. */
                        :is(div,aside):has(> :is(.ad-overlay,.ad-popup,.ads-popup,.ad-modal,
                            iframe[title="Advertisement" i],ins.adsbygoogle,[data-ad-slot]):only-child) {
                            pointer-events: none !important;
                            visibility: hidden !important;
                        }
                        :is(html,body):is(.ad-open,.ad-popup-open,.ad-modal-open,.ad-overlay-open) {
                            overflow-y: auto !important;
                        }`;
                    (document.head || document.documentElement).appendChild(style);
                    return true;
                };
                if (!install()) {
                    const observer = new MutationObserver(() => {
                        if (install()) observer.disconnect();
                    });
                    observer.observe(document, {childList:true});
                }
            })();
        """
    }
}

/** Used only by content pages. Authentication and verification use their own clients. */
internal open class FilteredBrowserClient(
    callback: BrowserCallback,
    private val filter: BrowserAdFilter,
) : BrowserClient(callback) {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (filter.enabled) {
            val uri = request.url
            if (BrowserRules.blockRequest(uri.host.orEmpty(), uri.path.orEmpty(), request.isForMainFrame)) return true
            if (request.isForMainFrame && !request.hasGesture() && !request.isRedirect &&
                BrowserRules.unsolicitedNavigation(view.url, uri.toString())) return true
        }
        return super.shouldOverrideUrlLoading(view, request)
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (!filter.enabled) return null
        val uri = request.url
        if (!BrowserRules.blockRequest(uri.host.orEmpty(), uri.path.orEmpty(), request.isForMainFrame)) return null
        return WebResourceResponse("text/plain", "utf-8", 204, "No Content",
            emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        filter.applyFallback(view)
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        filter.applyFallback(view)
        super.onPageCommitVisible(view, url)
    }

    override fun onPageFinished(webView: WebView, url: String) {
        filter.applyFallback(webView)
        super.onPageFinished(webView, url)
    }
}
