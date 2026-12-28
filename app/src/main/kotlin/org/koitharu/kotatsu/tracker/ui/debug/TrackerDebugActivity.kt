package org.koitharu.kotatsu.tracker.ui.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.getTitle
import org.koitharu.kotatsu.core.nav.AppRouter
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import java.text.DateFormat
import java.util.Date

@AndroidEntryPoint
class TrackerDebugActivity : ComponentActivity() {
	private val viewModel by viewModels<TrackerDebugViewModel>()

	override fun onResume() {
		super.onResume()
		viewModel.refresh()
	}

	@OptIn(ExperimentalMaterial3Api::class)
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		enableEdgeToEdge()
		setContent {
			KurohaTheme {
				val state by viewModel.content.collectAsStateWithLifecycle()
				Scaffold(topBar = {
					TopAppBar(title = { Text(stringResource(R.string.tmk_checks_activity)) }, navigationIcon = {
						IconButton(onClick = { finish() }) {
							Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
						}
					})
				}) { padding ->
					val current = state
					if (current == null) LinearProgressIndicator(Modifier.padding(padding).fillMaxWidth())
					else CheckResults(
						current, padding, viewModel::retry,
						onBrowse = { startActivity(AppRouter.listIntent(this, it.source, null, null)) },
						onDetails = { startActivity(AppRouter.detailsIntent(this, it.manga)) },
					)
				}
			}
		}
	}
}

@Composable
private fun CheckResults(
	state: CheckScreenState,
	padding: PaddingValues,
	onRetry: (SourceIssues) -> Unit,
	onBrowse: (SourceIssues) -> Unit,
	onDetails: (TrackDebugItem) -> Unit,
) {
	val context = LocalContext.current
	val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
	var showAll by rememberSaveable { mutableStateOf(false) }
	var expanded by rememberSaveable { mutableStateOf<String?>(null) }
	LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp),
		verticalArrangement = Arrangement.spacedBy(12.dp)) {
		if (!state.enabled) item { Text(stringResource(R.string.check_for_new_chapters_disabled)) }
		if (state.running) item {
			Text(stringResource(R.string.tmk_checks_refreshing))
			LinearProgressIndicator(Modifier.fillMaxWidth())
		}
		state.summary?.let { summary ->
			item("summary") {
				Text(stringResource(R.string.tmk_checks_summary, summary.checked, summary.failed,
					summary.paused, summary.chapters, format.format(Date(summary.finished))))
			}
		}
		if (state.issues.isEmpty() && !state.running) item {
			Text(stringResource(R.string.tmk_checks_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
		}
		for (group in state.issues) {
			val name = group.source.name
			val open = expanded == name
			item("source/$name", contentType = "source") {
				var cooling by remember(group.retryAfter) { mutableStateOf(group.retryAfter > System.currentTimeMillis()) }
				LaunchedEffect(group.retryAfter) {
					delay((group.retryAfter - System.currentTimeMillis()).coerceAtLeast(0L))
					cooling = false
				}
				Card(Modifier.fillMaxWidth()) {
					Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
						Text(stringResource(R.string.tmk_checks_title_count, group.source.getTitle(context), group.titles.size),
							style = MaterialTheme.typography.titleMedium)
						val last = if (group.lastSuccess > 0L) format.format(Date(group.lastSuccess)) else "—"
						Text(stringResource(R.string.tmk_checks_last, last), style = MaterialTheme.typography.bodySmall)
						when {
							group.needsVerification -> Text(stringResource(R.string.tmk_checks_verify))
							cooling -> Text(stringResource(R.string.tmk_checks_wait, format.format(Date(group.retryAfter))))
						}
						Row {
							TextButton(onClick = { expanded = if (open) null else name }) {
								Text(stringResource(if (open) R.string.collapse else R.string.expand))
							}
							if (group.needsVerification) {
								TextButton(onClick = { onBrowse(group) }) { Text(stringResource(R.string.tmk_checks_open)) }
							} else {
								TextButton(enabled = !cooling && state.enabled && !state.running, onClick = { onRetry(group) }) {
									Text(stringResource(R.string.retry_failed))
								}
							}
						}
					}
				}
			}
			if (open) items(group.titles, key = { "issue/${it.manga.id}" }, contentType = { "issue" }) { item ->
				CheckTitle(item, stringResource(checkReason(item.lastError)), onDetails)
			}
		}
		item("all") {
			TextButton(onClick = { showAll = !showAll }) {
				Text(stringResource(R.string.tmk_checks_all) + " · " + stringResource(if (showAll) R.string.collapse else R.string.expand))
			}
		}
		if (showAll) items(state.titles, key = { it.manga.id }, contentType = { "title" }) { item ->
			val time = item.lastCheckTime?.let { format.format(Date(it.toEpochMilli())) } ?: stringResource(R.string.never)
			CheckTitle(item, stringResource(R.string.tmk_checks_detail, item.manga.source.getTitle(context), time), onDetails)
		}
	}
}

@Composable
private fun CheckTitle(item: TrackDebugItem, subtitle: String, onDetails: (TrackDebugItem) -> Unit) {
	Column(Modifier.fillMaxWidth().clickable { onDetails(item) }.padding(horizontal = 12.dp, vertical = 6.dp)) {
		Text(item.manga.title, style = MaterialTheme.typography.titleSmall)
		Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}
