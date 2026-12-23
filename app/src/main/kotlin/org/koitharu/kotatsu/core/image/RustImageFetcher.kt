package org.koitharu.kotatsu.core.image

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Response
import okhttp3.internal.closeQuietly
import okio.ForwardingSource
import okio.buffer
import org.koitharu.kotatsu.core.model.MissingMangaSource
import org.koitharu.kotatsu.core.model.unwrap
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.core.parser.ParserMangaRepository
import org.koitharu.kotatsu.core.parser.bundle.ActiveParsers
import org.koitharu.kotatsu.core.parser.rust.KurohaRustBridge
import org.koitharu.kotatsu.core.util.ext.mangaSourceKey
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import javax.inject.Provider
import coil3.Uri as CoilUri

/**
 * Fetches cover/thumbnail images for Rust-backed [ParserMangaSource] entries directly through
 * [ParserMangaRepository.getCoverStream] -> `kuroha-sources` `fetch_image`, preserving BoringSSL
 * TLS impersonation, source headers, referer, and magic-byte validation, while storing results in
 * Coil's disk cache.
 */
class RustImageFetcher(
	private val data: CoilUri,
	private val options: Options,
	private val imageLoader: ImageLoader,
	private val diskCacheKeyLazy: Lazy<String?>,
	private val source: MangaSource,
	private val captchaHandler: CaptchaHandler,
	private val repositoryFactory: Provider<MangaRepository.Factory>,
) : Fetcher {

	override suspend fun fetch(): FetchResult? {
		val diskCacheKey = options.diskCacheKey ?: diskCacheKeyLazy.value
		withContext(Dispatchers.IO) {
			// Keep pre-upgrade URL entries usable until the next explicit cover refresh.
			readFromDiskCache(diskCacheKey)?.let { it to diskCacheKey } ?: if (options.diskCacheKey?.startsWith("cover:") == true) {
				val oldKey = diskCacheKeyLazy.value
				readFromDiskCache(oldKey)?.let { it to oldKey }
			} else null
		}?.let { (snapshot, cachedKey) ->
			return SourceFetchResult(
				source = snapshot.toImageSource(checkNotNull(cachedKey)),
				mimeType = null,
				dataSource = DataSource.DISK,
			)
		}
		// Offline mode still permits disk cache hits above.
		org.koitharu.kotatsu.core.network.OfflineMode.requireOnline()
		if (captchaHandler.isBackgroundPaused(source)) {
			throw java.io.IOException("Cover refresh paused until source verification")
		}
		if (!KurohaRustBridge.isLoaded) {
			return fetchWithNextFetcher()
		}
		val repo = repositoryFactory.get().create(source) as? ParserMangaRepository
			?: return fetchWithNextFetcher()
		val response = repo.getCoverStream(data.toString())
			?: return fetchWithNextFetcher()
		try {
			withContext(Dispatchers.IO) { writeToDiskCache(response, diskCacheKey) }?.let { snapshot ->
				val mimeType = response.body.contentType()?.toString()
				response.close()
				return SourceFetchResult(
					source = snapshot.toImageSource(diskCacheKey!!),
					mimeType = mimeType,
					dataSource = DataSource.NETWORK,
				)
			}
			val forwardingSource = object : ForwardingSource(response.body.source()) {
				override fun close() {
					try {
						super.close()
					} finally {
						response.closeQuietly()
					}
				}
			}.buffer()
			return SourceFetchResult(
				source = ImageSource(forwardingSource, options.fileSystem),
				mimeType = response.body.contentType()?.toString(),
				dataSource = DataSource.NETWORK,
			)
		} catch (e: Throwable) {
			response.closeQuietly()
			throw e
		}
	}

	private suspend fun fetchWithNextFetcher(): FetchResult? {
		val components = imageLoader.components
		val index = components.fetcherFactories.indexOfFirst { it.first is Factory }
		return components.newFetcher(data, options, imageLoader, index + 1)?.first?.fetch()
	}

	private fun readFromDiskCache(key: String?): DiskCache.Snapshot? {
		if (key == null || !options.diskCachePolicy.readEnabled) return null
		return imageLoader.diskCache?.openSnapshot(key)
	}

	private fun writeToDiskCache(response: Response, key: String?): DiskCache.Snapshot? {
		if (key == null || !options.diskCachePolicy.writeEnabled) return null
		response.body.contentType()?.let { type ->
			if (type.type.equals("text", true) || type.subtype.equals("json", true)) return null
		}
		val diskCache = imageLoader.diskCache ?: return null
		val editor = diskCache.openEditor(key) ?: return null
		return try {
			diskCache.fileSystem.write(editor.data) {
				response.body.source().readAll(this)
			}
			editor.commitAndOpenSnapshot()
		} catch (e: Exception) {
			runCatching { editor.abort() }
			throw e
		}
	}

	private fun DiskCache.Snapshot.toImageSource(key: String): ImageSource = ImageSource(
		file = data,
		fileSystem = checkNotNull(imageLoader.diskCache).fileSystem,
		diskCacheKey = key,
		closeable = this,
	)

	class Factory(
		private val captchaHandler: CaptchaHandler,
		private val repositoryFactory: Provider<MangaRepository.Factory>,
	) : Fetcher.Factory<CoilUri> {

		override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
			val scheme = data.scheme
			if (scheme != "http" && scheme != "https") {
				return null
			}
			val unwrapped = options.extras[mangaSourceKey]?.unwrap() ?: return null
			val targetSource: MangaSource = when (unwrapped) {
				is ParserMangaSource -> unwrapped
				is MissingMangaSource -> {
					if (unwrapped.name.startsWith("MIHON_")) return null
					ActiveParsers.findSource(unwrapped.name) ?: unwrapped
				}
				else -> return null
			}
			return RustImageFetcher(
				data = data,
				options = options,
				imageLoader = imageLoader,
				diskCacheKeyLazy = lazy { imageLoader.components.key(data, options) },
				source = targetSource,
				captchaHandler = captchaHandler,
				repositoryFactory = repositoryFactory,
			)
		}
	}
}
