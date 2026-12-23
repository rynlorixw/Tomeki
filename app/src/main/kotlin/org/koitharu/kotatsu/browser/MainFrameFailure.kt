package org.koitharu.kotatsu.browser

/** WebView may deliver the HTTP error before onPageStarted, even on a normal reload. */
internal class MainFrameFailure {
    private var address: String? = null
    private var message = 0
    var failed = false
        private set

    fun record(url: String, messageId: Int) {
        address = url.substringBefore('#')
        message = messageId
        failed = true
    }

    fun started(url: String?) {
        if (address == null || address != url?.substringBefore('#')) {
            address = null
            failed = false
        }
    }

    // A zero message means a dedicated dialog already handles this failure.
    fun finish(url: String): Int? {
        if (!failed) return null
        if (address == null) return 0 // duplicate finish for the failed document
        val samePage = address == url.substringBefore('#')
        address = null
        failed = samePage
        return if (samePage) message else null
    }
}
