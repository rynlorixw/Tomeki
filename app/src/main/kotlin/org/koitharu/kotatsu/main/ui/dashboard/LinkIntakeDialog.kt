package org.koitharu.kotatsu.main.ui.dashboard

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.util.runCatchingCancellable

private const val MAX_LINKS = 100

@Composable
internal fun LinkIntakeDialog(
	reviewLinks: suspend (List<Uri>) -> LinkReview,
	addTitles: (List<Manga>) -> Unit,
	openExisting: (Manga) -> Unit,
	close: () -> Unit,
) {
	var input by rememberSaveable { mutableStateOf("") }
	var submitted by rememberSaveable { mutableStateOf(false) }
	var result by remember { mutableStateOf<Result<LinkReview>?>(null) }
	val links = remember(input) { input.split(Regex("\\s+")).filter(String::isNotBlank).distinct() }
	val parsed = remember(links) {
		links.take(MAX_LINKS).map { url ->
			Uri.parse(url).takeIf {
				(it.scheme.equals("https", ignoreCase = true) || it.scheme.equals("http", ignoreCase = true)) &&
					!it.host.isNullOrBlank() && it.encodedUserInfo == null
			}
		}
	}
	LaunchedEffect(submitted) {
		if (submitted) {
			result = runCatchingCancellable { reviewLinks(parsed.filterNotNull()) }
		} else {
			result = null
		}
	}

	val review = result?.getOrNull()
	val fresh = review?.titles.orEmpty().filterNot { it.id in review?.existingIds.orEmpty() }

	AlertDialog(
		onDismissRequest = close,
		title = { Text(stringResource(if (submitted) R.string.tomeki_review_link else R.string.tomeki_add_to_library)) },
		text = {
			when {
				!submitted -> {
					OutlinedTextField(
						value = input,
						onValueChange = { input = it },
						label = { Text(stringResource(R.string.tomeki_series_link)) },
						modifier = Modifier.fillMaxWidth(),
						minLines = 3,
						maxLines = 6,
						isError = links.size > MAX_LINKS || parsed.any { it == null },
						supportingText = {
							Text(stringResource(R.string.tomeki_link_input_hint, MAX_LINKS))
						},
					)
				}
				result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
				review == null -> Text(stringResource(R.string.tomeki_link_review_failed))
				else -> {
					LazyColumn(
						Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.45f).dp),
						verticalArrangement = Arrangement.spacedBy(8.dp),
					) {
						items(review.titles, key = { it.id }) { manga ->
							Column {
								Text(manga.title, style = MaterialTheme.typography.titleMedium)
								if (manga.id in review.existingIds) {
									TextButton(onClick = {
										close()
										openExisting(manga)
									}) {
										Text(stringResource(R.string.tomeki_open_existing))
									}
								}
							}
						}
						if (review.unresolved.isNotEmpty()) {
							item { Text(stringResource(R.string.tomeki_unresolved_links, review.unresolved.size)) }
							items(review.unresolved) { link ->
								Text(link, maxLines = 2, overflow = TextOverflow.Ellipsis)
							}
						}
					}
				}
			}
		},
		confirmButton = {
			if (submitted) {
				Button(enabled = fresh.isNotEmpty(), onClick = {
					close()
					addTitles(fresh)
				}) {
					Text(stringResource(R.string.add))
				}
			} else {
				Button(
					enabled = links.isNotEmpty() && links.size <= MAX_LINKS && parsed.all { it != null },
					onClick = { submitted = true },
				) {
					Text(stringResource(R.string.tomeki_review_link))
				}
			}
		},
		dismissButton = {
			TextButton(onClick = { if (submitted) submitted = false else close() }) {
				Text(stringResource(if (submitted) R.string.tomeki_edit_links else R.string.cancel))
			}
		},
	)
}
