package org.koitharu.kotatsu.settings.sources

import android.app.Dialog
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.core.parser.rust.KurohaRepoStatus
import org.koitharu.kotatsu.core.parser.rust.KurohaSourcesManager
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import javax.inject.Inject

@Composable
fun SourceRepoActivationDialog(
	initialUrl: String,
	status: KurohaRepoStatus,
	onActivate: (String) -> Unit,
	onDismiss: () -> Unit,
) {
	var url by remember(initialUrl) {
		mutableStateOf(initialUrl.ifBlank { KurohaSourcesManager.DEFAULT_REPO_URL })
	}

	AlertDialog(
		onDismissRequest = { if (!status.isLoading) onDismiss() },
		title = {
			Text(
				text = if (status.isActivated) "Source Repository" else "Activate Source Repository",
				style = MaterialTheme.typography.headlineSmall,
			)
		},
		text = {
			Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
				Text(
					text = "Tomeki ships without built-in manga sources. Verify and activate a signed source repository to browse and read.",
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				OutlinedTextField(
					value = url,
					onValueChange = { url = it },
					label = { Text("Repository URL") },
					singleLine = true,
					enabled = !status.isLoading,
					modifier = Modifier.fillMaxWidth(),
				)
				if (status.isLoading) {
					Row(
						verticalAlignment = Alignment.CenterVertically,
						modifier = Modifier.fillMaxWidth(),
					) {
						CircularProgressIndicator(
							modifier = Modifier.size(18.dp),
							strokeWidth = 2.dp,
						)
						Spacer(Modifier.width(10.dp))
						Text(
							text = "Verifying Ed25519 signature…",
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
				} else if (!status.lastError.isNullOrBlank()) {
					Text(
						text = status.lastError,
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.error,
					)
				}
			}
		},
		confirmButton = {
			Button(
				onClick = { onActivate(url.trim()) },
				enabled = !status.isLoading && url.isNotBlank(),
			) {
				Text(if (status.isActivated) "Update" else "Activate")
			}
		},
		dismissButton = {
			TextButton(
				onClick = onDismiss,
				enabled = !status.isLoading,
			) {
				Text(if (status.isActivated) "Cancel" else "Not now")
			}
		},
	)
}

@AndroidEntryPoint
class SourceRepoActivationDialogFragment : DialogFragment() {

	@Inject
	lateinit var sourcesManager: KurohaSourcesManager

	@Inject
	lateinit var settings: org.koitharu.kotatsu.core.prefs.AppSettings

	override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
		val dialog = Dialog(requireContext(), android.R.style.Theme_Translucent_NoTitleBar)
		val composeView = ComposeView(requireContext()).apply {
			setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
			setContent {
				KurohaTheme {
					val status by sourcesManager.status.collectAsState()
					val scope = rememberCoroutineScope()
					SourceRepoActivationDialog(
						initialUrl = status.repoUrl,
						status = status,
						onActivate = { url ->
							scope.launch {
								val result = sourcesManager.activateFromUrl(url)
								result.onSuccess { count ->
									Toast.makeText(
										requireContext(),
										"Activated $count verified sources",
										Toast.LENGTH_SHORT,
									).show()
									dismissAllowingStateLoss()
								}
							}
						},
						onDismiss = {
							// Settings > Sources remains available for setup at any time.
							settings.isSourceSetupDeferred = true
							dismissAllowingStateLoss()
						},
					)
				}
			}
		}
		dialog.setContentView(composeView)
		return dialog
	}

	companion object {
		private const val TAG = "SourceRepoActivationDialog"

		fun show(fm: FragmentManager) {
			if (fm.isStateSaved || fm.findFragmentByTag(TAG) != null) return
			SourceRepoActivationDialogFragment().show(fm, TAG)
		}
	}
}
