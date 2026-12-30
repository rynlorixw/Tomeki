package org.koitharu.kotatsu.backups.ui.restore

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.os.bundleOf
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.backups.domain.BackupSection
import org.koitharu.kotatsu.core.ui.ComposeAlertDialogFragment
import org.koitharu.kotatsu.core.ui.dialog.ExpressiveDialogCard
import org.koitharu.kotatsu.core.ui.dialog.ExpressivePillButton
import org.koitharu.kotatsu.core.util.ext.getDisplayMessage

internal enum class RestoreStatus(val label: Int) {
	SUCCESS(R.string.tmk_restore_success),
	PARTIAL(R.string.tmk_restore_partial),
	FAILURE(R.string.tmk_restore_failed),
	CANCELLED(R.string.tmk_restore_cancelled),
}

internal class RestoreReport {
	var expected = emptyMap<BackupSection, Int>()
	val applied = mutableMapOf<BackupSection, Int>()
	var skipped = 0
	var keptPositions = 0
	var cancelled = false
	var error: Throwable? = null

	val status: RestoreStatus
		get() = when {
			cancelled -> RestoreStatus.CANCELLED
			applied.values.none { it > 0 } -> RestoreStatus.FAILURE
			error != null || skipped > 0 || expected != applied -> RestoreStatus.PARTIAL
			else -> RestoreStatus.SUCCESS
		}

	fun describe(resources: Resources): String = buildList {
		if (applied.values.none { it > 0 }) add(resources.getString(R.string.tmk_restore_unchanged))
		for ((section, total) in expected) {
			val title = resources.getString(BackupSectionModel(section, true, true).titleResId)
			val format = when (section) {
				BackupSection.DISMISSED, BackupSection.HIDDEN_IMAGES -> R.string.tmk_restore_merged
				else -> R.string.tmk_backup_outcome
			}
			val written = (applied[section] ?: 0) - if (section == BackupSection.HISTORY && section in applied) keptPositions else 0
			add(resources.getString(format, title, written, total))
		}
		if (keptPositions > 0 && BackupSection.HISTORY in applied) add(resources.getString(R.string.tmk_positions_kept, keptPositions))
		if (skipped > 0) add(resources.getString(R.string.tmk_backup_skipped, skipped))
		error?.let { add(it.getDisplayMessage(resources)) }
	}.joinToString("\n")
}

internal data class RestoreNotice(val title: String, val message: String)

internal class RestoreFeedback {
	// A restore can outlive its launching dialog. Deliver once to the next resumed screen.
	private val pending = Channel<RestoreNotice>(Channel.UNLIMITED)
	val results = pending.receiveAsFlow()

	fun publish(notice: RestoreNotice, allowed: () -> Boolean, notify: () -> Unit) {
		pending.trySend(notice)
		try {
			if (allowed()) notify()
		} catch (_: SecurityException) {
			// Permission may have changed since the check.
		}
	}

	fun observe(activity: FragmentActivity) {
		activity.lifecycleScope.launch {
			activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
				results.collect { result ->
					RestoreResultDialog().apply {
						arguments = bundleOf("title" to result.title, "message" to result.message)
					}.show(activity.supportFragmentManager, "restore-result")
				}
			}
		}
	}

	companion object {
		val app = RestoreFeedback()
	}
}

class RestoreResultDialog : ComposeAlertDialogFragment() {
	@Composable
	override fun Content() {
		ExpressiveDialogCard(
			icon = painterResource(R.drawable.ic_backup_restore),
			title = requireArguments().getString("title").orEmpty(),
			message = requireArguments().getString("message"),
			footer = { ExpressivePillButton(text = stringResource(android.R.string.ok), onClick = ::dismiss) },
		)
	}
}
