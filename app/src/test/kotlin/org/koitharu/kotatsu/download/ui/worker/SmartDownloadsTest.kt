package org.koitharu.kotatsu.download.ui.worker

import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koitharu.kotatsu.local.data.output.PageManifest

class SmartDownloadsTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun partial(ids: LongArray = longArrayOf(10, 11, 12, 13)) = PageCheckpoint(tmp.root, 1, 2, ids)

    @Test fun restartOnlyRequestsHolesAndCorruption() {
        val pages = partial()
        assertEquals(listOf(0, 1, 2, 3), pages.restore())
        val image = tmp.newFile().apply { writeText("sample") }
        for (i in listOf(2, 0, 3)) pages.store(i, image) { true }
        assertEquals(listOf(1), partial().restore())
        pages.page(2).writeText("damage")
        assertEquals(listOf(1, 2), pages.restore())
        assertEquals(listOf(1, 2, 3), partial(longArrayOf(10, 11, 12, 99)).restore())
        pages.discard()
        assertEquals(listOf(0, 1, 2, 3), partial().restore())
    }

    @Test fun invalidImageDoesNotCountAsSaved() {
        val pages = partial()
        pages.restore()
        val error = tmp.newFile().apply { writeText("<html>") }
        assertTrue(runCatching { pages.store(0, error) { false } }.exceptionOrNull() is IOException)
        assertEquals(listOf(0, 1, 2, 3), partial().restore())
    }

    @Test fun validZipContainingWrongPayloadDoesNotReplacePreviousArchive() {
        val pages = partial()
        pages.restore()
        pages.store(0, tmp.newFile().apply { writeText("image") }) { true }
        val manifest = PageManifest()
        manifest.expect(0, 1, 1)
        manifest.record(0, 1, 0, pages.crc(0))
        val destination = tmp.newFile().apply { writeText("previous") }
        fun commit(payload: String) {
            val file = tmp.newFile()
            ZipOutputStream(file.outputStream()).use {
                it.putNextEntry(ZipEntry(PageManifest.pageName(0, 1, 0) + ".jpg"))
                it.write(payload.toByteArray())
            }
            manifest.verifyAndCommit(file, destination)
        }
        assertTrue(runCatching { commit("wrong") }.exceptionOrNull() is IOException)
        assertEquals("previous", destination.readText())
        commit("image")
        assertTrue(destination.length() > 5)
    }

    @Test fun etaRequiresNetworkSamplesAndClearsAfterIdleOrReset() {
        var now = 0L
        val rate = TransferRate { now }
        now = 2000L
        rate.record(500_000L)
        assertNull(rate.remainingMillis(2))
        rate.completedPage(500_000L)
        assertEquals(4000L, rate.remainingMillis(2))
        assertNull(rate.remainingMillis(0))
        now += 16_000L
        assertNull(rate.remainingMillis(2))
        rate.reset()
        rate.record(1_000L)
        assertNull(rate.remainingMillis(2))
    }
}
