package org.koitharu.kotatsu.search.domain

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** A CPU-only measurement. It deliberately excludes Room, debounce, covers and rendering. */
@RunWith(AndroidJUnit4::class)
class LibraryScaleTest {
	@Test fun warmTitleMatchingAcrossShelfSizes() {
		for (size in listOf(100, 1000, 5000)) {
			val books = (1..size).map {
				LibraryText("After Hours $it", listOf("Blue-Shift $it"), sequenceOf("Sample Artist", "Action"))
			}
			val samples = LongArray(30)
			repeat(samples.size + 5) { i ->
				val start = SystemClock.elapsedRealtimeNanos()
				val query = LibraryMatch(if (i % 2 == 0) "blue shift $size" else "After Hours $size")
				val count = books.count { query.score(it) != null }
				val elapsed = SystemClock.elapsedRealtimeNanos() - start
				assertEquals(1, count)
				if (i >= 5) samples[i - 5] = elapsed
			}
			samples.sort()
			Log.i("TomekiScale", "size=$size p50us=" + samples[14] / 1000 + " p95us=" + samples[28] / 1000)
		}
	}
}
