package org.koitharu.kotatsu.tracker.ui.feed

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.isNsfw
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.prefs.observeAsFlow
import org.koitharu.kotatsu.core.ui.BaseViewModel
import org.koitharu.kotatsu.favourites.domain.observeLibraryVisibility
import org.koitharu.kotatsu.main.ui.dashboard.DashboardCover
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.tracker.domain.CheckReports
import org.koitharu.kotatsu.tracker.domain.TrackingRepository
import org.koitharu.kotatsu.tracker.work.TrackWorker
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject

@HiltViewModel
class ActivityUpdatesViewModel @Inject constructor(
	private val repository: TrackingRepository,
	reports: CheckReports,
	settings: AppSettings,
	scheduler: TrackWorker.Scheduler,
) : BaseViewModel() {

	internal val summary = reports.summary.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
	internal val enabled = settings.observeAsFlow(AppSettings.KEY_TRACKER_ENABLED) { isTrackerEnabled }
		.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
	internal val running = scheduler.observeIsRunning().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

	// Only subscribe while the user has this section expanded. The feed retains at most 120 logs.
	internal val recent = combine(
		repository.observeTrackingLog(120, emptySet()),
		settings.observeLibraryVisibility(),
		settings.observeAsFlow(AppSettings.KEY_DISABLE_NSFW) { isNsfwContentDisabled },
	) { logs, visibility, hideAdult ->
		val zone = ZoneId.systemDefault()
		logs.filterNot { visibility.isHidden(it.manga) || hideAdult && it.manga.isNsfw() }
			.groupBy { feedGroupKey(it.manga.id, it.createdAt, zone) }
			.entries.take(3).map { it.toPair() }
	}.withErrorHandling().stateIn(viewModelScope + Dispatchers.Default, SharingStarted.WhileSubscribed(0, 0), emptyList())

	internal fun markRead(id: Long) {
		launchJob(Dispatchers.IO) { repository.markAsRead(id) }
	}
}

@Composable
internal fun ActivityUpdates(
	model: ActivityUpdatesViewModel,
	loader: ImageLoader,
	onReport: () -> Unit,
	onAll: () -> Unit,
	onTitle: (Manga) -> Unit,
) {
	val enabled by model.enabled.collectAsStateWithLifecycle()
	if (!enabled) return
	val summary by model.summary.collectAsStateWithLifecycle()
	val running by model.running.collectAsStateWithLifecycle()
	var show by rememberSaveable { mutableStateOf(false) }
	var expanded by rememberSaveable { mutableStateOf<String?>(null) }
	Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
		Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
			Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				Column(Modifier.weight(1f).clickable { show = !show }.heightIn(min = 48.dp),
					verticalArrangement = Arrangement.Center) {
					Row(verticalAlignment = Alignment.CenterVertically) {
						Text(stringResource(R.string.updates), style = MaterialTheme.typography.titleMedium)
						Icon(painterResource(R.drawable.ic_expand_more),
							stringResource(if (show) R.string.collapse else R.string.expand),
							Modifier.size(20.dp).rotate(if (show) 180f else 0f))
					}
					val count = summary
					val message = when {
						running -> stringResource(R.string.tmk_checks_refreshing)
						count == null -> stringResource(R.string.feed)
						count.failed + count.paused > 0 -> stringResource(R.string.tmk_checks_issues, count.failed + count.paused)
						else -> stringResource(R.string.tmk_checks_done, count.checked)
					}
					Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
				}
				TextButton(onClick = onReport) { Text(stringResource(R.string.tmk_checks_activity)) }
			}
			if (show) {
				val recent by model.recent.collectAsStateWithLifecycle()
				val formatter = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT) }
				for ((group, entries) in recent) {
					val title = entries.first().manga
					val id = "${group.mangaId}/${group.day}"
					Row(Modifier.fillMaxWidth().clickable {
						expanded = if (expanded == id) null else id
					}.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(12.dp)) {
						DashboardCover(title, 38.dp, loader)
						Column(Modifier.weight(1f)) {
							Text(title.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
							Text(formatter.format(group.day), style = MaterialTheme.typography.bodySmall)
						}
						Text(stringResource(if (expanded == id) R.string.collapse else R.string.expand),
							color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
					}
					if (expanded == id) for (entry in entries) {
						TextButton(onClick = { model.markRead(entry.id); onTitle(entry.manga) }) {
							Text(entry.chapters.joinToString().ifBlank { title.title }, maxLines = 2,
								overflow = TextOverflow.Ellipsis, color = if (entry.isNew) MaterialTheme.colorScheme.primary
								else MaterialTheme.colorScheme.onSurfaceVariant)
						}
					}
				}
				TextButton(onClick = onAll) { Text(stringResource(R.string.show_all)) }
			}
		}
	}
}
