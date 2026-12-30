package org.koitharu.kotatsu.backups.ui.restore

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.annotation.CheckResult
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.backups.data.BackupRepository
import org.koitharu.kotatsu.backups.data.withBackupCopy
import org.koitharu.kotatsu.backups.data.inspectBackup
import org.koitharu.kotatsu.backups.domain.BackupSection
import org.koitharu.kotatsu.backups.domain.RecoverySnapshots
import org.koitharu.kotatsu.backups.ui.BaseBackupRestoreService
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.util.ext.checkNotificationPermission
import org.koitharu.kotatsu.core.util.ext.getSerializableExtraCompat
import org.koitharu.kotatsu.core.util.ext.powerManager
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import org.koitharu.kotatsu.core.util.ext.toUriOrNull
import org.koitharu.kotatsu.core.util.ext.withPartialWakeLock
import org.koitharu.kotatsu.core.util.progress.Progress
import java.io.FileNotFoundException
import org.koitharu.kotatsu.core.exceptions.BadBackupFormatException
import java.io.EOFException
import javax.inject.Inject
import androidx.appcompat.R as appcompatR

@AndroidEntryPoint
@SuppressLint("InlinedApi")
class RestoreService : BaseBackupRestoreService() {

	override val notificationTag = TAG
	override val isRestoreService = true

	@Inject
	lateinit var repository: BackupRepository

	@Inject
	lateinit var recoverySnapshots: RecoverySnapshots

	override suspend fun IntentJobContext.processIntent(intent: Intent) {
		val report = RestoreReport()
		try {
			restore(intent, report)
		} catch (e: CancellationException) {
			report.cancelled = true
			throw e
		} catch (e: Exception) {
			report.error = e
		} finally {
			showRestoreResult(report)
		}
	}

	private suspend fun IntentJobContext.restore(intent: Intent, report: RestoreReport) {
		val notification = buildNotification(Progress.INDETERMINATE)
		setForeground(
			FOREGROUND_NOTIFICATION_ID,
			notification,
			ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
		)
		val source = intent.getStringExtra(AppRouter.KEY_DATA)?.toUriOrNull() ?: throw FileNotFoundException()
		val sections =
			requireNotNull(intent.getSerializableExtraCompat<Array<BackupSection>>(AppRouter.KEY_ENTRIES)?.toSet())
		powerManager.withPartialWakeLock(TAG) {
			val progress = MutableStateFlow(Progress.INDETERMINATE)
			val progressUpdateJob = if (checkNotificationPermission(CHANNEL_ID)) {
				launch {
					try {
						progress.collect {
							notificationManager.notify(FOREGROUND_NOTIFICATION_ID, buildNotification(it))
						}
					} catch (_: SecurityException) {
						// The in-app report is independent of notification access.
					}
				}
			} else {
				null
			}
			try {
				withBackupCopy(cacheDir, { contentResolver.openInputStream(source) ?: throw FileNotFoundException() }) { file, hash ->
					if (!hash.contentEquals(intent.getByteArrayExtra(EXTRA_DIGEST))) throw BadBackupFormatException(null)
					val preview = inspectBackup(file)
					preview.requireSelection(sections)
					report.expected = preview.counts.filterKeys { it in sections }
					report.skipped = preview.unreadable.size
					recoverySnapshots.beforeRestore {
						val protect = intent.getBooleanExtra(EXTRA_PROTECT_HISTORY, true)
						repository.restoreVerified(file, sections, progress, protect, { report.keptPositions++ }) { section, outcome ->
							report.applied[section] = outcome.size - outcome.failures.size
						}
					}
				}
			} catch (e: EOFException) {
				throw BadBackupFormatException(e)
			} finally {
				withContext(NonCancellable) { progressUpdateJob?.cancelAndJoin() }
			}
		}
	}

	private fun IntentJobContext.buildNotification(progress: Progress): Notification {
		return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
			.setContentTitle(getString(R.string.restoring_backup))
			.setPriority(NotificationCompat.PRIORITY_HIGH)
			.setDefaults(0)
			.setSilent(true)
			.setOngoing(true)
			.setProgress(
				progress.total.coerceAtLeast(0),
				progress.progress.coerceAtLeast(0),
				progress.isIndeterminate,
			)
			.setContentText(
				if (progress.isIndeterminate) {
					getString(R.string.processing_)
				} else {
					getString(R.string.fraction_pattern, progress.progress, progress.total)
				},
			)
			.setSmallIcon(android.R.drawable.stat_sys_upload)
			.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
			.setCategory(NotificationCompat.CATEGORY_PROGRESS)
			.addAction(
				appcompatR.drawable.abc_ic_clear_material,
				applicationContext.getString(android.R.string.cancel),
				getCancelIntent(),
			).build()
	}

	companion object {

		private const val EXTRA_PROTECT_HISTORY = "protect_history"
		private const val EXTRA_DIGEST = "verified_backup_digest"
		private const val TAG = "RESTORE"
		private const val FOREGROUND_NOTIFICATION_ID = 39

		@CheckResult
		fun start(context: Context, uri: Uri, sections: Set<BackupSection>, digest: ByteArray, protectHistory: Boolean = true): Boolean = try {
			val intent = Intent(context, RestoreService::class.java)
			intent.putExtra(EXTRA_DIGEST, digest)
			intent.putExtra(EXTRA_PROTECT_HISTORY, protectHistory)
			intent.putExtra(AppRouter.KEY_DATA, uri.toString())
			intent.putExtra(AppRouter.KEY_ENTRIES, sections.toTypedArray())
			ContextCompat.startForegroundService(context, intent)
			true
		} catch (e: Exception) {
			e.printStackTraceDebug()
			false
		}
	}
}
