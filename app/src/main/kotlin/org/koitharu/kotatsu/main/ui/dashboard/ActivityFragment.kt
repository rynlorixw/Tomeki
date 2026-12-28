package org.koitharu.kotatsu.main.ui.dashboard

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import coil3.ImageLoader
import javax.inject.Inject
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import org.koitharu.kotatsu.stats.domain.WeeklyActivity
import org.koitharu.kotatsu.tracker.ui.feed.ActivityUpdates
import org.koitharu.kotatsu.tracker.ui.feed.ActivityUpdatesViewModel
import org.koitharu.kotatsu.tracker.ui.debug.TrackerDebugActivity
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@AndroidEntryPoint
class ActivityFragment : Fragment() {

	@Inject lateinit var coil: ImageLoader
	private val viewModel: DashboardViewModel by viewModels()
	private val checks: ActivityUpdatesViewModel by viewModels()

	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) =
		ComposeView(requireContext()).apply {
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				val activity by viewModel.activity.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
				val goal by viewModel.goal.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
				val finished by viewModel.recentlyFinished.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
				var editGoal by rememberSaveable { mutableStateOf(false) }

				KurohaTheme {
					DashboardContent {
						item("activity") {
							DashboardHeading(R.string.stats_activity) {
								FilledDashboardAction(R.drawable.ic_history, R.string.history) { router.openHistory() }
							}
						}
						item("chapter-checks") {
							ActivityUpdates(checks, coil,
								onReport = { startActivity(android.content.Intent(requireContext(), TrackerDebugActivity::class.java)) },
								onAll = { router.openMangaUpdates() },
								onTitle = { router.openDetails(it) },
							)
						}
						val summary = activity
						if (summary != null) {
							item("weekly") { WeeklyChart(summary) }
							item("streaks") {
								Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
									Streak(Modifier.weight(1f), R.string.tomeki_current_streak, summary.currentStreak)
									Streak(Modifier.weight(1f), R.string.tomeki_best_streak, summary.bestStreak)
								}
							}
						}
						item("goal") {
							WeeklyGoal(goal, summary?.chaptersPerWeek?.lastOrNull()?.second ?: 0) { editGoal = true }
						}
						if (finished.isNotEmpty()) {
							item("finished") {
								DashboardSection(R.string.tomeki_recently_finished, R.string.history) { router.openHistory() }
							}
							items(finished, key = { it.manga.id }) { item ->
								DashboardTitleRow(item.manga, coil, onClick = { router.openDetails(item.manga) })
							}
						}
						item("stats") {
							TextButton(onClick = { router.openStatistic() }) {
								Text(
									stringResource(R.string.reading_stats),
									color = MaterialTheme.colorScheme.onSurface,
								)
							}
						}
					}
					if (editGoal) {
						GoalDialog(goal, close = { editGoal = false }, save = viewModel::setGoal)
					}
				}
			}
		}
}

@Composable
private fun WeeklyChart(activity: WeeklyActivity) {
	val peak = (activity.chaptersPerWeek.maxOfOrNull { it.second } ?: 0).coerceAtLeast(1)
	val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
	val color = MaterialTheme.colorScheme.inverseOnSurface
	val bar = MaterialTheme.colorScheme.primary
	Surface(
		shape = MaterialTheme.shapes.medium,
		color = MaterialTheme.colorScheme.inverseSurface,
		contentColor = color,
	) {
		Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			Text(stringResource(R.string.tomeki_chapters_per_week), style = MaterialTheme.typography.titleMedium)
			Text(
				stringResource(R.string.tomeki_chapter_total, activity.chaptersPerWeek.sumOf { it.second }),
				style = MaterialTheme.typography.headlineSmall,
			)
			Row(
				modifier = Modifier.fillMaxWidth().height(90.dp),
				horizontalArrangement = Arrangement.spacedBy(6.dp),
				verticalAlignment = Alignment.Bottom,
			) {
				for ((index, week) in activity.chaptersPerWeek.withIndex()) {
					val (date, count) = week
					val spoken = "${date.format(format)}, " + stringResource(R.string.tomeki_chapter_total, count)
					Box(
						modifier = Modifier.weight(1f).height((90f * count / peak).coerceAtLeast(2f).dp)
							.clip(MaterialTheme.shapes.extraSmall)
							.background(if (index == activity.chaptersPerWeek.lastIndex) bar else color.copy(alpha = 0.56f))
							.semantics { contentDescription = spoken },
					)
				}
			}
		}
	}
}

@Composable
private fun Streak(modifier: Modifier, label: Int, count: Int) {
	Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.tertiaryContainer) {
		Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
			Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
			Text(pluralStringResource(R.plurals.tomeki_streak_days, count, count), style = MaterialTheme.typography.titleLarge)
		}
	}
}

@Composable
private fun WeeklyGoal(goal: Int, read: Int, onEdit: () -> Unit) {
	Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
		Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
			DashboardSection(R.string.tomeki_weekly_goal, R.string.tomeki_edit_goal, onEdit)
			if (goal > 0) {
				Text(stringResource(R.string.tomeki_goal_progress, read, goal), style = MaterialTheme.typography.bodyMedium)
				LinearProgressIndicator(
					progress = { (read.toFloat() / goal).coerceIn(0f, 1f) },
					modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
				)
			}
		}
	}
}

@Composable
private fun GoalDialog(current: Int, close: () -> Unit, save: (Int) -> Unit) {
	var value by rememberSaveable(current) { mutableStateOf(current.takeIf { it > 0 }?.toString().orEmpty()) }
	val chapters = value.toIntOrNull()?.takeIf { it in 1..999 }
	AlertDialog(
		onDismissRequest = close,
		title = { Text(stringResource(R.string.tomeki_weekly_goal)) },
		text = {
			OutlinedTextField(
				value,
				onValueChange = { if (it.length <= 3 && it.all(Char::isDigit)) value = it },
				label = { Text(stringResource(R.string.tomeki_goal_target)) },
				keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
				singleLine = true,
			)
		},
		confirmButton = {
			Button(enabled = chapters != null, onClick = {
				chapters?.let(save)
				close()
			}) {
				Text(stringResource(R.string.save))
			}
		},
		dismissButton = {
			TextButton(onClick = {
				if (current > 0) save(0)
				close()
			}) {
				Text(stringResource(if (current > 0) R.string.tomeki_goal_off else R.string.cancel))
			}
		},
	)
}
