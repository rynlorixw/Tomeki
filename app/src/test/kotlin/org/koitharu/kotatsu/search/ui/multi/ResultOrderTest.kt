package org.koitharu.kotatsu.search.ui.multi

import org.junit.Assert.assertEquals
import org.junit.Test

class ResultOrderTest {
	@Test fun preserveTouchTargetAcrossLateRowsAndResetForNextSearch() {
		val order = ResultOrder<String>()
		val ranked = listOf("History", "B", "A")
		assertEquals(ranked, order.arrange(ranked) { it })
		order.hold(listOf("A"))
		assertEquals(listOf("A", "B"), order.arrange(listOf("B", "A")) { it })
		assertEquals(listOf("A", "B", "History"), order.arrange(ranked) { it })
		order.reset()
		assertEquals(ranked, order.arrange(ranked) { it })
	}
}
