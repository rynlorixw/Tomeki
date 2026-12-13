package org.koitharu.kotatsu.reader.ui.colorfilter

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.observeEvent
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.reader.domain.ReaderColorFilter
import org.koitharu.kotatsu.settings.compose.KurohaTheme
import org.koitharu.kotatsu.settings.compose.SettingsSwitch
import org.koitharu.kotatsu.settings.compose.groupItemShape
import javax.inject.Inject
import kotlin.math.roundToInt

@AndroidEntryPoint
class ColorFilterConfigActivity : AppCompatActivity() {

	@Inject
	lateinit var coil: ImageLoader

	private val viewModel: ColorFilterConfigViewModel by viewModels()
	private var showSaveDialogState by mutableStateOf(false)

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		onBackPressedDispatcher.addCallback(ColorFilterConfigBackPressedDispatcher(this, viewModel))
		viewModel.onDismiss.observeEvent(this) {
			finishAfterTransition()
		}
		setContentView(
			ComposeView(this).apply {
				setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
				setContent {
					KurohaTheme {
						val colorFilter by viewModel.colorFilter.collectAsState()
						val isLoading by viewModel.isLoading.collectAsState()
						ColorFilterScreen(
							preview = viewModel.preview,
							imageLoader = coil,
							colorFilter = colorFilter,
							isLoading = isLoading,
							showSaveDialog = showSaveDialogState,
							onDismissSaveDialog = { showSaveDialogState = false },
							onBack = { onBackPressedDispatcher.onBackPressed() },
							onReset = { viewModel.reset() },
							onDone = { showSaveDialogState = true },
							onSaveThisManga = {
								showSaveDialogState = false
								viewModel.save()
							},
							onSaveGlobally = {
								showSaveDialogState = false
								viewModel.saveGlobally()
							},
							onInvertChanged = viewModel::setInversion,
							onGrayscaleChanged = viewModel::setGrayscale,
							onBookEffectChanged = viewModel::setBookEffect,
							onBrightnessChanged = viewModel::setBrightness,
							onContrastChanged = viewModel::setContrast,
						)
					}
				}
			},
		)
	}

	fun showSaveConfirmation() {
		showSaveDialogState = true
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColorFilterScreen(
	preview: MangaPage,
	imageLoader: ImageLoader,
	colorFilter: ReaderColorFilter?,
	isLoading: Boolean,
	showSaveDialog: Boolean,
	onDismissSaveDialog: () -> Unit,
	onBack: () -> Unit,
	onReset: () -> Unit,
	onDone: () -> Unit,
	onSaveThisManga: () -> Unit,
	onSaveGlobally: () -> Unit,
	onInvertChanged: (Boolean) -> Unit,
	onGrayscaleChanged: (Boolean) -> Unit,
	onBookEffectChanged: (Boolean) -> Unit,
	onBrightnessChanged: (Float) -> Unit,
	onContrastChanged: (Float) -> Unit,
) {
	if (showSaveDialog) {
		AlertDialog(
			onDismissRequest = onDismissSaveDialog,
			title = { Text(stringResource(R.string.apply)) },
			text = { Text(stringResource(R.string.color_correction_apply_text)) },
			confirmButton = {
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					TextButton(onClick = onDismissSaveDialog) {
						Text(stringResource(android.R.string.cancel))
					}
					TextButton(onClick = onSaveGlobally) {
						Text(stringResource(R.string.globally))
					}
					Button(onClick = onSaveThisManga) {
						Text(stringResource(R.string.this_manga))
					}
				}
			},
		)
	}

	val cs = MaterialTheme.colorScheme
	Scaffold(
		containerColor = cs.surface,
		topBar = {
			TopAppBar(
				colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
				navigationIcon = {
					FilledTonalIconButton(
						onClick = onBack,
						colors = IconButtonDefaults.filledTonalIconButtonColors(
							containerColor = cs.surfaceContainerHigh,
							contentColor = cs.onSurface,
						),
						modifier = Modifier.padding(start = 8.dp),
					) {
						Icon(
							painter = painterResource(R.drawable.ic_close),
							contentDescription = stringResource(R.string.close),
						)
					}
				},
				title = {
					Text(
						text = stringResource(R.string.color_correction),
						style = MaterialTheme.typography.titleLarge,
						fontWeight = FontWeight.SemiBold,
					)
				},
				actions = {
					TextButton(
						onClick = onReset,
						enabled = !isLoading && colorFilter != null,
					) {
						Text(stringResource(R.string.reset))
					}
					Button(
						onClick = onDone,
						enabled = !isLoading,
						contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
						modifier = Modifier.padding(end = 12.dp),
					) {
						Text(stringResource(R.string.done))
					}
				},
			)
		},
	) { innerPadding ->
		BoxWithConstraints(
			modifier = Modifier
				.fillMaxSize()
				.padding(innerPadding)
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 16.dp, vertical = 12.dp),
		) {
			val isWide = maxWidth >= 600.dp
			if (isWide) {
				Row(
					horizontalArrangement = Arrangement.spacedBy(20.dp),
					verticalAlignment = Alignment.Top,
					modifier = Modifier.fillMaxWidth(),
				) {
					PreviewComparison(
						preview = preview,
						imageLoader = imageLoader,
						colorFilter = colorFilter,
						modifier = Modifier.weight(1f),
					)
					ControlsColumn(
						colorFilter = colorFilter,
						enabled = !isLoading,
						onInvertChanged = onInvertChanged,
						onGrayscaleChanged = onGrayscaleChanged,
						onBookEffectChanged = onBookEffectChanged,
						onBrightnessChanged = onBrightnessChanged,
						onContrastChanged = onContrastChanged,
						modifier = Modifier.weight(1f),
					)
				}
			} else {
				Column(
					verticalArrangement = Arrangement.spacedBy(16.dp),
					modifier = Modifier.fillMaxWidth(),
				) {
					PreviewComparison(
						preview = preview,
						imageLoader = imageLoader,
						colorFilter = colorFilter,
						modifier = Modifier.fillMaxWidth(),
					)
					ControlsColumn(
						colorFilter = colorFilter,
						enabled = !isLoading,
						onInvertChanged = onInvertChanged,
						onGrayscaleChanged = onGrayscaleChanged,
						onBookEffectChanged = onBookEffectChanged,
						onBrightnessChanged = onBrightnessChanged,
						onContrastChanged = onContrastChanged,
						modifier = Modifier.fillMaxWidth(),
					)
				}
			}
		}
	}
}

@Composable
private fun PreviewComparison(
	preview: MangaPage,
	imageLoader: ImageLoader,
	colorFilter: ReaderColorFilter?,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val cs = MaterialTheme.colorScheme
	val request = remember(preview) {
		ImageRequest.Builder(context)
			.data(preview)
			.mangaSourceExtra(preview.source)
			.build()
	}
	val composeFilter: ColorFilter? = remember(colorFilter) {
		colorFilter?.toColorFilter()?.asComposeColorFilter()
	}
	Row(
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(10.dp),
		modifier = modifier,
	) {
		PreviewCard(
			request = request,
			imageLoader = imageLoader,
			colorFilter = null,
			modifier = Modifier.weight(1f),
		)
		Box(
			contentAlignment = Alignment.Center,
			modifier = Modifier
				.size(32.dp)
				.clip(CircleShape)
				.background(cs.surfaceContainerHighest),
		) {
			Icon(
				painter = painterResource(R.drawable.ic_arrow_forward),
				contentDescription = null,
				tint = cs.onSurfaceVariant,
				modifier = Modifier.size(18.dp),
			)
		}
		PreviewCard(
			request = request,
			imageLoader = imageLoader,
			colorFilter = composeFilter,
			modifier = Modifier.weight(1f),
		)
	}
}

@Composable
private fun PreviewCard(
	request: ImageRequest,
	imageLoader: ImageLoader,
	colorFilter: ColorFilter?,
	modifier: Modifier = Modifier,
) {
	Surface(
		shape = RoundedCornerShape(20.dp),
		color = MaterialTheme.colorScheme.surfaceContainerHigh,
		modifier = modifier.aspectRatio(9f / 14f),
	) {
		AsyncImage(
			model = request,
			imageLoader = imageLoader,
			contentDescription = null,
			contentScale = ContentScale.Crop,
			colorFilter = colorFilter,
			modifier = Modifier.fillMaxSize(),
		)
	}
}

@Composable
private fun ControlsColumn(
	colorFilter: ReaderColorFilter?,
	enabled: Boolean,
	onInvertChanged: (Boolean) -> Unit,
	onGrayscaleChanged: (Boolean) -> Unit,
	onBookEffectChanged: (Boolean) -> Unit,
	onBrightnessChanged: (Float) -> Unit,
	onContrastChanged: (Float) -> Unit,
	modifier: Modifier = Modifier,
) {
	val isInverted = colorFilter?.isInverted == true
	val isGrayscale = colorFilter?.isGrayscale == true
	val isBook = colorFilter?.isBookBackground == true
	val brightness = colorFilter?.brightness ?: 0f
	val contrast = colorFilter?.contrast ?: 0f

	Column(
		verticalArrangement = Arrangement.spacedBy(12.dp),
		modifier = modifier,
	) {
		Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
			SwitchRow(
				title = stringResource(R.string.invert_colors),
				checked = isInverted,
				enabled = enabled,
				shape = groupItemShape(0, 3),
				onCheckedChange = onInvertChanged,
			)
			SwitchRow(
				title = stringResource(R.string.grayscale),
				checked = isGrayscale,
				enabled = enabled,
				shape = groupItemShape(1, 3),
				onCheckedChange = onGrayscaleChanged,
			)
			SwitchRow(
				title = stringResource(R.string.book_effect),
				checked = isBook,
				enabled = enabled,
				shape = groupItemShape(2, 3),
				onCheckedChange = onBookEffectChanged,
			)
		}

		Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
			SliderRow(
				title = stringResource(R.string.brightness),
				value = brightness,
				enabled = enabled,
				shape = groupItemShape(0, 2),
				onValueChange = onBrightnessChanged,
			)
			SliderRow(
				title = stringResource(R.string.contrast),
				value = contrast,
				enabled = enabled,
				shape = groupItemShape(1, 2),
				onValueChange = onContrastChanged,
			)
		}
		Spacer(Modifier.height(8.dp))
	}
}

@Composable
private fun SwitchRow(
	title: String,
	checked: Boolean,
	enabled: Boolean,
	shape: Shape,
	onCheckedChange: (Boolean) -> Unit,
) {
	Surface(
		shape = shape,
		color = MaterialTheme.colorScheme.surfaceContainer,
		modifier = Modifier
			.fillMaxWidth()
			.clip(shape)
			.clickable(enabled = enabled) { onCheckedChange(!checked) },
	) {
		Row(
			verticalAlignment = Alignment.CenterVertically,
			modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
		) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleMedium,
				modifier = Modifier.weight(1f),
			)
			Spacer(Modifier.width(12.dp))
			SettingsSwitch(
				checked = checked,
				onCheckedChange = onCheckedChange,
				enabled = enabled,
			)
		}
	}
}

@Composable
private fun SliderRow(
	title: String,
	value: Float,
	enabled: Boolean,
	shape: Shape,
	onValueChange: (Float) -> Unit,
) {
	val cs = MaterialTheme.colorScheme
	val percent = ((value + 1f) * 100f).roundToInt()
	Surface(
		shape = shape,
		color = cs.surfaceContainer,
		modifier = Modifier.fillMaxWidth(),
	) {
		Column(
			modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
		) {
			Row(
				verticalAlignment = Alignment.CenterVertically,
				modifier = Modifier.fillMaxWidth(),
			) {
				Text(
					text = title,
					style = MaterialTheme.typography.titleMedium,
					modifier = Modifier.weight(1f),
				)
				Surface(
					shape = CircleShape,
					color = cs.secondaryContainer,
					contentColor = cs.onSecondaryContainer,
				) {
					Text(
						text = "$percent%",
						style = MaterialTheme.typography.labelMedium,
						fontWeight = FontWeight.SemiBold,
						modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
					)
				}
			}
			Spacer(Modifier.height(4.dp))
			Slider(
				value = value.coerceIn(-1f, 1f),
				onValueChange = onValueChange,
				valueRange = -1f..1f,
				enabled = enabled,
				modifier = Modifier.fillMaxWidth(),
			)
		}
	}
}
