package org.koitharu.kotatsu.sync.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveSignInMessageTest {
    @Test fun registrationErrorsIdentifyTheBuildWithoutEchoingAccountInformation() {
        for (status in listOf(10, 28444, 8)) {
            val detail = if (status == 8) "UNREGISTERED_ON_API_CONSOLE" else null
            val text = driveSignInMessage("example.debug", status, "$detail private_info")
            assertTrue(text.contains("example.debug"))
            assertTrue(text.contains("SHA-1"))
            assertTrue(text.contains(status.toString()))
            assertFalse(text.contains("private_info"))
        }
    }

    @Test fun emptyResultDoesNotClaimRegistrationIsBroken() {
        assertTrue(driveSignInMessage("example", null, null).contains("did not finish"))
        assertTrue(driveSignInMessage("example", 16, null).contains("did not finish"))
    }

    @Test fun networkFailureDoesNotSuggestChangingCredentials() {
        val text = driveSignInMessage("example", 7, null)
        assertTrue(text.contains("connection"))
        assertFalse(text.contains("OAuth"))
    }
}
