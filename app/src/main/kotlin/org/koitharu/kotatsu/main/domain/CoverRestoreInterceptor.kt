package org.koitharu.kotatsu.main.domain

import androidx.collection.ArraySet
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler
import org.koitharu.kotatsu.core.util.ext.findCloudFlareException
import coil3.request.SuccessResult
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.core.util.ext.hasGalleryLink
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import org.koitharu.kotatsu.bookmarks.domain.Bookmark
import org.koitharu.kotatsu.bookmarks.domain.BookmarksRepository
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.util.ext.bookmarkKey
import org.koitharu.kotatsu.core.util.ext.mangaKey
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.util.findById
import org.koitharu.kotatsu.parsers.util.ifNullOrEmpty
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import java.util.Collections
import javax.inject.Inject

class CoverRestoreInterceptor @Inject constructor(
	private val dataRepository: MangaDataRepository,
	private val bookmarksRepository: BookmarksRepository,
	private val loaderContext: MangaLoaderContext,
	private val captchaHandler: CaptchaHandler,
	private val repositoryFactory: MangaRepository.Factory,
) : Interceptor {

	private val galleryRequests = Semaphore(2)
	private val blacklist = Collections.synchronizedSet(ArraySet<String>())

	override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
		val request = chain.request
		if (org.koitharu.kotatsu.core.network.OfflineMode.enabled) return chain.proceed()
		val gallery = request.data as? Manga
		if (gallery != null && gallery.hasGalleryLink()) {
			return loadGalleryCover(chain, gallery)
		}
		val result = chain.proceed()
		// Gallery titles are not unique. Resolve broken links by their saved gallery number.
		val saved = request.extras[mangaKey]
		if (result is ErrorResult) {
			if (result.throwable.findCloudFlareException() != null) return result
			val source = saved?.source ?: request.extras[bookmarkKey]?.manga?.source
			if (source != null && captchaHandler.isBackgroundPaused(source)) return result
		}
		if (result is ErrorResult && saved != null && saved.hasGalleryLink()) {
			return if (request.data == saved.coverUrl) loadGalleryCover(chain, saved, result) else result
		}
		if (result is ErrorResult && result.throwable.shouldRestore()) {
			request.extras[bookmarkKey]?.let {
				return if (restoreBookmark(it)) {
					chain.withRequest(request.newBuilder().build()).proceed()
				} else {
					result
				}
			}
			request.extras[mangaKey]?.let {
				return if (restoreManga(it)) {
					chain.withRequest(request.newBuilder().build()).proceed()
				} else {
					result
				}
			}
		}
		return result
	}

	private suspend fun loadGalleryCover(
		chain: Interceptor.Chain,
		manga: Manga,
		failure: ErrorResult? = null,
	): ImageResult {
		val url = galleryRequests.withPermit {
			if (captchaHandler.isBackgroundPaused(manga.source)) return@withPermit null
			runCatchingCancellable { loaderContext.resolveLink(manga.publicUrl)?.coverUrl }
				.onFailure { captchaHandler.recordBackgroundFailure(it) }
				.getOrNull()
		}
		if (url.isNullOrBlank() || url == chain.request.data) return failure ?: chain.proceed()
		val result = chain.withRequest(chain.request.newBuilder().data(url).build()).proceed()
		if (result is SuccessResult) {
			dataRepository.updateCover(manga.copy(coverUrl = url, largeCoverUrl = url))
		}
		return result
	}

	private suspend fun restoreManga(manga: Manga): Boolean {
		val key = manga.publicUrl
		if (!blacklist.add(key)) {
			return false
		}
		val restored = runCatchingCancellable {
			restoreMangaImpl(manga)
		}.onFailure { e ->
			e.printStackTraceDebug()
		}.getOrDefault(false)
		if (restored) {
			blacklist.remove(key)
		}
		return restored
	}

	private suspend fun restoreMangaImpl(manga: Manga): Boolean {
		if (dataRepository.findMangaById(manga.id, withChapters = false) == null || manga.isLocal) {
			return false
		}
		val repo = repositoryFactory.create(manga.source)
		val list = repo.getList(0, SortOrder.RELEVANCE, MangaListFilter(query = manga.title))
		val fixed = list.find { it.id == manga.id }
		if (fixed == null) {
			// Ids come from urls, so a site that moved lists the same manga under another id. Stored is the one to keep.
			val moved = list.singleOrNull { it.title == manga.title } ?: return false
			if (moved.coverUrl.isNullOrEmpty() || moved.coverUrl == manga.coverUrl) {
				return false
			}
			dataRepository.updateCover(manga.copy(coverUrl = moved.coverUrl, largeCoverUrl = moved.largeCoverUrl))
			return true
		}
		return if (fixed != manga) {
			dataRepository.storeManga(fixed, replaceExisting = true)
			fixed.coverUrl != manga.coverUrl
		} else {
			false
		}
	}

	private suspend fun restoreBookmark(bookmark: Bookmark): Boolean {
		val key = bookmark.imageUrl
		if (!blacklist.add(key)) {
			return false
		}
		val restored = runCatchingCancellable {
			restoreBookmarkImpl(bookmark)
		}.onFailure { e ->
			e.printStackTraceDebug()
		}.getOrDefault(false)
		if (restored) {
			blacklist.remove(key)
		}
		return restored
	}

	private suspend fun restoreBookmarkImpl(bookmark: Bookmark): Boolean {
		if (bookmark.manga.isLocal) {
			return false
		}
		val repo = repositoryFactory.create(bookmark.manga.source)
		val chapter = repo.getDetails(bookmark.manga).chapters?.findById(bookmark.chapterId) ?: return false
		val page = repo.getPages(chapter)[bookmark.page]
		val imageUrl = page.preview.ifNullOrEmpty { page.url }
		return if (imageUrl != bookmark.imageUrl) {
			bookmarksRepository.updateBookmark(bookmark, imageUrl)
			true
		} else {
			false
		}
	}

	private fun Throwable.shouldRestore(): Boolean {
		return this is Exception // any Exception but not Error
	}
}
