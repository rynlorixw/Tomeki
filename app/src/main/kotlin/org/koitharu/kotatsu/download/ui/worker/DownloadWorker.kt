package org.koitharu.kotatsu.download.ui.worker

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import org.koitharu.kotatsu.core.util.ext.awaitWorkInfoById
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import dagger.Reusable
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.internal.closeQuietly
import okio.IOException
import org.koitharu.kotatsu.core.network.HostCooldown
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import okio.ForwardingSource
import okio.Buffer
import okio.buffer
import okio.sink
import okio.use
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.image.BitmapDecoderCompat
import org.koitharu.kotatsu.core.model.ids
import org.koitharu.kotatsu.core.model.isLocal
import org.koitharu.kotatsu.core.network.MangaHttpClient
import org.koitharu.kotatsu.core.network.imageproxy.ImageProxyInterceptor
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.parser.MangaRepository
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.MimeTypes
import org.koitharu.kotatsu.core.util.Throttler
import org.koitharu.kotatsu.core.util.ext.MimeType
import org.koitharu.kotatsu.core.util.ext.awaitSuccessfulWorkInfosByTag
import org.koitharu.kotatsu.core.util.ext.awaitUpdateWork
import org.koitharu.kotatsu.core.util.ext.awaitWorkInfosByTag
import org.koitharu.kotatsu.core.util.ext.deleteAwait
import org.koitharu.kotatsu.core.util.ext.deleteWork
import org.koitharu.kotatsu.core.util.ext.deleteWorks
import org.koitharu.kotatsu.core.util.ext.ensureSuccess
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage
import org.koitharu.kotatsu.core.util.ext.getWorkInputData
import org.koitharu.kotatsu.core.util.ext.getWorkSpec
import org.koitharu.kotatsu.core.util.ext.openSource
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.toFileOrNull
import org.koitharu.kotatsu.core.util.ext.toMimeType
import org.koitharu.kotatsu.core.util.ext.toMimeTypeOrNull
import org.koitharu.kotatsu.core.util.ext.withTicker
import org.koitharu.kotatsu.core.util.ext.writeAllCancellable
import org.koitharu.kotatsu.core.util.progress.RealtimeEtaEstimator
import org.koitharu.kotatsu.download.domain.DownloadProgress
import org.koitharu.kotatsu.download.domain.DownloadState
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.local.data.LocalStorageCache
import org.koitharu.kotatsu.local.data.LocalStorageChanges
import org.koitharu.kotatsu.local.data.PageCache
import org.koitharu.kotatsu.local.data.TempFileFilter
import org.koitharu.kotatsu.local.data.input.LocalMangaParser
import org.koitharu.kotatsu.local.data.output.LocalMangaOutput
import org.koitharu.kotatsu.local.domain.MangaLock
import org.koitharu.kotatsu.local.domain.model.LocalManga
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.util.ifNullOrEmpty
import org.koitharu.kotatsu.parsers.util.mapToSet
import org.koitharu.kotatsu.parsers.util.requireBody
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.reader.domain.PageLoader
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

@HiltWorker
class DownloadWorker @AssistedInject constructor(
	@Assisted appContext: Context,
	@Assisted params: WorkerParameters,
	@MangaHttpClient private val okHttp: OkHttpClient,
	@PageCache private val cache: LocalStorageCache,
	private val localMangaRepository: LocalMangaRepository,
	private val mangaLock: MangaLock,
	private val mangaDataRepository: MangaDataRepository,
	private val mangaRepositoryFactory: MangaRepository.Factory,
	private val settings: AppSettings,
	@LocalStorageChanges private val localStorageChanges: MutableSharedFlow<LocalManga?>,
	private val slowdownDispatcher: DownloadSlowdownDispatcher,
	private val imageProxyInterceptor: ImageProxyInterceptor,
	notificationFactoryFactory: DownloadNotificationFactory.Factory,
) : CoroutineWorker(appContext, params) {

	private val task = DownloadTask(params.inputData)
	private val notificationFactory = notificationFactoryFactory.create(uuid = params.id, isSilent = task.isSilent)
	private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

	@Volatile
	private var lastPublishedState: DownloadState? = null
	private val currentState: DownloadState
		get() = checkNotNull(lastPublishedState)

	private val ticket = titleQueue.Ticket(task.priority)
	private val speed = TransferRate { android.os.SystemClock.elapsedRealtime() }
	private val etaEstimator = RealtimeEtaEstimator()
	private val notificationThrottler = Throttler(400)

	override suspend fun doWork(): Result {
		if (settings.offlineMode) return Result.retry()
		setForeground(getForegroundInfo())
		val manga = mangaDataRepository.findMangaById(task.mangaId, withChapters = true) ?: return Result.failure()
		checkpointGate.withLock { liveTickets[id] = ticket }
		return try {
			publishState(
				DownloadState(
					manga = manga,
					isIndeterminate = true,
					priority = task.priority,
					isPaused = task.isPaused,
					isQueued = !task.isPaused,
				).also { lastPublishedState = it },
			)
			val pausingHandle = PausingHandle()
			if (task.isPaused) {
				pausingHandle.pause()
			}
			withContext(pausingHandle) {
				downloadMangaImpl(manga, task)
			}
			Result.success(currentState.toWorkData())
		} catch (_: CancellationException) {
			withContext(NonCancellable) {
				val notification = notificationFactory.create(currentState.copy(isStopped = true))
				notificationManager.notify(id.hashCode(), notification)
			}
			Result.failure(
				currentState.copy(eta = -1L, isStuck = false).toWorkData(),
			)
		} catch (e: Exception) {
			e.printStackTraceDebug()
			Result.failure(
				currentState.copy(
					error = e,
					errorMessage = e.getDisplayMessage(applicationContext.resources),
					eta = -1L,
					isStuck = false,
				).toWorkData(),
			)
		} finally {
			liveTickets.remove(id, ticket)
			ticket.leave()
			notificationManager.cancel(id.hashCode())
		}
	}

	override suspend fun getForegroundInfo() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
		ForegroundInfo(
			id.hashCode(),
			notificationFactory.create(lastPublishedState),
			ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
		)
	} else {
		ForegroundInfo(
			id.hashCode(),
			notificationFactory.create(lastPublishedState),
		)
	}

	private suspend fun downloadMangaImpl(
		subject: Manga,
		task: DownloadTask,
	) {
		var manga = subject
		val pausingReceiver = PausingReceiver(id, PausingHandle.current())
		mangaLock.withLock(manga) {
			ContextCompat.registerReceiver(
				applicationContext,
				pausingReceiver,
				PausingReceiver.createIntentFilter(id),
				ContextCompat.RECEIVER_NOT_EXPORTED,
			)
			val tempFiles = ConcurrentLinkedQueue<File>()
			var output: LocalMangaOutput? = null
			try {
				checkIsPaused()
				if (manga.isLocal) {
					manga = localMangaRepository.getRemoteManga(manga)
						?: error("Cannot obtain remote manga instance")
				}
				// Recheck inside the lock: another queued job may have just saved these chapters.
				val saved = localMangaRepository.findSavedManga(manga, withDetails = true)
				val chaptersToSkip = saved?.manga?.chapters?.ids().orEmpty()
				val requested = task.chaptersIds
				if (saved != null && requested != null && requested.isNotEmpty() && requested.all { it in chaptersToSkip }) {
					publishState(currentState.alreadySaved(saved, requested.size))
					return@withLock
				}
				val repo = mangaRepositoryFactory.create(manga.source)
				val sourceName = repo.source.name
				// Galleries often have no description, even when the chapter list is complete.
				val known = manga.chapters
				val needDetails = known.isNullOrEmpty() || when {
					requested != null && requested.isNotEmpty() -> !known.ids().containsAll(requested.toList())
					else -> manga.description.isNullOrEmpty() && !DownloadPolicy.isSingleGallery(manga.publicUrl)
				}
				val mangaDetails = if (needDetails) {
					runFailsafe(sourceName) { repo.getDetails(manga) }
						?: throw IOException("Incomplete download. Chapter details were skipped.")
				} else manga
				val chapters = getChapters(mangaDetails, task)
				if (saved != null && chapters.all { it.value.id in chaptersToSkip }) {
					publishState(currentState.alreadySaved(saved, chapters.size))
					return@withLock
				}
				val destination = localMangaRepository.getOutputDir(manga, task.destination)
				checkNotNull(destination) { applicationContext.getString(R.string.cannot_find_available_storage) }
				output = LocalMangaOutput.getOrCreate(
					root = destination,
					manga = mangaDetails,
					format = task.format ?: settings.preferredDownloadFormat,
				)
				val coverUrl = mangaDetails.largeCoverUrl.ifNullOrEmpty { mangaDetails.coverUrl }
				if (!coverUrl.isNullOrEmpty()) {
					runFailsafe(sourceName) { downloadFile(coverUrl, destination, repo, tempFiles) }?.let { file ->
						output.addCover(file, getMediaType(coverUrl, file))
						file.deleteAwait()
					}
				}
				val pendingCommit = ArrayList<PageCheckpoint>()
				for ((chapterIndex, chapter) in chapters.withIndex()) {
					checkIsPaused()
					if (chapter.value.id in chaptersToSkip) {
						publishState(currentState.copy(downloadedChapters = currentState.downloadedChapters + 1))
						continue
					}
					val pages = runFailsafe(sourceName) {
						repo.getPages(mangaDetails, chapter.value)
					} ?: throw IOException("Incomplete download. Chapter page list was skipped.")
					output.manifest.expect(chapter.value.branch.hashCode(), chapter.index + 1, pages.size)
					val checkpoint = PageCheckpoint(applicationContext.noBackupFilesDir, mangaDetails.id,
						chapter.value.id, LongArray(pages.size) { pages[it].id })
					val missing = runInterruptible(Dispatchers.IO) { checkpoint.restore() }
					val restored = pages.size - missing.size
					val pageCounter = AtomicInteger(restored)
					speed.reset()
					etaEstimator.reset()
					publishState(currentState.copy(totalChapters = chapters.size, currentChapter = chapterIndex,
						totalPages = pages.size, currentPage = restored - 1, restoredPages = restored,
						isIndeterminate = false, isVerifying = false, bytesPerSecond = 0L, eta = -1L, isStuck = false))
					channelFlow {
						send(Unit) // Start the ticker even while the first page is in flight.
						PageRecovery.run(missing.size) { slot, attempt, last ->
							val pageIndex = missing[slot]
							val page = pages[pageIndex]
							var allowCache = attempt == 0
							val saved = runFailsafe(sourceName, deferTransport = !last, previousAttempts = attempt) {
								val url = repo.getPageUrl(page)
								val cached = if (allowCache) cache[url] else null
								allowCache = false
								val file = cached ?: downloadFile(url, destination, repo, tempFiles, page, checkpoint.partial(pageIndex))
								try {
									runInterruptible(Dispatchers.IO) {
										checkpoint.store(pageIndex, file) { BitmapDecoderCompat.probeMimeType(it)?.type == "image" }
									}
									if (cached == null && url.startsWith("http", ignoreCase = true)) speed.completedPage(file.length())
								} finally {
									if (cached == null) file.deleteAwait()
								}
							}
							if (saved != null) {
								pageCounter.incrementAndGet()
								send(Unit)
							}
						}
					}.map {
						DownloadProgress(
							totalChapters = chapters.size,
							currentChapter = chapterIndex,
							totalPages = pages.size,
							currentPage = pageCounter.get() - 1,
						)
					}.withTicker(1L, TimeUnit.SECONDS).collect { progress ->
						if (currentState.isPaused || currentState.isQueued) return@collect
						publishState(
							currentState.copy(
								totalChapters = progress.totalChapters,
								currentChapter = progress.currentChapter,
								totalPages = progress.totalPages,
								currentPage = progress.currentPage,
								isIndeterminate = false,
								eta = speed.remainingMillis((chapters.size - chapterIndex) * pages.size - pageCounter.get())
									?.let { System.currentTimeMillis() + it } ?: -1L,
								bytesPerSecond = speed.bytesPerSecond(),
								isStuck = etaEstimator.isStuck(),
							),
						)
					}
					if (pageCounter.get() != pages.size) {
						throw IOException("Incomplete download. Saved ${pageCounter.get()} of ${pages.size} pages.")
					}
					checkIsPaused()
					publishState(currentState.copy(currentPage = pages.lastIndex, isIndeterminate = true,
						isVerifying = true, eta = -1L, isStuck = false, bytesPerSecond = 0L))
					for (index in pages.indices) {
						val file = checkpoint.page(index)
						output.manifest.record(chapter.value.branch.hashCode(), chapter.index + 1, index, checkpoint.crc(index))
						output.addPage(chapter, file, index, getMediaType(pages[index].url, file))
					}
					if (output.flushChapter(chapter.value)) {
						withContext(Dispatchers.IO) { checkpoint.discard() }
						runCatchingCancellable {
							localStorageChanges.emit(LocalMangaParser(output.rootFile).getManga(withDetails = false))
						}.onFailure(Throwable::printStackTraceDebug)
					} else {
						pendingCommit.add(checkpoint)
					}
					publishState(currentState.copy(downloadedChapters = currentState.downloadedChapters + 1,
						isVerifying = false))
				}
				publishState(currentState.copy(isIndeterminate = true, isVerifying = true, eta = -1L,
					isStuck = false, bytesPerSecond = 0L))
				output.mergeWithExisting()
				output.finish()
				val localManga = LocalMangaParser(output.rootFile).getManga(withDetails = false)
				withContext(Dispatchers.IO) { pendingCommit.forEach(PageCheckpoint::discard) }
				localStorageChanges.emit(localManga)
				publishState(currentState.completed(localManga))
			} catch (e: Exception) {
				if (e !is CancellationException) {
					publishState(
						currentState.copy(
							error = e,
							errorMessage = e.getDisplayMessage(applicationContext.resources),
						),
					)
				}
				throw e
			} finally {
				withContext(NonCancellable) {
					applicationContext.unregisterReceiver(pausingReceiver)
					output?.closeQuietly()
					output?.cleanup()
					tempFiles.forEach { it.deleteAwait() }
				}
			}
		}
	}

	private suspend fun <R> runFailsafe(
		sourceName: String,
		deferTransport: Boolean = false,
		previousAttempts: Int = 0,
		block: suspend () -> R,
	): R? {
		checkIsPaused()
		var retries = previousAttempts
		var rejections = 0
		failsafe@ while (true) {
			try {
				return DownloadPolicy.transfer(sourceName, block)
			} catch (e: IOException) {
				if (deferTransport && PageRecovery.isTransient(e)) throw e
				val retryDelay = when {
					e !is TooManyRequestExceptions -> DownloadPolicy.retryDelay(e, retries++)
					e.url.isEmpty() -> DownloadPolicy.retryDelay(e, 0) // No request was sent.
					else -> DownloadPolicy.retryDelay(e, rejections++)
				}
				if (retryDelay == null) {
					val pausingHandle = PausingHandle.current()
					if (pausingHandle.skipAllErrors()) {
						return null
					}
					publishState(
						currentState.copy(
							isPaused = true,
							error = e,
							errorMessage = e.getDisplayMessage(applicationContext.resources),
							eta = -1L,
							isStuck = false,
						),
					)
					retries = 0
					rejections = 0
					pausingHandle.pause()
					ticket.leave()
					pausingHandle.awaitResumed()
					val skip = pausingHandle.skipCurrentError()
					publishState(currentState.copy(isPaused = false, isQueued = true, error = null, errorMessage = null))
					checkIsPaused()
					if (skip) return null
				} else {
					if (e is TooManyRequestExceptions) {
						deferSource(maxOf(retryDelay, DownloadPolicy.remaining(sourceName)))
					} else {
						delay(retryDelay)
					}
					checkIsPaused()
				}
			}
		}
	}

	private suspend fun deferSource(wait: Long) {
		val until = System.currentTimeMillis() + wait
		ticket.deferFor(wait)
		if (currentState.isQueued && currentState.retryAtMillis >= until - 500L) return
		publishState(currentState.copy(isQueued = true, bytesPerSecond = 0L, eta = -1L,
			isStuck = false, retryAtMillis = until))
	}

	private suspend fun checkIsPaused() {
		val pausingHandle = PausingHandle.current()
		while (true) {
			if (pausingHandle.isPaused) {
				ticket.leave()
				publishState(currentState.copy(isPaused = true, isQueued = false, eta = -1L, isStuck = false))
				pausingHandle.awaitResumed()
				publishState(currentState.copy(isPaused = false, isQueued = true, error = null, errorMessage = null))
			}
			ticket.awaitTurn()
			if (pausingHandle.isPaused) continue
			val wait = DownloadPolicy.remaining(currentState.manga.source.name)
			if (wait in 1L..7_200_000L) {
				deferSource(wait)
				continue
			}
			if (currentState.isQueued) {
				speed.reset()
				publishState(currentState.copy(isQueued = false, bytesPerSecond = 0L, retryAtMillis = 0L))
			}
			return
		}
	}

	private suspend fun getMediaType(url: String, file: File): MimeType? = runInterruptible(Dispatchers.IO) {
		BitmapDecoderCompat.probeMimeType(file)?.let {
			return@runInterruptible it
		}
		MimeTypes.getMimeTypeFromUrl(url)
	}

	private suspend fun downloadFile(
		url: String,
		destination: File,
		repo: MangaRepository,
		tempFiles: MutableCollection<File>,
		page: MangaPage? = null,
		partial: PartialPage? = null,
	): File {
		if (url.startsWith("content:", ignoreCase = true) || url.startsWith("file:", ignoreCase = true)) {
			val uri = url.toUri()
			val cr = applicationContext.contentResolver
			val ext = uri.toFileOrNull()?.let {
				MimeTypes.getNormalizedExtension(it.name)
			} ?: cr.getType(uri)?.toMimeTypeOrNull()?.let { MimeTypes.getExtension(it) }
			val file = destination.createTempFile(ext)
			tempFiles += file
			try {
				cr.openSource(uri).use { input ->
					file.sink(append = false).buffer().use {
						it.writeAllCancellable(input)
					}
				}
			} catch (e: Exception) {
				file.delete()
				throw e
			}
			return file
		}
		return fetchRemoteFile(url, destination, repo, tempFiles, page, partial)
	}

	private suspend fun fetchRemoteFile(
		url: String,
		destination: File,
		repo: MangaRepository,
		tempFiles: MutableCollection<File>,
		page: MangaPage?,
		partial: PartialPage?,
	): File {
		val source = repo.source
		slowdownDispatcher.delay(source)
		var range: PartialPage? = null
		val response = (if (page != null) repo.getImageStream(url, page) else repo.getCoverStream(url))
			?: run {
				val imageHeaders = page?.let { repo.getImageRequestHeaders(url, it) }
				val request = PageLoader.createPageRequest(url, source, imageHeaders)
				// Do not override a source's own range/encoding, proxy or native image transport.
				val candidate = partial?.takeIf {
					settings.imagesProxy == -1 && request.header("Range") == null &&
						request.header("If-Range") == null && request.header("Accept-Encoding") == null
				}
				range = candidate
				val prepared = if (candidate != null) withContext(Dispatchers.IO) { candidate.prepare(request) } else request
				imageProxyInterceptor.interceptPageRequest(prepared, okHttp)
			}
		if (response.code == 429) {
			response.use { throw HostCooldown.nativeLimit(it.request.url.toString(), it.header("Retry-After")) }
		}
		if (response.code == 416) range?.discard()
		return response
			.ensureSuccess()
			.use { response ->
				var file: File? = null
				val append = range?.begin(response) == true
				try {
					response.requireBody().use { body ->
						file = range?.file ?: destination.createTempFile(
							ext = MimeTypes.getExtension(body.contentType()?.toMimeType())
						).also { tempFiles += it }
						file.sink(append = append).buffer().use {
							val written = it.writeAllCancellable(object : ForwardingSource(body.source()) {
								override fun read(sink: Buffer, byteCount: Long): Long {
									val n = super.read(sink, byteCount)
									if (n > 0 && page != null) speed.record(n)
									return n
								}
							})
							if (body.contentLength() >= 0 && body.contentLength() != written) {
								throw IOException("Incomplete image response")
							}
						}
					}
				} catch (e: Exception) {
					val candidate = range
					if (candidate == null) file?.delete()
					else withContext(NonCancellable + Dispatchers.IO) { candidate.interrupted() }
					throw e
				}
				checkNotNull(file)
			}
	}

	private fun File.createTempFile(ext: String?) = File(
		this,
		buildString {
			append(UUID.randomUUID().toString())
			if (!ext.isNullOrEmpty()) {
				append('.')
				append(ext)
			}
			append(".tmp")
		},
	)

	private suspend fun publishState(state: DownloadState) {
		val previousState = currentState
		lastPublishedState = state
		if (previousState.isParticularProgress && state.isParticularProgress) {
			etaEstimator.onProgressChanged(state.progress, state.max)
		} else {
			etaEstimator.reset()
			notificationThrottler.reset()
		}
		if (!state.isFinalState && previousState.retryAtMillis == state.retryAtMillis &&
			previousState.isQueued == state.isQueued && previousState.isPaused == state.isPaused &&
			!notificationThrottler.throttle()) return
		val notification = notificationFactory.create(state)
		if (state.isFinalState) {
			if (!notificationFactory.isSilent) {
				notificationManager.notify(id.toString(), id.hashCode(), notification)
			}
		} else {
			notificationManager.notify(id.hashCode(), notification)
		}
		setProgress(state.toWorkData())
	}

	private fun getChapters(
		manga: Manga,
		task: DownloadTask,
	): List<IndexedValue<MangaChapter>> {
		val chapters = checkNotNull(manga.chapters) { "Chapters list must not be null" }
		val chaptersIdsSet = task.chaptersIds?.toMutableSet()
		val result = ArrayList<IndexedValue<MangaChapter>>((chaptersIdsSet ?: chapters).size)
		val counters = HashMap<String?, Int>()
		for (chapter in chapters) {
			val index = counters[chapter.branch] ?: 0
			counters[chapter.branch] = index + 1
			if (chaptersIdsSet != null && !chaptersIdsSet.remove(chapter.id)) {
				continue
			}
			result.add(IndexedValue(index, chapter))
		}
		if (chaptersIdsSet != null) {
			check(chaptersIdsSet.isEmpty()) {
				"${chaptersIdsSet.size} of ${task.chaptersIds.size} requested chapters not found in manga"
			}
		}
		check(result.isNotEmpty()) { "Chapters list must not be empty" }
		return result
	}

	@Reusable
	class Scheduler @Inject constructor(
		@ApplicationContext private val context: Context,
		private val mangaDataRepository: MangaDataRepository,
		private val workManager: WorkManager,
		private val settings: AppSettings,
	) {

		/** Only sweep unowned chapters. WorkManager keeps failed jobs for a manual retry. */
		suspend fun pruneCheckpoints() = withContext(Dispatchers.IO) {
			val root = context.noBackupFilesDir
			if (!File(root, "download-pages").isDirectory || liveTickets.isNotEmpty()) return@withContext
			runCatchingCancellable {
				val retained = HashSet<Long>()
				for (work in workManager.awaitWorkInfosByTag(TAG)) {
					if (work.state.isFinished && work.state != WorkInfo.State.FAILED) continue
					// A replacement job may be taking over. Defer if the snapshot became stale.
					val task = getTask(work.id) ?: return@runCatchingCancellable
					retained.add(task.mangaId)
					val title = mangaDataRepository.findMangaById(task.mangaId, withChapters = false)
					if (title?.isLocal == true) {
						// Checkpoints for a local library item belong to the original remote title.
						val remote = LocalMangaParser(title.url.toUri()).getMangaInfo() ?: return@runCatchingCancellable
						retained.add(remote.id)
					}
				}
				checkpointGate.withLock {
					if (liveTickets.isEmpty()) PageCheckpoint.pruneOrphans(root, retained)
				}
			}.onFailure(Throwable::printStackTraceDebug)
			Unit
		}

		fun observeWorks(): Flow<List<WorkInfo>> = workManager
			.getWorkInfosByTagFlow(TAG)

		@SuppressLint("RestrictedApi")
		suspend fun getInputData(id: UUID): Data? {
			val spec = workManager.getWorkSpec(id) ?: return null
			return Data.Builder()
				.putAll(spec.input)
				.putLong(DownloadState.DATA_TIMESTAMP, spec.scheduleRequestedAt)
				.build()
		}

		suspend fun getTask(workId: UUID): DownloadTask? {
			return workManager.getWorkInputData(workId)?.let { DownloadTask(it) }
		}

		// Retain the selection and destination, but always re-read the current network policy.
		suspend fun retry(id: UUID) {
			if (workManager.awaitWorkInfoById(id)?.state != WorkInfo.State.FAILED) return
			val task = getTask(id)?.rescheduled(settings.allowDownloadOnMeteredNetwork, paused = false) ?: return
			workManager.enqueueUniqueWork("retry-$id", ExistingWorkPolicy.KEEP, request(task)).await()
			workManager.deleteWork(id)
		}

		suspend fun cancel(id: UUID) {
			workManager.cancelWorkById(id).await()
		}

		suspend fun cancelAll() {
			workManager.cancelAllWorkByTag(TAG).await()
		}

		fun pause(id: UUID) = context.sendBroadcast(
			PausingReceiver.getPauseIntent(context, id),
		)

		fun resume(id: UUID) = context.sendBroadcast(
			PausingReceiver.getResumeIntent(context, id),
		)

		fun skip(id: UUID) = context.sendBroadcast(
			PausingReceiver.getSkipIntent(context, id),
		)

		fun skipAll(id: UUID) = context.sendBroadcast(
			PausingReceiver.getSkipAllIntent(context, id),
		)

		suspend fun delete(id: UUID) {
			workManager.deleteWork(id)
		}

		suspend fun delete(ids: Collection<UUID>) {
			val wm = workManager
			ids.forEach { id -> wm.cancelWorkById(id).await() }
			workManager.deleteWorks(ids)
		}

		suspend fun removeCompleted() {
			val successfulWorks = workManager.awaitSuccessfulWorkInfosByTag(TAG)
			workManager.deleteWorks(successfulWorks.mapToSet { it.id })
		}

		suspend fun updateConstraints() {
			val works = workManager.awaitWorkInfosByTag(TAG)
			for (work in works) {
				if (!work.state.isFinished) updateTask(work)
			}
		}

		suspend fun setPriority(id: UUID, priority: Int) {
			val work = workManager.awaitWorkInfoById(id) ?: return
			if (work.state.isFinished) return
			updateTask(work, priority)
		}

		private suspend fun updateTask(work: WorkInfo, priority: Int? = null) {
			val task = getTask(work.id) ?: return
			val updated = task.rescheduled(
				policy = settings.allowDownloadOnMeteredNetwork,
				paused = work.progress.takeIf { work.state == WorkInfo.State.RUNNING && it != Data.EMPTY }
					?.let { DownloadState.isPaused(it) },
				priority = priority ?: task.priority,
			)
			// updateWork keeps the ID, progress and pause receiver. A running worker retains
			// its original input until the next run, so reorder its live ticket as well.
			workManager.awaitUpdateWork(request(updated, work.id))
			if (priority != null) liveTickets[work.id]?.changePriority(priority)
		}

		fun priorityOf(work: WorkInfo): Int =
			if (TAG_HIGH_PRIORITY in work.tags) DownloadTask.PRIORITY_HIGH else DownloadTask.PRIORITY_NORMAL

		private fun request(task: DownloadTask, id: UUID? = null): androidx.work.OneTimeWorkRequest {
			val builder = OneTimeWorkRequestBuilder<DownloadWorker>()
				.setConstraints(createConstraints(task.allowMeteredNetwork))
				.addTag(TAG)
				.keepResultsForAtLeast(30, TimeUnit.DAYS)
				.setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
				.setInputData(task.toData())
				.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
			if (id != null) builder.setId(id)
			if (task.priority > DownloadTask.PRIORITY_NORMAL) builder.addTag(TAG_HIGH_PRIORITY)
			return builder.build()
		}

		suspend fun schedule(tasks: Collection<Pair<Manga, DownloadTask>>) {
			if (tasks.isEmpty()) return
			val requests = tasks.map { (manga, task) ->
				// A deferred gallery may only have the summary passed by the selection dialog.
				// Do not overwrite an existing library record with it.
				mangaDataRepository.storeManga(manga, replaceExisting = !manga.chapters.isNullOrEmpty() &&
					!DownloadPolicy.isSingleGallery(manga.publicUrl))
				request(task)
			}
			workManager.enqueue(requests).await()
		}

		private fun createConstraints(allowMeteredNetwork: Boolean) = Constraints.Builder()
			.setRequiredNetworkType(if (allowMeteredNetwork) NetworkType.CONNECTED else NetworkType.UNMETERED)
			.build()
	}

	private companion object {

		val checkpointGate = Mutex()
		val titleQueue = TitleQueue()
		val liveTickets = ConcurrentHashMap<UUID, TitleQueue.Ticket>()
		const val TAG = "download"
		const val TAG_HIGH_PRIORITY = "download_high_priority"
	}
}
