package org.koitharu.kotatsu.alternatives.ui

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.alternatives.domain.MigrationConflict
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.ui.dialog.buildAlertDialog
import org.koitharu.kotatsu.core.ui.dialog.setCheckbox
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable

internal fun AppCompatActivity.confirmSourceChange(
	source: () -> Manga,
	target: Manga,
	@StringRes title: Int,
	@StringRes action: Int,
	preview: suspend (Manga) -> MigrationConflict?,
	migrate: (Manga, MigrationConflict?) -> Unit,
) {
	val original = source()
	lifecycleScope.launch {
		val conflict = runCatchingCancellable { preview(target) }.getOrElse {
			Toast.makeText(this@confirmSourceChange, R.string.migration_preview_failed, Toast.LENGTH_SHORT).show()
			return@launch
		}
		if (isFinishing || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || original.id != source().id) {
			return@launch
		}
		val from = original.source.getTitle(this@confirmSourceChange)
		val to = target.source.getTitle(this@confirmSourceChange)
		val message = if (conflict == null) {
			getString(R.string.migrate_confirmation, original.title, from, target.title, to)
		} else {
			getString(
				R.string.migration_conflict,
				original.title, from, target.title, to,
				position(conflict.originalChapter, conflict.original.page),
				position(conflict.destinationChapter, conflict.destination.page),
			)
		}
		buildAlertDialog(this@confirmSourceChange, isCentered = true) {
			setIcon(R.drawable.ic_replace)
			setTitle(title)
			setMessage(message)
			var confirmed: MigrationConflict? = null
			if (conflict?.originalIsNewer == true) {
				setCheckbox(R.string.migration_use_newer, false) { _, checked ->
					confirmed = if (checked) conflict else null
				}
			}
			setNegativeButton(android.R.string.cancel, null)
			setPositiveButton(action) { _, _ ->
				if (source().id == original.id) migrate(target, confirmed)
			}
		}.show()
	}
}

private fun Context.position(number: Float?, page: Int): String =
	if (number != null && number > 0f) {
		getString(R.string.migration_chapter_page, number.toString().removeSuffix(".0"), page + 1)
	} else {
		getString(R.string.migration_page, page + 1)
	}
