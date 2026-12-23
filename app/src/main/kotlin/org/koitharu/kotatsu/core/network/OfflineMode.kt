package org.koitharu.kotatsu.core.network

import android.content.SharedPreferences
import android.webkit.WebSettings
import androidx.annotation.MainThread
import java.util.WeakHashMap
import okhttp3.Interceptor
import okhttp3.Response
import org.koitharu.kotatsu.core.prefs.AppSettings
import java.io.IOException

/** Shared switch for native parsers, embedded pages and HTTP clients, including workers. */
internal object OfflineMode : Interceptor {
    @Volatile private var settings: AppSettings? = null
    // Parser WebViews are pooled. Keep their settings in sync across both mode changes.
    private val webSettings = WeakHashMap<WebSettings, Unit>()
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == AppSettings.KEY_OFFLINE_MODE) {
            val block = enabled
            for (web in webSettings.keys.toList()) web.blockNetworkLoads = block
        }
    }

    fun bind(value: AppSettings) {
        settings?.unsubscribe(listener)
        settings = value
        value.subscribe(listener)
    }

    @MainThread
    fun configure(web: WebSettings) {
        webSettings[web] = Unit
        web.blockNetworkLoads = enabled
    }

    val enabled: Boolean get() = settings?.offlineMode == true

    fun requireOnline() {
        if (enabled) throw IOException("Offline mode is on")
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        requireOnline()
        return chain.proceed(chain.request())
    }
}
