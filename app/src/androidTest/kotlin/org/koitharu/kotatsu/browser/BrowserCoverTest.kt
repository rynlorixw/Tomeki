package org.koitharu.kotatsu.browser

import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import coil3.disk.DiskCache
import coil3.disk.directory
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.koitharu.kotatsu.SampleData
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.db.entity.toEntity
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.util.ext.mangaCoverDiskCacheKey
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.inject.Inject

@HiltAndroidTest
class BrowserCoverTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var db: MangaDatabase
    @Inject lateinit var favorites: FavouritesRepository
    @Inject lateinit var reader: SmartReader
    @Inject lateinit var data: MangaDataRepository
    private val page = "https://www.toongod.org/webtoon/synthetic/"
    private val cover = "https://www.toongod.org/uploads/synthetic.png"

    @Before fun prepare() = hilt.inject()

    @Test fun categoryPickerAndRevisitKeepOriginalIdentity() = runBlocking<Unit> {
        val tab = BrowserBookModel(db, favorites, reader)
        val manga = SampleData.mangaDetails.copy(id = -734237L, publicUrl = page, coverUrl = "", largeCoverUrl = null)
        val category = favorites.createCategory("Cover test", SampleData.favouriteCategory.order, false, true)
        try {
            db.getMangaDao().upsert(manga.toEntity())
            data.updateChapters(manga)
            tab.present(page, manga.copy(coverUrl = cover))
            val chosen = requireNotNull(tab.book.value).manga
            assertEquals(cover, chosen.coverUrl)
            favorites.addToCategory(category.id, listOf(chosen))
            assertEquals(cover, db.getMangaDao().find(manga.id)?.manga?.coverUrl)
            tab.clear()
            db.getMangaDao().updateCover(manga.id, "", null)
            tab.present(page, manga.copy(coverUrl = cover))
            withTimeout(5000) {
                while (db.getMangaDao().find(manga.id)?.manga?.coverUrl != cover) delay(20)
            }
            db.getMangaDao().fillMissingBrowserCover(manga.id, page, "other", null)
            assertEquals(cover, db.getMangaDao().find(manga.id)?.manga?.coverUrl)
            assertEquals(category.id, db.getFavouritesDao().findAllRaw(manga.id).single().categoryId)
        } finally {
            tab.viewModelScope.cancel()
        }
    }

    @Test fun renderedCoverSeedsCacheWithoutLiveNetwork() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = context.cacheDir.resolve("test-cover-" + UUID.randomUUID())
        val disk = DiskCache.Builder().directory(directory).build()
        val png = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff263948.toInt()) }
                .compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        val ready = CompletableDeferred<Unit>()
        val web = withContext(Dispatchers.Main) {
            WebView(context).apply {
                settings.javaScriptEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val html = """<img src="/unrelated.png"><div class="summary_image"><img src="/uploads/synthetic.png"></div>"""
                        return if (request.url.toString() == page) WebResourceResponse("text/html", "utf-8", html.byteInputStream())
                        else WebResourceResponse("image/png", null, png.inputStream())
                    }
                    override fun onPageFinished(view: WebView, url: String) { ready.complete(Unit) }
                }
                loadUrl(page)
            }
        }
        try {
            withTimeout(15000) { ready.await() }
            withContext(Dispatchers.Main) {
                assertNull(ToonGodCover.find(web, page + "another/"))
                assertEquals(cover, ToonGodCover.find(web, page))
                ToonGodCover.cache(web, page, 71, disk)
            }
            assertNotNull(disk.openSnapshot(mangaCoverDiskCacheKey(71))?.use { it.data })
        } finally {
            withContext(Dispatchers.Main) { web.destroy() }
            disk.shutdown()
            directory.deleteRecursively()
        }
    }
}
