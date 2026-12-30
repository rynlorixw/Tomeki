package org.koitharu.kotatsu.sync.domain

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.koitharu.kotatsu.sync.data.periodicSyncEnabled

class SyncYomiPolicyTest {
	@Test fun eitherProviderKeepsBackgroundSyncActive() {
		assertTrue(periodicSyncEnabled(drive = false, syncYomi = true, minutes = 360))
		assertTrue(periodicSyncEnabled(drive = true, syncYomi = true, minutes = 360))
		assertTrue(periodicSyncEnabled(drive = true, syncYomi = false, minutes = 360))
		assertFalse(periodicSyncEnabled(drive = false, syncYomi = false, minutes = 360))
		assertFalse(periodicSyncEnabled(drive = true, syncYomi = true, minutes = 0))
		assertFalse(periodicSyncEnabled(drive = false, syncYomi = true, minutes = -1))
	}

	@Test fun onlyMissingCapabilitiesPermitLegacyReplacement() {
		assertTrue(supportsYomiMerge(200))
		for (status in listOf(404, 405)) assertFalse(supportsYomiMerge(status))
		for (status in listOf(401, 403)) {
			assertThrows(IllegalStateException::class.java) { supportsYomiMerge(status) }
		}
		for (status in listOf(408, 429, 500, 503)) {
			assertThrows(IOException::class.java) { supportsYomiMerge(status) }
		}
	}

	@Test fun incompleteBackupsCannotReplaceServerContent() {
		assertTrue(canReplaceYomiSnapshot(0, 0, 0))
		assertFalse(canReplaceYomiSnapshot(1, 0, 0))
		assertFalse(canReplaceYomiSnapshot(0, 1, 0))
		assertFalse(canReplaceYomiSnapshot(0, 0, 1))
	}
}
