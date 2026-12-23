package org.koitharu.kotatsu.performance

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import org.koitharu.kotatsu.browser.BookActions
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.core.nav.ReaderIntent
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.favourites.domain.FavouritesRepository
import org.koitharu.kotatsu.favourites.ui.FavouritesActivity
import org.koitharu.kotatsu.list.domain.ListSortOrder
import org.koitharu.kotatsu.local.data.input.LocalMangaParser
import kotlinx.coroutines.flow.first
import org.koitharu.kotatsu.backups.data.BackupRepository
import org.koitharu.kotatsu.backups.data.inspectBackup
import org.koitharu.kotatsu.backups.domain.BackupSection
import org.koitharu.kotatsu.search.domain.MangaSearchRepository
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.io.File
import javax.inject.Inject

/** Only present in the isolated, shell-controlled .benchmark variant. */
@AndroidEntryPoint
class SamplesActivity : ComponentActivity() {
    @Inject lateinit var settings: AppSettings
    @Inject lateinit var favourites: FavouritesRepository

    @Inject lateinit var searches: dagger.Lazy<MangaSearchRepository>
    @Inject lateinit var backups: dagger.Lazy<BackupRepository>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getStringExtra("screen") == "actions") {
            setContent {
                KurohaTheme {
                    Surface {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                            BookActions(false, false, false, true, {}, {})
                            BookActions(true, false, true, true, {}, {})
                            BookActions(false, false, false, false, {}, {})
                        }
                    }
                }
            }
            return
        }
        val prompt = TextView(this).apply { text = "Preparing samples" }
        setContentView(prompt)
        lifecycleScope.launch {
            val root = File(filesDir, "samples")
            val volume = File(root, "Chapter")
            when (val screen = intent.getStringExtra("screen")) {
                "search", "restore" -> {
                    // This activity exists only in the separate benchmark app. Never accept an archive or ID from an intent.
                    val archive = File(cacheDir, "sample-library.zip")
                    val repo = searches.get()
                    val index = withContext(Dispatchers.Default) { repo.observeIndex().first() }
                    val samples = index.books.values.filter { it.title.startsWith("Sample ") }.map { it.id }.toSet()
                    check(samples.isNotEmpty())
                    if (screen == "restore") withContext(Dispatchers.IO) {
                        ZipOutputStream(archive.outputStream().buffered()).use {
                            backups.get().exportLibrary(it, samples, emptySet())
                        }
                    }
                    prompt.text = "Run sample"
                    prompt.setOnClickListener {
                        prompt.isEnabled = false
                        lifecycleScope.launch {
                            if (screen == "search") withContext(Dispatchers.Default) {
                                check(repo.suggestions(index, "Sample 42").first().title == "Sample 42")
                            } else withContext(Dispatchers.IO) {
                                val selected = setOf(BackupSection.CATEGORIES, BackupSection.FAVOURITES)
                                val preview = inspectBackup(archive)
                                preview.requireSelection(selected)
                                check(preview.counts[BackupSection.FAVOURITES] == samples.size)
                                ZipInputStream(archive.inputStream().buffered()).use {
                                    check(backups.get().restoreBackup(it, selected, null).isAllSuccess)
                                }
                                val restored = repo.observeIndex().first()
                                check(restored.books.keys == index.books.keys)
                                check(restored.sections.mapValues { it.value.toSet() } ==
                                    index.sections.mapValues { it.value.toSet() })
                            }
                            prompt.text = "Sample verified"
                        }
                    }
                    return@launch
                }
                "library" -> startActivity(Intent(this@SamplesActivity, FavouritesActivity::class.java))
                "reader" -> {
                    val manga = LocalMangaParser(volume).getManga(true).manga
                    startActivity(ReaderIntent.Builder(this@SamplesActivity).manga(manga).incognito().build().intent)
                }
                else -> {
                    withContext(Dispatchers.IO) {
                        settings.isOnboardingCompleted = true
                        val marker = File(root, "ready")
                        if (!marker.exists()) {
                            volume.mkdirs()
                            val pages = (1..32).map { index ->
                                val page = File(volume, "page-$index.jpg")
                                drawPage(page, index, 960, 1440)
                                File(root, "cover-$index.jpg").also { drawPage(it, index, 320, 460) }
                            }
                            val category = favourites.createCategory("Samples", ListSortOrder.NEWEST, false, true)
                            val titles = (1..1235).map { index ->
                                val dir = File(root, "Sample $index").apply { mkdirs() }
                                pages[index % pages.size].copyTo(File(dir, "cover.jpg"), overwrite = true)
                                LocalMangaParser(dir).getManga(false).manga
                            }
                            favourites.addToCategory(category.id, titles)
                            marker.createNewFile()
                        }
                    }
                    prompt.text = "Samples ready"
                    return@launch
                }
            }
            finish()
        }
    }

    private fun drawPage(file: File, index: Int, width: Int, height: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.HSVToColor(floatArrayOf((index * 53 % 360).toFloat(), .56f, .48f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = width / 5f }
        canvas.drawText(index.toString(), width * .2f, height * .58f, paint)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        bitmap.recycle()
    }
}
