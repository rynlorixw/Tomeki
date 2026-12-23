package org.koitharu.kotatsu.favourites.ui.tools

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import java.io.ByteArrayOutputStream
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class EmbeddedCoverTest {
    private fun entry(cover: String) = LibraryEntry(
        MangaEntity(
            id = 1L, title = "Example", altTitles = null, url = "/book", publicUrl = "https://example.org/book",
            rating = -1f, isNsfw = false, contentRating = null, coverUrl = cover, largeCoverUrl = null,
            state = null, authors = null, source = "example",
        ), emptySet(), emptySet(),
    )

    @Suppress("DEPRECATION")
    @Test fun savedImagesSkipNetworkChecksAndMalformedImagesAreFlagged() = runBlocking {
        val checker = LinkChecker()
        val bitmap = Bitmap.createBitmap(32, 48, Bitmap.Config.ARGB_8888)
        for ((type, format) in listOf("webp" to Bitmap.CompressFormat.WEBP, "png" to Bitmap.CompressFormat.PNG)) {
            val stream = ByteArrayOutputStream()
            assertTrue(bitmap.compress(format, 90, stream))
            val url = "data:image/$type;base64," + Base64.getEncoder().encodeToString(stream.toByteArray())
            val book = entry(url)
            assertFalse(book.missingCover)
            assertEquals("Embedded cover", book.displayValue(Field.COVER))
            assertEquals(Verdict.LOCAL, checker.check(book, Field.COVER))
        }
        bitmap.recycle()
        val invalid = entry("data:image/webp;base64,SGVsbG8=")
        assertTrue(invalid.missingCover)
        assertEquals(Verdict.INVALID, checker.check(invalid, Field.COVER))
    }
}
