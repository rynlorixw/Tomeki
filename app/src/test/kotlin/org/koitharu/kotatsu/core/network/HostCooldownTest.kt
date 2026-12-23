package org.koitharu.kotatsu.core.network

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class HostCooldownTest {
	@Test fun interpretsDatesRelativeToNow() {
		val now = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
		assertEquals(12_000L, HostCooldown.delayMillis("12", now))
		assertEquals(30_000L, HostCooldown.delayMillis("Thu, 1 Jan 2026 00:00:30 GMT", now))
		assertEquals(1_000L, HostCooldown.delayMillis("Wed, 31 Dec 2025 23:59:00 GMT", now))
		for (bad in listOf(null, "", "-99", "a date")) assertEquals(60_000L, HostCooldown.delayMillis(bad, now))
		assertTrue(HostCooldown.delayMillis("999999999999999999999999", now) + now > now)
	}
	@Test fun neverShortenActiveWaitOrBlockAnotherHost() {
		HostCooldown.record("test.invalid", "180")
		assertTrue(HostCooldown.record("TEST.invalid", "4") > 170_000)
		assertEquals(0L, HostCooldown.remaining("other.invalid"))
	}
}
