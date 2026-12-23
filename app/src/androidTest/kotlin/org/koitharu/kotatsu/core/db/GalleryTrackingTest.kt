package org.koitharu.kotatsu.core.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.core.db.entity.MangaEntity
import org.koitharu.kotatsu.tracker.data.TrackEntity

@RunWith(AndroidJUnit4::class)
class GalleryTrackingTest {
	@Test fun scheduledChecksLeaveRoomForSeriesAndKeepManualRefresh() = runBlocking {
		val context = InstrumentationRegistry.getInstrumentation().targetContext
		val db = Room.inMemoryDatabaseBuilder(context, MangaDatabase::class.java).build()
		try {
			val dao = db.getTracksDao()
			for (id in 1L..4L) {
				val gallery = id < 4L
				val url = when (id) {
					1L -> "https://nhentai.net/g/1/"
					2L -> "https://nhentai.net/g/2"
					3L -> "https://nhentai.net/g/3/series"
					else -> "https://example.org/series/4"
				}
				val source = if (gallery) "ny_nhentai_net_all" else "TEST"
				db.getMangaDao().upsert(MangaEntity(
					id, "Book $id", null, "/$id", url, -1f, false, null, "", null, null, null, source,
				))
				dao.upsert(TrackEntity.create(id))
			}
			val batch = dao.findAll(0, 2, 0, 0, skipIndividualGalleries = true)
			assertEquals(listOf(3L, 4L), batch.map { it.track.mangaId })
			assertEquals(4, dao.findAll(0, 10, 0, 0).size)
		} finally {
			db.close()
		}
	}
}
