package org.koitharu.kotatsu.main.ui.dashboard

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.history.domain.model.MangaWithHistory
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.KurohaTheme

@AndroidEntryPoint
class HomeFragment : Fragment() {

	private val viewModel: DashboardViewModel by viewModels()

	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) =
		ComposeView(requireContext()).apply {
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				val resume by viewModel.resume.collectAsState()
				val recentlyAdded by viewModel.recentlyAdded.collectAsState()
				KurohaTheme {
					HomeScreen(
						resume = resume,
						recentlyAdded = recentlyAdded,
						openDetails = { router.openDetails(it) },
						openReader = { router.openReader(it) },
						reviewLinks = viewModel::reviewLinks,
						addTitles = { router.showFavoriteDialog(it) },
						openHistory = { router.openHistory() },
						openLibrary = { router.openFavorites() },
						openBrowse = { router.openSourcesCatalog() },
						openSettings = { router.openSettings() },
					)
				}
			}
		}
}

@Composable
private fun HomeScreen(
	resume: List<MangaWithHistory>,
	recentlyAdded: List<Manga>,
	openDetails: (Manga) -> Unit,
	openReader: (Manga) -> Unit,
	reviewLinks: suspend (List<Uri>) -> LinkReview,
	addTitles: (List<Manga>) -> Unit,
	openHistory: () -> Unit,
	openLibrary: () -> Unit,
	openBrowse: () -> Unit,
	openSettings: () -> Unit,
) {
	var addOpen by rememberSaveable { mutableStateOf(false) }

	DashboardContent {
		item("home") {
			DashboardHeading(R.string.home) {
				IconButton(onClick = openSettings) {
					Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
				}
				FilledDashboardAction(R.drawable.ic_add, R.string.tomeki_add_to_library) { addOpen = true }
			}
		}
		if (resume.isNotEmpty()) {
			item("resume") {
				DashboardSection(R.string.continue_reading, R.string.history, openHistory)
			}
			items(resume, key = { "resume-${it.manga.id}" }) { entry ->
				Surface(
					shape = MaterialTheme.shapes.medium,
					color = MaterialTheme.colorScheme.inverseSurface,
					contentColor = MaterialTheme.colorScheme.inverseOnSurface,
				) {
					Row(
						modifier = Modifier.fillMaxWidth().padding(12.dp),
						horizontalArrangement = Arrangement.spacedBy(12.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						DashboardCover(entry.manga, width = 64.dp)
						Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
							Text(
								entry.manga.title,
								style = MaterialTheme.typography.titleLarge,
								maxLines = 2,
								overflow = TextOverflow.Ellipsis,
							)
							Text(stringResource(R.string.tomeki_saved_page, entry.history.page + 1))
							Button(onClick = { openReader(entry.manga) }) {
								Text(stringResource(R.string._continue))
							}
						}
					}
				}
			}
		}
		if (recentlyAdded.isNotEmpty()) {
			item("recent") {
				DashboardSection(R.string.recently_added, R.string.library, openLibrary)
			}
			items(recentlyAdded, key = { "recent-${it.id}" }) { manga ->
				DashboardTitleRow(manga, onClick = { openDetails(manga) })
			}
		}
		if (recentlyAdded.isEmpty() && resume.isEmpty()) {
			item("empty") {
				DashboardSection(R.string.tomeki_empty_library, R.string.tomeki_browse, openBrowse)
			}
		}
	}

	if (addOpen) {
		LinkIntakeDialog(
			reviewLinks = reviewLinks,
			addTitles = addTitles,
			openExisting = openDetails,
			close = { addOpen = false },
		)
	}
}

@Composable
internal fun DashboardContent(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
	Surface(
		modifier = Modifier.fillMaxSize(),
		color = MaterialTheme.colorScheme.background,
		contentColor = MaterialTheme.colorScheme.onBackground,
	) {
		Box(contentAlignment = Alignment.TopCenter) {
			LazyColumn(
				modifier = Modifier.widthIn(max = 760.dp).fillMaxSize()
					.nestedScroll(rememberNestedScrollInteropConnection()),
				verticalArrangement = Arrangement.spacedBy(10.dp),
				contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 24.dp),
				content = content,
			)
		}
	}
}
