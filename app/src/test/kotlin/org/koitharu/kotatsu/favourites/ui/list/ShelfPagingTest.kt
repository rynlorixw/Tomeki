package org.koitharu.kotatsu.favourites.ui.list

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfPagingTest {
    @Test fun largeLibraryNeedsBoundedGrowth() {
        var limit = 32
        var loaded = 0
        var queries = 0
        while (true) {
            loaded += minOf(limit, 1235)
            queries++
            if (limit >= 1235) break
            val next = nextShelfLimit(limit)
            assertTrue(next > limit && next - limit <= 512)
            limit = next
        }
        assertEquals(7, queries)
        assertEquals(3251, loaded)
    }

    @Test fun limitNeverOverflows() {
        assertEquals(Int.MAX_VALUE, nextShelfLimit(Int.MAX_VALUE - 1))
    }
}
