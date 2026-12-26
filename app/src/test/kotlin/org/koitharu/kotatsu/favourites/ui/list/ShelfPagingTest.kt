package org.koitharu.kotatsu.favourites.ui.list

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.favourites.domain.shelfStatusTabs
import org.koitharu.kotatsu.list.domain.ListFilterOption
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingStatus

class ShelfPagingTest {
    @Test fun virtualTrackingShelfCannotPinOrRemoveMemberships() {
        assertEquals(false, canEditShelfMembership(-4L))
        assertTrue(canEditShelfMembership(0L))
        assertTrue(canEditShelfMembership(1L))
    }

    @Test fun eachStatusHasOnePageAndDownloadsStayAccessible() {
        assertEquals(ListFilterOption.All, shelfStatusTabs.first())
        assertEquals(ListFilterOption.TrackingStatus(ScrobblingStatus.READING), shelfStatusTabs[1])
        assertEquals(ListFilterOption.Downloaded, shelfStatusTabs.last())
        val statuses = shelfStatusTabs.filterIsInstance<ListFilterOption.TrackingStatus>().map { it.status }
        assertEquals(ScrobblingStatus.entries.toSet(), statuses.toSet())
        assertEquals(statuses.size + 2, shelfStatusTabs.distinct().size)
        assertEquals(shelfStatusTabs.size, shelfStatusTabs.distinct().size)
    }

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
