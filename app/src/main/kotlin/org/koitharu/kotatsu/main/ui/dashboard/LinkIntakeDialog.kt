package org.koitharu.kotatsu.main.ui.dashboard

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.koitharu.kotatsu.core.ui.motion.pressFeedback
import org.koitharu.kotatsu.core.ui.motion.TomekiMotion
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable

private const val MAX_LINKS = 100

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkIntakeDialog(
	reviewLinks: suspend (List<Uri>) -> LinkReview,
	addTitles: (List<Manga>) -> Unit,
	openExisting: (Manga) -> Unit,
	close: () -> Unit,
	initial: String = "",
) {
	var input by rememberSaveable { mutableStateOf(initial) }
	val links = remember(input) { input.split(Regex("\\s+")).filter(String::isNotBlank).distinct() }
	val parsed = remember(links) {
		links.take(MAX_LINKS).map { url ->
			Uri.parse(url).takeIf {
				(it.scheme.equals("https", ignoreCase = true) || it.scheme.equals("http", ignoreCase = true)) &&
					!it.host.isNullOrBlank() && it.encodedUserInfo == null
			}
		}
	}
	// The sheet owns this short back stack. Leaving review cancels pending requests.
	ModalBottomSheet(
		onDismissRequest = close,
		sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
		containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
	) {
		val nav = rememberNavController()
		NavHost(
			navController = nav,
			startDestination = "edit",
			modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
			enterTransition = { fadeIn(tween(TomekiMotion.SELECTION)) +
				slideInHorizontally(tween(TomekiMotion.SCREEN)) { it / 12 } },
			exitTransition = { fadeOut(tween(TomekiMotion.PRESS)) +
				slideOutHorizontally(tween(TomekiMotion.SCREEN)) { -it / 12 } },
			popEnterTransition = { fadeIn(tween(TomekiMotion.SELECTION)) +
				slideInHorizontally(tween(TomekiMotion.SCREEN)) { -it / 12 } },
			popExitTransition = { fadeOut(tween(TomekiMotion.PRESS)) +
				slideOutHorizontally(tween(TomekiMotion.SCREEN)) { it / 12 } },
		) {
			composable("edit") {
				val valid = links.size <= MAX_LINKS && parsed.all { it != null }
				Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
					Text(stringResource(R.string.tomeki_add_to_library), style = MaterialTheme.typography.headlineSmall)
					OutlinedTextField(
						value = input,
						onValueChange = { input = it },
						label = { Text(stringResource(R.string.tomeki_series_link)) },
						modifier = Modifier.fillMaxWidth(),
						minLines = 3,
						maxLines = 6,
						isError = !valid,
						supportingText = { Text(stringResource(R.string.tomeki_link_input_hint, MAX_LINKS)) },
					)
					Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
						TextButton(onClick = close, modifier = Modifier.pressFeedback()) {
							Text(stringResource(R.string.cancel))
						}
						Button(
							enabled = links.isNotEmpty() && valid,
							modifier = Modifier.pressFeedback(links.isNotEmpty() && valid),
							onClick = { nav.navigate("review") { launchSingleTop = true } },
						) { Text(stringResource(R.string.tomeki_review_link)) }
					}
				}
			}
			composable("review") {
				var result by remember { mutableStateOf<Result<LinkReview>?>(null) }
				LaunchedEffect(parsed) {
					result = runCatchingCancellable { reviewLinks(parsed.filterNotNull()) }
				}
				val review = result?.getOrNull()
				val fresh = remember(review) {
					review?.titles?.filterNot { it.id in review.existingIds }.orEmpty()
				}
				Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
					Text(stringResource(R.string.tomeki_review_link), style = MaterialTheme.typography.headlineSmall)
					AnimatedVisibility(visible = result == null, exit = fadeOut(tween(TomekiMotion.PRESS))) {
						LinearProgressIndicator(Modifier.fillMaxWidth())
					}
					if (review != null) {
						LazyColumn(
							Modifier.weight(1f, fill = false).heightIn(max = 420.dp),
							verticalArrangement = Arrangement.spacedBy(8.dp),
						) {
							items(review.titles, key = { it.id }, contentType = { "title" }) { manga ->
								Column {
									Text(manga.title, style = MaterialTheme.typography.titleMedium)
									if (manga.id in review.existingIds) {
										TextButton(onClick = { close(); openExisting(manga) }, modifier = Modifier.pressFeedback()) {
											Text(stringResource(R.string.tomeki_open_existing))
										}
									}
								}
							}
							if (review.unresolved.isNotEmpty()) {
								item(key = "unresolved", contentType = "header") {
									Text(stringResource(R.string.tomeki_unresolved_links, review.unresolved.size))
								}
								items(review.unresolved, key = { "link:$it" }, contentType = { "link" }) { link ->
									Text(link, maxLines = 2, overflow = TextOverflow.Ellipsis)
								}
							}
						}
					} else if (result != null) {
						Text(stringResource(R.string.tomeki_link_review_failed))
					}
					Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
						TextButton(onClick = { nav.popBackStack() }, modifier = Modifier.pressFeedback()) {
							Text(stringResource(R.string.tomeki_edit_links))
						}
						Button(
							enabled = fresh.isNotEmpty(),
							modifier = Modifier.pressFeedback(fresh.isNotEmpty()),
							onClick = { close(); addTitles(fresh) },
						) { Text(stringResource(R.string.add)) }
					}
				}
			}
		}
	}
}
