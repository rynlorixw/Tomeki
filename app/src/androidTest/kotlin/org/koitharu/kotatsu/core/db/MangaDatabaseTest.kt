package org.koitharu.kotatsu.core.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MangaDatabaseTest {

	@get:Rule
	val helper: MigrationTestHelper = MigrationTestHelper(
		InstrumentationRegistry.getInstrumentation(),
		MangaDatabase::class.java,
	)

	private val migrations = getDatabaseMigrations(InstrumentationRegistry.getInstrumentation().targetContext)

	@Test
	fun versions() {
		// The registry includes an intentional downgrade edge as well as the upgrade chain.
		val upgrades = migrations.filter { it.endVersion > it.startVersion }
		assertEquals((1 until DATABASE_VERSION).map { it to it + 1 }, upgrades.map { it.startVersion to it.endVersion })
		assertEquals(listOf(24 to 23), migrations.filter { it.endVersion <= it.startVersion }.map {
			it.startVersion to it.endVersion
		})
	}

    @Test
    fun migrateExistingLogs() {
        val name = "test-logs-from-29"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            helper.createDatabase(name, 29).use {
                it.execSQL("INSERT INTO scrobblings(scrobbler,id,manga_id,target_id,status,chapter,comment,rating) " +
                    "VALUES(0,0,11,11,'reading',23,NULL,0.5)")
            }
            helper.runMigrationsAndValidate(name, DATABASE_VERSION, true, *migrations).use { db ->
                db.execSQL("INSERT INTO reading_dates(mangaId,started,finished) VALUES(11,'2026-01-10',NULL)")
                db.query("SELECT chapter,rating,started FROM scrobblings JOIN reading_dates ON manga_id=mangaId").use {
                    check(it.moveToFirst())
                    assertEquals(23, it.getInt(0))
                    assertEquals(0.5f, it.getFloat(1), 0.001f)
                    assertEquals("2026-01-10", it.getString(2))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

	@Test
	fun migrateAll() {
		// The original v1 schema is unavailable in this checkout. Exercise the actual
		// upgrade path on a populated v1 fixture, then validate every table against that export.
		val context = InstrumentationRegistry.getInstrumentation().targetContext
		val name = "test-upgrade-from-one"
		context.deleteDatabase(name)
		try {
			context.openOrCreateDatabase(name, android.content.Context.MODE_PRIVATE, null).use { db ->
				db.execSQL("CREATE TABLE manga (manga_id INTEGER NOT NULL PRIMARY KEY, title TEXT NOT NULL, " +
					"alt_title TEXT, url TEXT NOT NULL, rating REAL NOT NULL, cover_url TEXT NOT NULL, " +
					"large_cover_url TEXT, state TEXT, author TEXT, source TEXT NOT NULL)")
				db.execSQL("CREATE TABLE favourite_categories (category_id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
					"created_at INTEGER NOT NULL, title TEXT NOT NULL)")
				db.execSQL("CREATE TABLE tags (tag_id INTEGER NOT NULL PRIMARY KEY, title TEXT NOT NULL, " +
					"key TEXT NOT NULL, source TEXT NOT NULL)")
				db.execSQL("CREATE TABLE manga_tags (manga_id INTEGER, tag_id INTEGER, PRIMARY KEY(manga_id, tag_id))")
				db.execSQL("CREATE TABLE favourites (manga_id INTEGER, category_id INTEGER, created_at INTEGER, " +
					"PRIMARY KEY(manga_id, category_id))")
				db.execSQL("CREATE TABLE history (manga_id INTEGER PRIMARY KEY, created_at INTEGER, updated_at INTEGER, " +
					"chapter_id INTEGER, page INTEGER)")
				db.execSQL("CREATE TABLE preferences (manga_id INTEGER PRIMARY KEY, mode INTEGER)")
				db.execSQL("INSERT INTO manga (manga_id,title,url,rating,cover_url,source) VALUES(42,'Sample','/42',0,'','TEST')")
				db.execSQL("INSERT INTO favourite_categories VALUES(1, 1, 'Reading')")
				db.execSQL("INSERT INTO favourites VALUES(42, 1, 1)")
				db.execSQL("INSERT INTO history VALUES(42, 1, 1, 12, 7)")
				db.version = 1
			}
			helper.runMigrationsAndValidate(name, DATABASE_VERSION, true, *migrations).use { migrated ->
				migrated.query("SELECT chapter_id, page FROM history JOIN favourites USING(manga_id) " +
					"WHERE manga_id=42 AND category_id=1").use { result ->
					assertEquals(1, result.count)
					check(result.moveToFirst())
					assertEquals(12L, result.getLong(0))
					assertEquals(7, result.getInt(1))
				}
			}
		} finally {
			context.deleteDatabase(name)
		}
	}

	@Test
	fun prePopulate() {
		val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
		helper.createDatabase(TEST_DB, DATABASE_VERSION).use {
			DatabasePrePopulateCallback(resources).onCreate(it)
		}
	}

	private companion object {

		const val TEST_DB = "test-db"
	}
}
