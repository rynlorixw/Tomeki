package org.koitharu.kotatsu.reader.domain

import org.junit.Assert.*
import org.junit.Test

class PageLoadModeTest {
	@Test fun afterManualVerificationUseReturnedImageAndNeverStartAnotherCheck() {
		assertFalse(PageLoadMode.VERIFIED.skipCache(0))
		assertFalse(PageLoadMode.VERIFIED.mayStartVerification)
	}

	@Test fun refreshSkipsOldCacheButAcceptsNewImageOnVerificationRetry() {
		assertTrue(PageLoadMode.REFRESH.skipCache(0))
		assertTrue(PageLoadMode.REFRESH.mayStartVerification)
		assertFalse(PageLoadMode.REFRESH.skipCache(1))
	}

	@Test fun losingASharedTransferCannotReenableVerification() {
		assertEquals(PageLoadMode.VERIFIED, PageLoadMode.VERIFIED.onTransferCancelled)
		assertEquals(PageLoadMode.DISPLAY, PageLoadMode.REFRESH.onTransferCancelled)
	}

	@Test fun onlyVisiblePagesMayRequestVerification() {
		assertFalse(PageLoadMode.PREFETCH.mayStartVerification)
		assertTrue(PageLoadMode.DISPLAY.mayStartVerification)
		assertFalse(PageLoadMode.DISPLAY.skipCache(0))
	}
}
