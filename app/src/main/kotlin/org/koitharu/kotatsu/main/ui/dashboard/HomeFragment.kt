package org.koitharu.kotatsu.main.ui.dashboard

import org.koitharu.kotatsu.browser.BrowserActivity
import org.koitharu.kotatsu.settings.SettingsActivity
import org.koitharu.kotatsu.core.ui.motion.pressFeedback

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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import coil3.ImageLoader
import javax.inject.Inject
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.model.getLocalizedTitle
import androidx.compose.ui.platform.LocalContext
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.settings.compose.KurohaTheme

@AndroidEntryPoint
class HomeFragment : Fragment() {

	@Inject lateinit var coil: ImageLoader
	private val viewModel: DashboardViewModel by viewModels()

	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) =
		ComposeView(requireContext()).apply {
			id = R.id.compose_view
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				val resume by viewModel.resume.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
				val recentlyAdded by viewModel.recentlyAdded.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
				KurohaTheme {
					HomeScreen(
						loader = coil,
						resume = resume,
						recentlyAdded = recentlyAdded,
						openDetails = { router.openDetails(it) },
						openReader = { router.openReader(it) },
						reviewLinks = viewModel::reviewLinks,
						addTitles = { router.showFavoriteDialog(it) },
						openHistory = { router.openHistory() },
						openLibrary = { router.openFavorites() },
						openBrowse = { startActivity(android.content.Intent(requireContext(), BrowserActivity::class.java).putExtra(BrowserActivity.SMART, true)) },
						openBackup = { startActivity(android.content.Intent(requireContext(), SettingsActivity::class.java).setAction("com.tomeki.reader.BACKUP")) },
						openSettings = { router.openSettings() },
					)
				}
			}
		}
}

@Composable
private fun HomeScreen(
	loader: ImageLoader,
	resume: List<ResumeEntry>,
	recentlyAdded: List<Manga>,
	openDetails: (Manga) -> Unit,
	openReader: (Manga) -> Unit,
	reviewLinks: suspend (List<Uri>) -> LinkReview,
	addTitles: (List<Manga>) -> Unit,
	openHistory: () -> Unit,
	openLibrary: () -> Unit,
	openBrowse: () -> Unit,
	openBackup: () -> Unit,
	openSettings: () -> Unit,
) {
	var addOpen by rememberSaveable { mutableStateOf(false) }

	DashboardContent {
		item(key = "home", contentType = "heading") {
			DashboardHeading(R.string.home) {
				IconButton(modifier = Modifier.pressFeedback(), onClick = openSettings) {
					Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
				}
				FilledDashboardAction(R.drawable.ic_add, R.string.tomeki_add_to_library) { addOpen = true }
			}
		}
		if (resume.isNotEmpty()) {
			item(key = "resume", contentType = "section") {
				DashboardSection(R.string.continue_reading, R.string.history, openHistory)
			}
			items(resume, key = { "resume-${it.book.manga.id}" }, contentType = { "resume" }) { (entry, chapter) ->
				Surface(
					shape = MaterialTheme.shapes.medium,
					color = MaterialTheme.colorScheme.surfaceContainerHigh,
					contentColor = MaterialTheme.colorScheme.onSurface,
				) {
					Row(
						modifier = Modifier.fillMaxWidth().padding(12.dp),
						horizontalArrangement = Arrangement.spacedBy(12.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						DashboardCover(entry.manga, width = 64.dp, loader = loader)
						Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
							Text(
								entry.manga.title,
								style = MaterialTheme.typography.titleLarge,
								maxLines = 2,
								overflow = TextOverflow.Ellipsis,
							)
							val page = stringResource(R.string.tomeki_saved_page, entry.history.page + 1)
							val subtitle = chapter?.getLocalizedTitle(LocalContext.current.resources)
							Text(
								text = if (subtitle != null) stringResource(R.string.tmk_resume_chapter_page, subtitle, page) else page,
								style = MaterialTheme.typography.bodyMedium,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
							)
							Button(modifier = Modifier.pressFeedback(), onClick = { openReader(entry.manga) }) {
								Text(stringResource(R.string._continue))
							}
						}
					}
				}
			}
		}
		if (recentlyAdded.isNotEmpty()) {
			item(key = "recent", contentType = "section") {
				DashboardSection(R.string.recently_added, R.string.library, openLibrary)
			}
			items(recentlyAdded, key = { "recent-${it.id}" }, contentType = { "title" }) { manga ->
				DashboardTitleRow(manga, loader, onClick = { openDetails(manga) })
			}
		}
		if (recentlyAdded.isEmpty() && resume.isEmpty()) {
			item(key = "empty", contentType = "section") {
				Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(stringResource(R.string.empty_shelf_title), style = MaterialTheme.typography.headlineSmall)
					Text(stringResource(R.string.empty_shelf_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
					Button(onClick = openBrowse) { Text(stringResource(R.string.find_title)) }
					androidx.compose.material3.TextButton(onClick = { addOpen = true }) { Text(stringResource(R.string.paste_links)) }
					androidx.compose.material3.TextButton(onClick = openBackup) { Text(stringResource(R.string.backup_restore)) }
				}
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
