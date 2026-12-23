package org.koitharu.kotatsu.reader.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.reader.ui.pagesAhead
import org.koitharu.kotatsu.reader.ui.pagesBehind

class ReaderAheadTest {
    private val pages = (0..12).toList()

    @Test fun goingBackPrefetchesNearestFirstWithoutVisibleSpread() {
        assertEquals(listOf(8, 7, 6, 5, 4), pages.pagesBehind(9))
        assertEquals(listOf(1, 0), pages.pagesBehind(2))
        assertTrue(pages.pagesBehind(0).isEmpty())
        assertTrue(pages.pagesBehind(-1).isEmpty())
        assertTrue(pages.pagesBehind(13).isEmpty())
        assertTrue(emptyList<Int>().pagesBehind(0).isEmpty())
    }

    @Test fun nearestFiveAfterVisibleSpread() {
        assertEquals(listOf(2, 3, 4, 5, 6), pages.pagesAhead(1))
    }

    @Test fun includesLastPageEvenInShortChapters() {
        assertEquals(listOf(12), pages.pagesAhead(11))
        assertEquals(listOf(1), listOf(0, 1).pagesAhead(0))
    }

    @Test fun noSpeculationAtEndOrWithoutValidPosition() {
        for (index in listOf(-1, 12, 14)) assertTrue(pages.pagesAhead(index).isEmpty())
        assertTrue(emptyList<Int>().pagesAhead(0).isEmpty())
    }
}
