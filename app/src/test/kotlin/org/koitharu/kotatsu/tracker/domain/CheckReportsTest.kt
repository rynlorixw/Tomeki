package org.koitharu.kotatsu.tracker.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.tracker.ui.feed.feedGroupKey
import java.time.Instant
import java.time.ZoneId

class CheckReportsTest {
	@Test fun oneChallengePausesOnlyItsOwnSourceAndTheProgressReachesFour() {
		val counts = CheckSummary().add(CheckOutcome.FAILED, 0)
			.add(CheckOutcome.PAUSED, 0).add(CheckOutcome.PAUSED, 0).add(CheckOutcome.CHECKED, 2)
		assertEquals(CheckSummary(checked = 1, failed = 1, paused = 2, chapters = 2), counts)
		assertEquals(4, counts.total)
	}

	@Test fun unknownBaselineDoesNotClearUnreadEvenIfSourceReturnsNoChapters() {
		assertEquals(7, unreadAfterCheck(previous = 7, valid = false, found = 0, available = 0))
		assertEquals(0, unreadAfterCheck(previous = 0, valid = false, found = 5, available = 5))
		assertEquals(8, unreadAfterCheck(previous = 7, valid = true, found = 3, available = 8))
	}

	@Test fun manualSuccessRetiresEarlierDeferredRetry() {
		assertTrue(shouldRetryIssue(true, 200, 0))
		assertTrue(shouldRetryIssue(false, 100, 200))
		assertFalse(shouldRetryIssue(false, 200, 100))
		assertFalse(shouldRetryIssue(false, 0, 0))
	}

	@Test fun newTitleInitializesSilentlyButMissingAnchorAndEmptyResponsesNeedReview() {
		assertFalse(needsBaselineReview(valid = false, hasAnchor = false, empty = false))
		assertTrue(needsBaselineReview(valid = false, hasAnchor = true, empty = false))
		assertTrue(needsBaselineReview(valid = false, hasAnchor = false, empty = true))
		assertFalse(needsBaselineReview(valid = true, hasAnchor = true, empty = false))
	}

	@Test fun groupsByLocalDayAndStableTitleIdAcrossPageBoundaries() {
		val zone = ZoneId.of("Asia/Phnom_Penh")
		val evening = Instant.parse("2026-12-27T16:59:59Z")
		val first = feedGroupKey(1, evening, zone)
		assertEquals(first, feedGroupKey(1, evening.minusSeconds(3600), zone))
		assertNotEquals(first, feedGroupKey(2, evening, zone))
		assertNotEquals(first, feedGroupKey(1, evening.plusSeconds(1), zone))
	}
}
