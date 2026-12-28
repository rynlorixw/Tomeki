package org.koitharu.kotatsu.tracker.work

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import android.provider.Settings
import androidx.annotation.CheckResult
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.WorkerParameters
import androidx.work.await
import dagger.Lazy
import dagger.Reusable
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Dispatchers
import androidx.work.workDataOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.BuildConfig
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.db.MangaDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koitharu.kotatsu.core.exceptions.resolve.CaptchaHandler
import org.koitharu.kotatsu.core.model.ids
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.parser.MangaDataRepository
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.TrackerDownloadStrategy
import org.koitharu.kotatsu.core.util.ext.awaitUniqueWorkInfoByName
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import org.koitharu.kotatsu.tracker.domain.CheckOutcome
import org.koitharu.kotatsu.tracker.domain.CheckReports
import org.koitharu.kotatsu.tracker.domain.CheckSummary
import org.koitharu.kotatsu.tracker.domain.shouldRetryIssue
import org.koitharu.kotatsu.tracker.domain.needsBaselineReview
import org.koitharu.kotatsu.tracker.data.TrackEntity
import org.koitharu.kotatsu.parsers.exception.TooManyRequestExceptions
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.trySetForeground
import org.koitharu.kotatsu.download.ui.worker.DownloadTask
import org.koitharu.kotatsu.download.ui.worker.DownloadWorker
import org.koitharu.kotatsu.download.ui.worker.allowsUnattendedDownload
import org.koitharu.kotatsu.favourites.data.FavouriteCategoryEntity
import org.koitharu.kotatsu.local.data.LocalMangaRepository
import org.koitharu.kotatsu.local.data.LocalStorageManager
import org.koitharu.kotatsu.history.data.HistoryRepository
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable
import org.koitharu.kotatsu.parsers.util.toIntUp
import org.koitharu.kotatsu.settings.work.PeriodicWorkScheduler
import org.koitharu.kotatsu.tracker.domain.CheckNewChaptersUseCase
import org.koitharu.kotatsu.tracker.domain.GetTracksUseCase
import org.koitharu.kotatsu.tracker.domain.StaleTracksUseCase
import org.koitharu.kotatsu.tracker.domain.model.MangaTracking
import org.koitharu.kotatsu.tracker.domain.model.MangaUpdates
import org.koitharu.kotatsu.tracker.work.TrackerNotificationHelper.NotificationInfo
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import kotlin.math.roundToInt
import androidx.appcompat.R as appcompatR

internal inline fun shouldAutoDownload(
	categories: List<FavouriteCategoryEntity>,
	libraryTracking: Boolean,
	membership: () -> List<Long>,
	legacyRule: () -> Boolean,
): Boolean {
	val selected = categories.filter { it.deletedAt == 0L && it.downloadNewChapters }
	if (selected.isEmpty()) return legacyRule()
	if (!libraryTracking) return false
	val ids = membership()
	return selected.any { it.categoryId.toLong() in ids }
}

@HiltWorker
class TrackWorker @AssistedInject constructor(
	@Assisted context: Context,
	@Assisted workerParams: WorkerParameters,
	private val captchaHandler: CaptchaHandler,
	private val reports: CheckReports,
	private val notificationHelper: TrackerNotificationHelper,
	private val settings: AppSettings,
	private val getTracksUseCase: GetTracksUseCase,
	private val checkNewChaptersUseCase: CheckNewChaptersUseCase,
	private val workManager: WorkManager,
	private val localRepositoryLazy: Lazy<LocalMangaRepository>,
	private val downloadSchedulerLazy: Lazy<DownloadWorker.Scheduler>,
	private val dbProvider: Provider<MangaDatabase>,
	private val historyRepositoryLazy: Lazy<HistoryRepository>,
	private val storageManagerLazy: Lazy<LocalStorageManager>,
	private val mangaDataRepositoryLazy: Lazy<MangaDataRepository>,
	private val staleTracksUseCaseLazy: Lazy<StaleTracksUseCase>,
) : CoroutineWorker(context, workerParams) {

	private val notificationManager by lazy { NotificationManagerCompat.from(applicationContext) }

	override suspend fun doWork(): Result {
		if (settings.offlineMode) return Result.retry()
		notificationHelper.updateChannels()
		val isForeground = trySetForeground()
		// Full run when manually triggered (TAG_ONESHOT), regardless of whether the
		// foreground service promotion succeeded — Android may refuse the promotion
		// on certain OEMs, but the user explicitly asked for an immediate full check.
		val isFullRun = TAG_ONESHOT in tags
		Log.i(LOG_TAG, "doWork: tags=$tags isForeground=$isForeground isFullRun=$isFullRun")
		return try {
			withContext(Dispatchers.IO) { runLock.withLock { doWorkImpl(isFullRun = isFullRun) } }
		} catch (e: CancellationException) {
			throw e
		} catch (e: Throwable) {
			Log.w(LOG_TAG, "doWork failed", e)
			e.printStackTraceDebug()
			Result.failure()
		} finally {
			withContext(NonCancellable) {
				notificationManager.cancel(WORKER_NOTIFICATION_ID)
			}
		}
	}

	private suspend fun doWorkImpl(isFullRun: Boolean): Result {
		if (!settings.isTrackerEnabled) {
			Log.i(LOG_TAG, "doWorkImpl: tracker disabled, skipping")
			return Result.success()
		}
		val limit = if (isFullRun) Int.MAX_VALUE else BATCH_SIZE
		val retrySource = inputData.getString(RETRY_SOURCE)
		val eligible = getTracksUseCase(limit)
		val tracks = if (retrySource == null) eligible else {
			val failed = dbProvider.get().getTracksDao().findFailedIds(TrackEntity.RESULT_FAILED).toHashSet()
			val visibility = settings.libraryVisibility
			eligible.filter { track ->
				val manga = track.manga
				if (manga.source.name != retrySource || visibility.isHidden(manga) ||
					(settings.isNsfwContentDisabled && manga.isNsfw())) return@filter false
				shouldRetryIssue(manga.id in failed, track.lastCheck?.toEpochMilli() ?: 0L, reports.deferredAt(manga.id))
			}
		}
		Log.i(LOG_TAG, "doWorkImpl: isFullRun=$isFullRun limit=$limit -> fetched ${tracks.size} track(s) to check")
		if (tracks.isEmpty()) {
			if (isFullRun) reports.finish(CheckSummary(), emptyMap(), emptyMap(), emptyMap())
			return Result.success()
		}

		val notifications = checkUpdatesAsync(tracks)
		Log.i(LOG_TAG, "doWorkImpl: processed ${tracks.size} track(s), ${notifications.size} produced notifications")
		if (notifications.isNotEmpty() && applicationContext.checkNotificationPermission(null)) {
			val groupNotification = notificationHelper.createGroupNotification(notifications)
			notifications.forEach { notificationManager.notify(it.tag, it.id, it.notification) }
			if (groupNotification != null) {
				notificationManager.notify(TAG, TrackerNotificationHelper.GROUP_NOTIFICATION_ID, groupNotification)
			}
		}
		notifyStaleTracks()
		return Result.success()
	}

	/**
	 * After the checks, so anything found just now counts. It looks at all tracks rather than this batch, since each
	 * run only checks some of them. Its limit is a week, however often this runs. A problem here is not a failed check.
	 */
	private suspend fun notifyStaleTracks() {
		// Before anything is remembered: with these off, nothing was told to anyone
		if (!notificationHelper.areStaleTrackNotificationsEnabled()) {
			return
		}
		runCatchingCancellable {
			val useCase = staleTracksUseCaseLazy.get()
			val now = System.currentTimeMillis()
			val visibility = settings.libraryVisibility
			val manga = useCase.findUnreported(now).filterNot(visibility::isHidden)
			if (manga.isNotEmpty()) {
				Log.i(LOG_TAG, "notifyStaleTracks: ${manga.size} stale")
				notificationManager.notify(
					TrackerNotificationHelper.STALE_TAG,
					TrackerNotificationHelper.STALE_NOTIFICATION_ID,
					notificationHelper.createStaleTracksNotification(manga),
				)
				useCase.markNotified(manga, now)
			}
		}.onFailure { e ->
			Log.w(LOG_TAG, "notifyStaleTracks failed", e)
		}
	}

	private data class Checked(val id: Long, val source: String, val outcome: CheckOutcome, val update: MangaUpdates? = null,
		val deadline: Long = 0L, val time: Long = System.currentTimeMillis())

	@CheckResult
	private suspend fun checkUpdatesAsync(tracks: List<MangaTracking>): List<NotificationInfo> {
		val semaphore = Semaphore(MAX_PARALLELISM)
		val notifications = mutableListOf<NotificationInfo>()
		val deferred = mutableMapOf<Long, Long>()
		val success = mutableMapOf<String, Long>()
		val deadlines = mutableMapOf<String, Long>()
		var summary = CheckSummary()
		val notify = applicationContext.checkNotificationPermission(WORKER_CHANNEL_ID)
		channelFlow {
			// One serial lane per source. A challenge or Retry-After stops this lane only.
			for ((name, batch) in tracks.groupBy { it.manga.source.name }) {
				launch {
					var deadline = reports.retryAfter(name)
					for (track in batch) {
						val title = track.manga
						if (deadline > System.currentTimeMillis() || captchaHandler.isBackgroundPaused(title.source)) {
							send(Checked(title.id, name, CheckOutcome.PAUSED))
							continue
						}
						val update = semaphore.withPermit {
							runCatchingCancellable {
								checkNewChaptersUseCase.invoke(track)
							}.getOrElse { MangaUpdates.Failure(title, it) }
						}
						val outcome = when (update) {
							is MangaUpdates.Failure -> {
								val error = update.error
								if (error != null) captchaHandler.recordBackgroundFailure(error)
								if (error is TooManyRequestExceptions) {
									val now = System.currentTimeMillis()
									deadline = now + error.getRetryDelay().coerceIn(1_000L, Long.MAX_VALUE - now)
								}
								CheckOutcome.FAILED
							}
							is MangaUpdates.Success -> if (needsBaselineReview(
								update.isValid, !track.isEmpty(), update.manga.getChapters(update.branch).isEmpty(),
							)) CheckOutcome.FAILED else CheckOutcome.CHECKED
						}
						send(Checked(title.id, name, outcome, update, deadline))
					}
				}
			}
		}.collect { item ->
			val update = item.update as? MangaUpdates.Success
			summary = summary.add(item.outcome, update?.newChapters?.size ?: 0)
			deferred[item.id] = if (item.outcome == CheckOutcome.CHECKED) 0L else item.time
			if (item.deadline > 0) deadlines[item.source] = item.deadline
			if (item.outcome == CheckOutcome.CHECKED) success[item.source] = item.time
			if (notify && (summary.total == tracks.size || summary.total % 5 == 1)) {
				notificationManager.notify(WORKER_NOTIFICATION_ID, createWorkerNotification(tracks.size, summary.total))
			}
			if (update != null && item.outcome == CheckOutcome.CHECKED) {
				processDownload(update)
				storeChapters(update)
				if (update.isValid && update.isNotEmpty()) {
					notificationHelper.createNotification(update.manga, update.newChapters)?.let(notifications::add)
				}
			}
		}
		reports.finish(summary, deferred, success, deadlines)
		return notifications
	}

	override suspend fun getForegroundInfo(): ForegroundInfo {
		val channel = NotificationChannelCompat.Builder(
			WORKER_CHANNEL_ID,
			NotificationManagerCompat.IMPORTANCE_LOW,
		)
			.setName(applicationContext.getString(R.string.check_for_new_chapters))
			.setShowBadge(false)
			.setVibrationEnabled(false)
			.setSound(null, null)
			.setLightsEnabled(false)
			.build()
		notificationManager.createNotificationChannel(channel)

		val notification = createWorkerNotification(0, 0)
		return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			ForegroundInfo(WORKER_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
		} else {
			ForegroundInfo(WORKER_NOTIFICATION_ID, notification)
		}
	}

	private fun createWorkerNotification(max: Int, progress: Int): android.app.Notification = NotificationCompat.Builder(
		applicationContext,
		WORKER_CHANNEL_ID,
	).apply {
		setContentTitle(applicationContext.getString(R.string.check_for_new_chapters))
		setPriority(NotificationCompat.PRIORITY_MIN)
		setCategory(NotificationCompat.CATEGORY_SERVICE)
		setDefaults(0)
		setOngoing(false)
		setOnlyAlertOnce(true)
		setSilent(true)
		setContentIntent(
			PendingIntentCompat.getActivity(
				applicationContext,
				0,
				AppRouter.trackerSettingsIntent(applicationContext),
				0,
				false,
			),
		)
		addAction(
			appcompatR.drawable.abc_ic_clear_material,
			applicationContext.getString(android.R.string.cancel),
			workManager.createCancelPendingIntent(id),
		)
		setProgress(max, progress, max == 0)
		setSmallIcon(android.R.drawable.stat_notify_sync)
		setForegroundServiceBehavior(
			if (TAG_ONESHOT in tags) {
				NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE
			} else {
				NotificationCompat.FOREGROUND_SERVICE_DEFERRED
			},
		)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
			val actionIntent = PendingIntentCompat.getActivity(
				applicationContext, SETTINGS_ACTION_CODE,
				Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
					.putExtra(Settings.EXTRA_APP_PACKAGE, applicationContext.packageName)
					.putExtra(Settings.EXTRA_CHANNEL_ID, WORKER_CHANNEL_ID),
				0, false,
			)
			addAction(
				R.drawable.ic_settings,
				applicationContext.getString(R.string.notifications_settings),
				actionIntent,
			)
		}
	}.build()

	/**
	 * The stored list otherwise only changes when a title is opened, and for a title that isn't it would stop short of
	 * the real release dates. Once the source is down this is all that says how regularly it used to update, so it has
	 * to be kept while the source still answers. Only when something is new, to not rewrite whole lists on every check.
	 */
	private suspend fun storeChapters(mangaUpdates: MangaUpdates.Success) {
		if (mangaUpdates.manga.chapters.isNullOrEmpty() || (mangaUpdates.newChapters.isEmpty() &&
			(!settings.allLibraryAlerts || mangaUpdates.isValid))) {
			return
		}
		runCatchingCancellable {
			mangaDataRepositoryLazy.get().updateChapters(mangaUpdates.manga)
		}.onFailure { e ->
			Log.w(LOG_TAG, "[${mangaUpdates.manga.id}] storing chapters failed", e)
		}
	}

	private suspend fun processDownload(mangaUpdates: MangaUpdates.Success) {
		if (!mangaUpdates.isValid || mangaUpdates.newChapters.isEmpty()) {
			return
		}
		val db = dbProvider.get()
		val shouldDownload = shouldAutoDownload(
			categories = db.getFavouriteCategoriesDao().findAll(),
			libraryTracking = settings.allLibraryAlerts || AppSettings.TRACK_FAVOURITES in settings.trackSources,
			membership = { db.getFavouritesDao().findCategoriesIds(mangaUpdates.manga.id) },
		) {
			when (settings.trackerDownloadStrategy) {
				TrackerDownloadStrategy.DISABLED -> false
				TrackerDownloadStrategy.DOWNLOADED -> localRepositoryLazy.get()
					.findSavedManga(mangaUpdates.manga) != null
				TrackerDownloadStrategy.RECENTLY_READ -> isReadRecently(mangaUpdates.manga)
			}
		}
		if (!shouldDownload || !hasFreeSpaceForDownload()) {
			return
		}
		// Only the newest few: a dormant series that backfills its archive would otherwise queue
		// hundreds of chapters at once.
		val chapters = mangaUpdates.newChapters
			.takeLast(TrackerDownloadStrategy.MAX_CHAPTERS_PER_RUN)
		val task = DownloadTask(
			mangaId = mangaUpdates.manga.id,
			isPaused = false,
			isSilent = false,
			chaptersIds = chapters.ids().toLongArray(),
			destination = null,
			format = null,
			allowMeteredNetwork = settings.allowDownloadOnMeteredNetwork.allowsUnattendedDownload(),
		)
		downloadSchedulerLazy.get().schedule(setOf(mangaUpdates.manga to task))
	}

	private suspend fun isReadRecently(manga: Manga): Boolean {
		val lastRead = historyRepositoryLazy.get().getOne(manga)?.updatedAt ?: return false
		val threshold = Instant.now().minus(TrackerDownloadStrategy.RECENT_READ_WINDOW_DAYS, ChronoUnit.DAYS)
		return lastRead.isAfter(threshold)
	}

	/**
	 * Auto-download is unattended, so it must not be the thing that fills the device.
	 */
	private suspend fun hasFreeSpaceForDownload(): Boolean = runCatchingCancellable {
		storageManagerLazy.get().computeAvailableSize() >= TrackerDownloadStrategy.MIN_FREE_SPACE_BYTES
	}.getOrDefault(true)

	@Reusable
	class Scheduler @Inject constructor(
		private val workManager: WorkManager,
		private val settings: AppSettings,
		private val dbProvider: Provider<MangaDatabase>,
	) : PeriodicWorkScheduler {

		override suspend fun schedule() {
			val frequency = settings.trackerFrequencyFactor
			if (frequency <= 0f) {
				return unschedule()
			}
			val constraints = createConstraints()
			val runCount = dbProvider.get().getTracksDao().getTracksCount()
			val runsPerFullCheck = (runCount / BATCH_SIZE.toFloat()).toIntUp().coerceAtLeast(1)
			val interval = (18f * 60 / runsPerFullCheck / frequency).roundToInt()
				.coerceAtLeast(if (settings.allLibraryAlerts) 15 else 120)
			val request = PeriodicWorkRequestBuilder<TrackWorker>(interval.toLong(), TimeUnit.MINUTES)
				.setConstraints(constraints)
				.addTag(TAG)
				.setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
				.build()
			workManager
				.enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.UPDATE, request)
				.await()
		}

		override suspend fun unschedule() {
			workManager
				.cancelUniqueWork(TAG)
				.await()
		}

		override suspend fun isScheduled(): Boolean {
			return workManager
				.awaitUniqueWorkInfoByName(TAG)
				.any { !it.state.isFinished }
		}

		fun startNow() = startRequest(null)

		fun retrySource(source: String) = startRequest(source)

		private fun startRequest(source: String?) {
			val constraints = Constraints.Builder()
				.setRequiredNetworkType(NetworkType.CONNECTED)
				.build()
			val request = OneTimeWorkRequestBuilder<TrackWorker>()
				.setConstraints(constraints)
				.addTag(TAG_ONESHOT)
				.setInputData(workDataOf(RETRY_SOURCE to source))
				.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
				.build()
			// One at a time: each is a check of every tracked title, and refreshing again means nothing while one is on
			workManager.enqueueUniqueWork(TAG_ONESHOT, ExistingWorkPolicy.KEEP, request)
		}

		fun observeIsRunning(): Flow<Boolean> {
			val query = WorkQuery.Builder.fromTags(listOf(TAG, TAG_ONESHOT)).build()
			return workManager.getWorkInfosFlow(query)
				.map { works ->
					works.any { x -> x.state == WorkInfo.State.RUNNING }
				}
		}

		private fun createConstraints() = Constraints.Builder()
			.setRequiredNetworkType(if (settings.isTrackerWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
			.build()
	}

	private companion object {

		private val runLock = Mutex()
		const val RETRY_SOURCE = "retry_source"
		const val LOG_TAG = "TrackWorker"
		const val WORKER_CHANNEL_ID = "track_worker"
		const val WORKER_NOTIFICATION_ID = 35
		const val TAG = "tracking"
		const val TAG_ONESHOT = "tracking_oneshot"
		const val MAX_PARALLELISM = 6
		val BATCH_SIZE = if (BuildConfig.DEBUG) 20 else 46
		const val SETTINGS_ACTION_CODE = 5
	}
}
