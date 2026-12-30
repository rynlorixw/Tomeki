package org.koitharu.kotatsu.backups.ui.restore

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.koitharu.kotatsu.backups.data.inspectBackup
import org.koitharu.kotatsu.backups.data.withBackupCopy
import org.koitharu.kotatsu.backups.domain.BackupSection
import org.koitharu.kotatsu.core.db.MangaDatabase
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.core.util.ext.toUriOrNull
import java.io.FileNotFoundException
import java.util.Date
import java.util.EnumMap
import java.util.EnumSet
import javax.inject.Inject

@HiltViewModel
class RestoreViewModel @Inject constructor(
	savedStateHandle: SavedStateHandle,
	private val database: MangaDatabase,
	@ApplicationContext context: Context,
) : BaseViewModel() {

	val uri = savedStateHandle.get<String>(AppRouter.KEY_FILE)?.toUriOrNull()
	private val contentResolver = context.contentResolver
	private val cache = context.cacheDir
	var digest: ByteArray? = null
		private set
	val protectHistory = MutableStateFlow(true)
	val protectedPositions = MutableStateFlow(0)
	val skipped = MutableStateFlow(0)

	val availableEntries = MutableStateFlow<List<BackupSectionModel>>(emptyList())
	val backupDate = MutableStateFlow<Date?>(null)

	init {
		launchLoadingJob(Dispatchers.Default) {
			loadBackupInfo()
		}
	}

	private suspend fun loadBackupInfo() {
		val source = uri ?: throw FileNotFoundException()
		val preview = withBackupCopy(cache, { contentResolver.openInputStream(source) ?: throw FileNotFoundException() }) { file, hash ->
			val local = database.getHistoryDao().findAllForSync().associateBy { it.mangaId }
			inspectBackup(file, local).also { digest = hash }
		}
		backupDate.value = preview.createdAt?.let { Date(it) }
		skipped.value = preview.unreadable.size
		protectedPositions.value = preview.protectedPositions
		availableEntries.value = BackupSection.entries.mapNotNull { entry ->
			val count = preview.counts[entry] ?: return@mapNotNull null
			BackupSectionModel(section = entry, isChecked = true, isEnabled = true, records = count)
		}
	}

	fun onItemClick(item: BackupSectionModel) {
		val map = availableEntries.value.associateByTo(EnumMap(BackupSection::class.java)) { it.section }
		map[item.section] = item.copy(isChecked = !item.isChecked)
		map.validate()
		availableEntries.value = map.values.sortedBy { it.section.ordinal }
	}

	fun getCheckedSections(): Set<BackupSection> = availableEntries.value
		.mapNotNullTo(EnumSet.noneOf(BackupSection::class.java)) {
			if (it.isChecked) it.section else null
		}

	private fun MutableMap<BackupSection, BackupSectionModel>.validate() {
		for (section in BackupSection.entries) {
			val parent = section.prerequisite ?: continue
			val item = this[section] ?: continue
			val enabled = this[parent]?.isChecked == true
			this[section] = item.copy(isEnabled = enabled, isChecked = enabled && item.isChecked)
		}
	}
}
