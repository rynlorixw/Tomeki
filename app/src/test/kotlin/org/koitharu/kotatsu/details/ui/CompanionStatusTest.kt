package org.koitharu.kotatsu.details.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.backups.data.model.ScrobblingBackup
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

class CompanionStatusTest {
	@Test fun localLegacyStatusAndRemoteValues() {
		fun status(provider: Int) = ScrobblingBackup(provider, 0, 7, 7, "re_reading", 3, null, 0f).toEntity().status
		assertEquals("rereading", status(0))
		assertEquals("re_reading", status(1))
		assertEquals(ScrobblingStatus.RE_READING, "re_reading".readingStatus())
		assertEquals(ScrobblingStatus.RE_READING, status(0).readingStatus())
	}
}
