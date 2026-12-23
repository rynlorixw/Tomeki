package org.koitharu.kotatsu.core.db

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.core.db.entity.toManga
import org.koitharu.kotatsu.core.util.ext.mangaKey
import org.koitharu.kotatsu.core.util.ext.mangaSourceKey
import org.koitharu.kotatsu.core.util.ext.thumbnailRequest

@RunWith(AndroidJUnit4::class)
class ThumbnailRequestTest {
	private val context = InstrumentationRegistry.getInstrumentation().targetContext
	private val book = MangaEntity(
		42L, "Book", null, "/42", "https://example.org/42", -1f, false, null,
		"https://example.org/42.jpg", null, null, null, "TEST",
	).toManga(emptySet(), null)

	@Test fun sharedThumbnailKeepsSourceAndRecoveryMetadata() {
		val request = thumbnailRequest(context, book, book.coverUrl)
		assertEquals("cover:42", request.diskCacheKey)
		assertSame(book, request.extras[mangaKey])
		assertEquals(book.source, request.extras[mangaSourceKey])
		assertNull(thumbnailRequest(context, book, "https://example.org/custom.jpg").diskCacheKey)
	}
}
