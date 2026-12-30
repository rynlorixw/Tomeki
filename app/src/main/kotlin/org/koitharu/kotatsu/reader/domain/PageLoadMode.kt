package org.koitharu.kotatsu.reader.domain

/** A manual check has already run before VERIFIED. Its result may now be in the page cache. */
internal enum class PageLoadMode {
	DISPLAY, PREFETCH, REFRESH, VERIFIED;

	val mayStartVerification get() = this == DISPLAY || this == REFRESH
	val onTransferCancelled get() = if (this == REFRESH) DISPLAY else this
	fun skipCache(attempt: Int) = this == REFRESH && attempt == 0
}
