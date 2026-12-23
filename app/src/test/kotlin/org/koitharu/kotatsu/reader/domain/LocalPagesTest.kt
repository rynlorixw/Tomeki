package org.koitharu.kotatsu.reader.domain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertSame
import org.junit.Test
import org.koitharu.kotatsu.core.model.TestMangaSource
import org.koitharu.kotatsu.parsers.model.MangaPage

class LocalPagesTest {
    private fun page(index: Int) = MangaPage(
        index.toLong(), "zip:///archive.cbz#00000000_0001" + index.toString().padStart(4, '0') + ".webp",
        null, TestMangaSource,
    )

    @Test fun downloadedPagesStayOfflineEvenWithGaps() = runBlocking {
        for (pages in listOf(List(33, ::page), listOf(page(0), page(2)), emptyList())) {
            assertSame(pages, selectChapterPages(true, { pages }, { error("network request") }))
        }
    }

    @Test fun damagedArchiveDoesNotUseData() = runBlocking {
        val failure = java.io.IOException("broken archive")
        val result = runCatching { selectChapterPages(true, { throw failure }, { error("network request") }) }
        assertSame(failure, result.exceptionOrNull())
    }

    @Test fun onlineSkipsLocalCopy() = runBlocking {
        val remote = listOf(page(0).copy(url = "https://example.org/0"))
        assertSame(remote, selectChapterPages(false, { error("archive opened") }, { remote }))
    }
}
