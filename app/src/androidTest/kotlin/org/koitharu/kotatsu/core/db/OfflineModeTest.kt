package org.koitharu.kotatsu.core.db

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koitharu.kotatsu.core.network.OfflineMode
import org.koitharu.kotatsu.core.parser.rust.KurohaRustBridge
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.local.data.input.LocalMangaParser
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class OfflineModeTest {
    @Test fun localPagesRemainAvailableWhileNewRequestsAreBlocked() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = AppSettings(context)
        val previous = settings.offlineMode
        val file = File.createTempFile("offline-test", ".cbz", context.cacheDir)
        OfflineMode.bind(settings)
        try {
            settings.offlineMode = true
            assertTrue(AppSettings(context).offlineMode)
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            ZipOutputStream(file.outputStream()).use { zip ->
                for (page in 1..2) {
                    zip.putNextEntry(ZipEntry("01/$page.png"))
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip))
                    zip.closeEntry()
                }
            }
            bitmap.recycle()
            val parser = LocalMangaParser(file)
            val chapter = parser.getManga(true).manga.chapters.orEmpty().single()
            assertEquals(2, parser.getPages(chapter).size)
            val client = OkHttpClient.Builder().addInterceptor(OfflineMode)
                .addInterceptor { error("Request got past the offline check") }.build()
            val request = Request.Builder().url("https://example.invalid/").build()
            assertTrue(runCatching { client.newCall(request).execute().close() }.exceptionOrNull() is IOException)
            assertTrue(runCatching {
                KurohaRustBridge.popular(chapter.source, "test", 1, Headers.EMPTY)
            }.exceptionOrNull() is IOException)
            settings.offlineMode = false
            OfflineMode.requireOnline()
        } finally {
            settings.offlineMode = previous
            file.delete()
        }
    }
}
