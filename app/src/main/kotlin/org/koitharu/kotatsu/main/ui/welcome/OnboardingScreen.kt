package org.koitharu.kotatsu.main.ui.welcome

import android.graphics.Matrix
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.absoluteValue
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import kotlinx.coroutines.launch
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.model.titleResId
import org.koitharu.kotatsu.core.prefs.ColorScheme
import org.koitharu.kotatsu.core.util.ext.getDisplayName
import org.koitharu.kotatsu.filter.ui.model.FilterProperty
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.settings.compose.ColorSchemePickerRow
import org.koitharu.kotatsu.settings.compose.PillSegmentedToggle
import org.koitharu.kotatsu.settings.compose.SettingsSwitch
import java.util.Locale

private const val PAGE_COUNT = 5
private const val SYNC_PAGE = 3
private val PAGE_EASING = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val PAGE_TRANSITION_SPEC = tween<Float>(durationMillis = 320, easing = PAGE_EASING)
private val CARD_SHAPE = RoundedCornerShape(24.dp)
private val GROUP_TOP_SHAPE = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 8.dp, bottomEnd = 8.dp)
private val GROUP_MID_SHAPE = RoundedCornerShape(8.dp)
private val GROUP_BOTTOM_SHAPE = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 24.dp, bottomEnd = 24.dp)

/**
 * Signature Kuroha scalloped M3 Expressive badge shape (8-petal soft cookie matching the splash emblem).
 */
private val ScallopedBadgeShape: Shape = GenericShape { size, _ ->
	val poly = RoundedPolygon.star(
		numVerticesPerRadius = 8,
		radius = 1f,
		innerRadius = 0.78f,
		rounding = CornerRounding(0.28f),
		innerRounding = CornerRounding(0.28f),
	)
	val bounds = poly.calculateBounds()
	val sx = size.width / (bounds[2] - bounds[0]).coerceAtLeast(0.001f)
	val sy = size.height / (bounds[3] - bounds[1]).coerceAtLeast(0.001f)
	val matrix = Matrix().apply {
		setTranslate(-bounds[0], -bounds[1])
		postScale(sx, sy)
	}
	val androidPath = poly.toPath()
	androidPath.transform(matrix)
	addPath(androidPath.asComposePath())
}

data class OnboardingPermissions(
	val hasInstall: Boolean,
	val hasNotifications: Boolean,
	val hasBattery: Boolean,
)

data class OnboardingActions(
	val onThemeChange: (Int) -> Unit,
	val onColorSchemeChange: (String) -> Unit,
	val onAmoledChange: (Boolean) -> Unit,
	val onSelectDestination: () -> Unit,
	val onPermissionInstall: () -> Unit,
	val onPermissionNotifications: () -> Unit,
	val onPermissionBattery: () -> Unit,
	val onSignInGoogle: () -> Unit,
	val onRestoreKuroha: () -> Unit,
	val onRestoreMihon: () -> Unit,
	val onLocaleToggle: (Locale, Boolean) -> Unit,
	val onTypeToggle: (ContentType, Boolean) -> Unit,
	val onOpenExtensions: () -> Unit,
	val onOpenExtensionStores: () -> Unit,
	val onPrivateInstallChange: (Boolean) -> Unit,
	val onSkip: () -> Unit,
	val onFinish: () -> Unit,
)

@Composable
fun OnboardingScreen(
	selectedTheme: Int,
	selectedColorScheme: ColorScheme,
	isAmoledEnabled: Boolean,
	isPrivateInstallEnabled: Boolean,
	storageSummary: String?,
	signedInEmail: String?,
	isLoading: Boolean,
	permissions: OnboardingPermissions,
	syncStepDone: Int,
	locales: FilterProperty<Locale>,
	types: FilterProperty<ContentType>,
	actions: OnboardingActions,
) {
	val pagerState = rememberPagerState(pageCount = { PAGE_COUNT })
	val scope = rememberCoroutineScope()

	LaunchedEffect(syncStepDone) {
		if (syncStepDone > 0 && pagerState.currentPage == SYNC_PAGE) {
			pagerState.animateScrollToPage(SYNC_PAGE + 1, animationSpec = PAGE_TRANSITION_SPEC)
		}
	}

	val isFirstPage by remember { derivedStateOf { pagerState.currentPage == 0 } }
	val isLastPage by remember { derivedStateOf { pagerState.currentPage == PAGE_COUNT - 1 } }
	val backEnabled by remember { derivedStateOf { pagerState.currentPage > 0 } }

	var backProgress by remember { mutableFloatStateOf(0f) }
	var isBackFromLeftEdge by remember { mutableStateOf(true) }
	val backPreview by animateFloatAsState(
		targetValue = backProgress,
		animationSpec = spring(stiffness = Spring.StiffnessHigh),
		label = "backPreview",
	)

	PredictiveBackHandler(enabled = backEnabled) { events ->
		try {
			events.collect { event ->
				isBackFromLeftEdge = event.swipeEdge == BackEventCompat.EDGE_LEFT
				backProgress = event.progress
			}
			pagerState.animateScrollToPage(pagerState.currentPage - 1, animationSpec = PAGE_TRANSITION_SPEC)
		} finally {
			backProgress = 0f
		}
	}

	Surface(
		modifier = Modifier.fillMaxSize(),
		color = MaterialTheme.colorScheme.surface,
	) {
		val backModifier = if (backPreview > 0f) {
			Modifier.graphicsLayer {
				val p = backPreview
				scaleX = 1f - 0.08f * p
				scaleY = scaleX
				translationX = (if (isBackFromLeftEdge) 1f else -1f) * 8.dp.toPx() * p
				transformOrigin = TransformOrigin(if (isBackFromLeftEdge) 1f else 0f, 0.5f)
				shape = RoundedCornerShape(28.dp * p)
				clip = true
			}
		} else {
			Modifier
		}
		Box(
			modifier = Modifier
				.fillMaxSize()
				.then(backModifier),
		) {
			Column(
				modifier = Modifier
					.fillMaxSize()
					.windowInsetsPadding(WindowInsets.statusBars)
					.windowInsetsPadding(WindowInsets.navigationBars),
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				// Top M3E Brand & Step Pill Header
				Row(
					modifier = Modifier
						.widthIn(max = 560.dp)
						.fillMaxWidth()
						.padding(horizontal = 20.dp, vertical = 12.dp),
					horizontalArrangement = Arrangement.SpaceBetween,
					verticalAlignment = Alignment.CenterVertically,
				) {
					Row(
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(8.dp),
					) {
						Surface(
							shape = ScallopedBadgeShape,
							color = MaterialTheme.colorScheme.primaryContainer,
							modifier = Modifier.size(32.dp),
						) {
							Box(contentAlignment = Alignment.Center) {
								Image(
									painter = painterResource(R.drawable.ic_launcher_monochrome),
									contentDescription = null,
									colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onPrimaryContainer),
									modifier = Modifier.size(20.dp),
								)
							}
						}
						Text(
							text = stringResource(R.string.app_name),
							style = MaterialTheme.typography.titleMedium,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.onSurface,
						)
					}
					TextButton(onClick = actions.onSkip) {
						Text(
							text = stringResource(R.string.onboarding_skip),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.SemiBold,
						)
					}
				}

				Box(
					modifier = Modifier
						.fillMaxWidth()
						.height(4.dp),
				) {
					if (isLoading) {
						LinearProgressIndicator(modifier = Modifier.fillMaxSize())
					}
				}

				HorizontalPager(
					state = pagerState,
					beyondViewportPageCount = PAGE_COUNT - 1,
					key = { it },
					modifier = Modifier
						.weight(1f)
						.fillMaxWidth(),
				) { pageIndex ->
					Box(
						modifier = Modifier
							.fillMaxSize()
							.graphicsLayer {
								val pageOffset = ((pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction)
									.absoluteValue
									.coerceIn(0f, 1f)
								val scale = 1f - 0.045f * pageOffset
								scaleX = scale
								scaleY = scale
								alpha = 1f - 0.35f * pageOffset
							},
						contentAlignment = Alignment.TopCenter,
					) {
						val heroIconRes = when (pageIndex) {
							0 -> R.drawable.ic_launcher_monochrome
							1 -> R.drawable.ic_appearance
							2 -> R.drawable.ic_folder_file
							3 -> R.drawable.ic_cloud_sync
							else -> R.drawable.ic_language
						}
						val titleRes = when (pageIndex) {
							0 -> R.string.onboarding_welcome_title
							1 -> R.string.onboarding_appearance_title
							2 -> R.string.onboarding_storage_title
							3 -> R.string.onboarding_login_title
							else -> R.string.onboarding_sources_title
						}
						val subtitleRes = when (pageIndex) {
							0 -> R.string.onboarding_welcome_subtitle
							1 -> R.string.onboarding_appearance_subtitle
							2 -> R.string.onboarding_storage_subtitle
							3 -> R.string.onboarding_login_subtitle
							else -> R.string.onboarding_sources_subtitle
						}

						Column(
							modifier = Modifier
								.widthIn(max = 560.dp)
								.fillMaxSize()
								.verticalScroll(rememberScrollState())
								.padding(horizontal = 20.dp, vertical = 12.dp),
							horizontalAlignment = Alignment.CenterHorizontally,
						) {
							if (pageIndex == 0) {
								var appeared by remember { mutableStateOf(false) }
								LaunchedEffect(Unit) { appeared = true }
								val emblemScale by animateFloatAsState(
									targetValue = if (appeared) 1f else 0.72f,
									animationSpec = spring(
										dampingRatio = Spring.DampingRatioMediumBouncy,
										stiffness = Spring.StiffnessLow,
									),
									label = "heroScale",
								)
								Surface(
									shape = ScallopedBadgeShape,
									color = MaterialTheme.colorScheme.primaryContainer,
									modifier = Modifier
										.size(116.dp)
										.graphicsLayer {
											scaleX = emblemScale
											scaleY = emblemScale
										},
								) {
									Box(contentAlignment = Alignment.Center) {
										Icon(
											painter = painterResource(heroIconRes),
											contentDescription = null,
											tint = MaterialTheme.colorScheme.onPrimaryContainer,
											modifier = Modifier.size(64.dp),
										)
									}
								}
							} else {
								Surface(
									shape = ScallopedBadgeShape,
									color = MaterialTheme.colorScheme.primaryContainer,
									modifier = Modifier.size(84.dp),
								) {
									Box(contentAlignment = Alignment.Center) {
										Icon(
											painter = painterResource(heroIconRes),
											contentDescription = null,
											tint = MaterialTheme.colorScheme.onPrimaryContainer,
											modifier = Modifier.size(38.dp),
										)
									}
								}
							}
							Spacer(Modifier.height(16.dp))
							Text(
								text = stringResource(titleRes),
								style = if (pageIndex == 0) {
									MaterialTheme.typography.headlineLarge
								} else {
									MaterialTheme.typography.headlineMedium
								},
								fontWeight = FontWeight.Bold,
								textAlign = TextAlign.Center,
							)
							Spacer(Modifier.height(6.dp))
							Text(
								text = stringResource(subtitleRes),
								style = if (pageIndex == 0) {
									MaterialTheme.typography.bodyLarge
								} else {
									MaterialTheme.typography.bodyMedium
								},
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								textAlign = TextAlign.Center,
							)
							Spacer(Modifier.height(22.dp))

							when (pageIndex) {
								0 -> WelcomeHeroSlide()
								1 -> AppearanceSlide(
									selectedTheme = selectedTheme,
									selectedColorScheme = selectedColorScheme,
									isAmoledEnabled = isAmoledEnabled,
									actions = actions,
								)
								2 -> StoragePermissionsSlide(
									storageSummary = storageSummary,
									permissions = permissions,
									actions = actions,
								)
								3 -> LoginSyncSlide(
									signedInEmail = signedInEmail,
									actions = actions,
								)
								else -> SourcesExtensionsSlide(
									locales = locales,
									types = types,
									isPrivateInstallEnabled = isPrivateInstallEnabled,
									actions = actions,
								)
							}
						}
					}
				}

				// Expressive Bottom Navigation Bar
				Row(
					modifier = Modifier
						.widthIn(max = 560.dp)
						.fillMaxWidth()
						.padding(horizontal = 20.dp, vertical = 16.dp),
					horizontalArrangement = Arrangement.SpaceBetween,
					verticalAlignment = Alignment.CenterVertically,
				) {
					Box(
						modifier = Modifier.size(48.dp),
						contentAlignment = Alignment.Center,
					) {
						androidx.compose.animation.AnimatedVisibility(
							visible = backEnabled,
							enter = fadeIn(tween(200, easing = PAGE_EASING)) + scaleIn(tween(220, easing = PAGE_EASING), initialScale = 0.82f),
							exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.82f),
						) {
							FilledTonalIconButton(
								onClick = {
									scope.launch {
										pagerState.animateScrollToPage(pagerState.currentPage - 1, animationSpec = PAGE_TRANSITION_SPEC)
									}
								},
								modifier = Modifier.size(48.dp),
							) {
								Icon(
									painter = painterResource(R.drawable.ic_arrow_back),
									contentDescription = null,
									modifier = Modifier.size(20.dp),
								)
							}
						}
					}

					Row(
						horizontalArrangement = Arrangement.spacedBy(8.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						repeat(PAGE_COUNT) { index ->
							val selected = pagerState.currentPage == index
							val width by animateDpAsState(
								targetValue = if (selected) 28.dp else 8.dp,
								animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
								label = "dotWidth",
							)
							val color by animateColorAsState(
								targetValue = if (selected) {
									MaterialTheme.colorScheme.primary
								} else {
									MaterialTheme.colorScheme.surfaceContainerHighest
								},
								label = "dotColor",
							)
							Box(
								modifier = Modifier
									.height(8.dp)
									.width(width)
									.clip(CircleShape)
									.background(color),
							)
						}
					}

					Button(
						onClick = {
							if (isLastPage) {
								actions.onFinish()
							} else {
								scope.launch {
									pagerState.animateScrollToPage(pagerState.currentPage + 1, animationSpec = PAGE_TRANSITION_SPEC)
								}
							}
						},
						shape = CircleShape,
						modifier = Modifier
							.height(48.dp)
							.animateContentSize(tween(240, easing = PAGE_EASING)),
					) {
						Text(
							text = stringResource(
								when {
									isFirstPage -> R.string.onboarding_get_started
									isLastPage -> R.string.onboarding_start_reading
									else -> R.string.onboarding_next
								},
							),
							fontWeight = FontWeight.SemiBold,
						)
						if (!isLastPage) {
							Spacer(Modifier.width(6.dp))
							Icon(
								painter = painterResource(R.drawable.ic_arrow_forward),
								contentDescription = null,
								modifier = Modifier.size(18.dp),
							)
						}
					}
				}
			}
		}
	}
}

@Composable
private fun WelcomeHeroSlide() {
	Column(
		modifier = Modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(2.dp),
	) {
		HighlightRowCard(
			iconRes = R.drawable.ic_explore_checked,
			title = stringResource(R.string.onboarding_highlight_dual_title),
			subtitle = stringResource(R.string.onboarding_highlight_dual_desc),
			shape = GROUP_TOP_SHAPE,
		)
		HighlightRowCard(
			iconRes = R.drawable.ic_appearance,
			title = stringResource(R.string.onboarding_highlight_m3e_title),
			subtitle = stringResource(R.string.onboarding_highlight_m3e_desc),
			shape = GROUP_MID_SHAPE,
		)
		HighlightRowCard(
			iconRes = R.drawable.ic_cloud_sync,
			title = stringResource(R.string.onboarding_highlight_privacy_title),
			subtitle = stringResource(R.string.onboarding_highlight_privacy_desc),
			shape = GROUP_BOTTOM_SHAPE,
		)
	}
}

@Composable
private fun HighlightRowCard(
	@DrawableRes iconRes: Int,
	title: String,
	subtitle: String,
	shape: Shape,
) {
	val cs = MaterialTheme.colorScheme
	Surface(
		shape = shape,
		color = cs.surfaceContainerLow,
		modifier = Modifier.fillMaxWidth(),
	) {
		Row(
			modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(14.dp),
		) {
			Surface(
				shape = CircleShape,
				color = cs.secondaryContainer,
				modifier = Modifier.size(42.dp),
			) {
				Box(contentAlignment = Alignment.Center) {
					Icon(
						painter = painterResource(iconRes),
						contentDescription = null,
						tint = cs.onSecondaryContainer,
						modifier = Modifier.size(20.dp),
					)
				}
			}
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = title,
					style = MaterialTheme.typography.titleSmall,
					fontWeight = FontWeight.SemiBold,
				)
				Spacer(Modifier.height(2.dp))
				Text(
					text = subtitle,
					style = MaterialTheme.typography.bodySmall,
					color = cs.onSurfaceVariant,
				)
			}
		}
	}
}

@Composable
private fun AppearanceSlide(
	selectedTheme: Int,
	selectedColorScheme: ColorScheme,
	isAmoledEnabled: Boolean,
	actions: OnboardingActions,
) {
	Column(
		modifier = Modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Surface(
			shape = CARD_SHAPE,
			color = MaterialTheme.colorScheme.surfaceContainerLow,
			modifier = Modifier.fillMaxWidth(),
		) {
			Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
				Text(
					text = stringResource(R.string.theme),
					style = MaterialTheme.typography.titleMedium,
					fontWeight = FontWeight.SemiBold,
				)
				val options = listOf(
					AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM to stringResource(R.string.onboarding_theme_system),
					AppCompatDelegate.MODE_NIGHT_NO to stringResource(R.string.onboarding_theme_light),
					AppCompatDelegate.MODE_NIGHT_YES to stringResource(R.string.onboarding_theme_dark),
				)
				PillSegmentedToggle(
					options = options,
					selected = selectedTheme,
					onSelect = actions.onThemeChange,
				)
			}
		}

		ColorSchemePickerRow(
			title = stringResource(R.string.color_scheme),
			selectedValue = selectedColorScheme.name,
			onValueChange = actions.onColorSchemeChange,
			shape = CARD_SHAPE,
		)

		Surface(
			shape = CARD_SHAPE,
			color = MaterialTheme.colorScheme.surfaceContainerLow,
			modifier = Modifier.fillMaxWidth(),
		) {
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 16.dp, vertical = 14.dp),
				horizontalArrangement = Arrangement.SpaceBetween,
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = stringResource(R.string.amoled_theme),
					style = MaterialTheme.typography.titleMedium,
				)
				SettingsSwitch(
					checked = isAmoledEnabled,
					onCheckedChange = actions.onAmoledChange,
				)
			}
		}
	}
}

@Composable
private fun StoragePermissionsSlide(
	storageSummary: String?,
	permissions: OnboardingPermissions,
	actions: OnboardingActions,
) {
	Column(
		modifier = Modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Surface(
			shape = CARD_SHAPE,
			color = MaterialTheme.colorScheme.surfaceContainerLow,
			modifier = Modifier.fillMaxWidth(),
		) {
			Row(
				modifier = Modifier.padding(16.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Icon(
					painter = painterResource(R.drawable.ic_folder_file),
					contentDescription = null,
					tint = MaterialTheme.colorScheme.primary,
				)
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = stringResource(R.string.manga_save_location),
						style = MaterialTheme.typography.titleMedium,
						fontWeight = FontWeight.SemiBold,
					)
					Text(
						text = storageSummary ?: stringResource(R.string.system_default),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
					)
				}
				FilledTonalButton(onClick = actions.onSelectDestination) {
					Text(stringResource(R.string.onboarding_change_folder))
				}
			}
		}

		Column(
			modifier = Modifier.fillMaxWidth(),
			verticalArrangement = Arrangement.spacedBy(2.dp),
		) {
			PermissionCard(
				iconRes = R.drawable.ic_notification,
				title = stringResource(R.string.onboarding_perm_notifications),
				granted = permissions.hasNotifications,
				shape = GROUP_TOP_SHAPE,
				onClick = actions.onPermissionNotifications,
			)
			PermissionCard(
				iconRes = R.drawable.ic_extension_settings,
				title = stringResource(R.string.onboarding_perm_install),
				granted = permissions.hasInstall,
				shape = GROUP_MID_SHAPE,
				onClick = actions.onPermissionInstall,
			)
			PermissionCard(
				iconRes = R.drawable.ic_battery_charging,
				title = stringResource(R.string.onboarding_perm_battery),
				granted = permissions.hasBattery,
				shape = GROUP_BOTTOM_SHAPE,
				onClick = actions.onPermissionBattery,
			)
		}
	}
}

@Composable
private fun PermissionCard(
	@DrawableRes iconRes: Int,
	title: String,
	granted: Boolean,
	shape: Shape,
	onClick: () -> Unit,
) {
	Surface(
		shape = shape,
		color = MaterialTheme.colorScheme.surfaceContainerLow,
		modifier = Modifier.fillMaxWidth(),
	) {
		Row(
			modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Icon(
				painter = painterResource(iconRes),
				contentDescription = null,
				tint = MaterialTheme.colorScheme.primary,
			)
			Text(
				text = title,
				style = MaterialTheme.typography.titleMedium,
				modifier = Modifier.weight(1f),
			)
			if (granted) {
				Surface(
					shape = CircleShape,
					color = MaterialTheme.colorScheme.secondaryContainer,
				) {
					Row(
						modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(4.dp),
					) {
						Icon(
							painter = painterResource(R.drawable.ic_check),
							contentDescription = null,
							modifier = Modifier.size(16.dp),
							tint = MaterialTheme.colorScheme.onSecondaryContainer,
						)
						Text(
							text = stringResource(R.string.onboarding_perm_granted),
							style = MaterialTheme.typography.labelMedium,
							color = MaterialTheme.colorScheme.onSecondaryContainer,
						)
					}
				}
			} else {
				FilledTonalButton(onClick = onClick) {
					Text(stringResource(R.string.onboarding_perm_grant))
				}
			}
		}
	}
}

@Composable
private fun LoginSyncSlide(
	signedInEmail: String?,
	actions: OnboardingActions,
) {
	val cs = MaterialTheme.colorScheme
	Column(
		modifier = Modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(14.dp),
	) {
		// M3E Cloud Sync Hero Card
		Surface(
			shape = RoundedCornerShape(28.dp),
			color = cs.surfaceContainerHigh,
			modifier = Modifier.fillMaxWidth(),
		) {
			Column(
				modifier = Modifier.padding(20.dp),
				verticalArrangement = Arrangement.spacedBy(14.dp),
			) {
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(14.dp),
				) {
					Surface(
						shape = ScallopedBadgeShape,
						color = cs.primaryContainer,
						modifier = Modifier.size(48.dp),
					) {
						Box(contentAlignment = Alignment.Center) {
							Icon(
								painter = painterResource(R.drawable.ic_cloud_sync),
								contentDescription = null,
								tint = cs.onPrimaryContainer,
								modifier = Modifier.size(24.dp),
							)
						}
					}
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = stringResource(R.string.onboarding_cloud_sync_title),
							style = MaterialTheme.typography.titleMedium,
							fontWeight = FontWeight.Bold,
						)
						Spacer(Modifier.height(2.dp))
						Text(
							text = stringResource(R.string.onboarding_cloud_sync_desc),
							style = MaterialTheme.typography.bodySmall,
							color = cs.onSurfaceVariant,
						)
					}
				}

				if (!signedInEmail.isNullOrBlank()) {
					Surface(
						shape = CircleShape,
						color = cs.secondaryContainer,
						modifier = Modifier.fillMaxWidth(),
					) {
						Row(
							modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp),
						) {
							Icon(
								painter = painterResource(R.drawable.ic_check),
								contentDescription = null,
								tint = cs.onSecondaryContainer,
								modifier = Modifier.size(18.dp),
							)
							Text(
								text = stringResource(R.string.onboarding_google_connected, signedInEmail),
								style = MaterialTheme.typography.labelLarge,
								color = cs.onSecondaryContainer,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis,
							)
						}
					}
				} else {
					Button(
						onClick = actions.onSignInGoogle,
						shape = CircleShape,
						contentPadding = ButtonDefaults.ContentPadding,
						modifier = Modifier
							.fillMaxWidth()
							.height(52.dp),
					) {
						Icon(
							painter = painterResource(R.drawable.ic_google_g),
							contentDescription = null,
							modifier = Modifier.size(18.dp),
						)
						Spacer(Modifier.width(10.dp))
						Text(
							text = stringResource(R.string.onboarding_google_sign_in),
							style = MaterialTheme.typography.labelLarge,
							fontWeight = FontWeight.SemiBold,
						)
					}
				}
			}
		}

		// M3E Connected Restore / Migration Card Group
		Column(
			modifier = Modifier.fillMaxWidth(),
			verticalArrangement = Arrangement.spacedBy(2.dp),
		) {
			OnboardingActionTile(
				iconRes = R.drawable.ic_backup_restore,
				title = stringResource(R.string.onboarding_restore_kuroha),
				subtitle = stringResource(R.string.onboarding_restore_kuroha_desc),
				shape = GROUP_TOP_SHAPE,
				onClick = actions.onRestoreKuroha,
			)
			OnboardingActionTile(
				iconRes = R.drawable.ic_extension_settings,
				title = stringResource(R.string.onboarding_restore_mihon),
				subtitle = stringResource(R.string.onboarding_restore_mihon_desc),
				shape = GROUP_BOTTOM_SHAPE,
				onClick = actions.onRestoreMihon,
			)
		}

		Surface(
			shape = CircleShape,
			color = cs.surfaceContainerLow,
			modifier = Modifier.fillMaxWidth(),
		) {
			Text(
				text = stringResource(R.string.onboarding_continue_guest),
				style = MaterialTheme.typography.bodySmall,
				color = cs.onSurfaceVariant,
				textAlign = TextAlign.Center,
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 16.dp, vertical = 10.dp),
			)
		}
	}
}

@Composable
private fun OnboardingActionTile(
	@DrawableRes iconRes: Int,
	title: String,
	subtitle: String,
	shape: Shape,
	onClick: () -> Unit,
) {
	val cs = MaterialTheme.colorScheme
	Surface(
		shape = shape,
		color = cs.surfaceContainerLow,
		modifier = Modifier
			.fillMaxWidth()
			.clip(shape)
			.clickable(onClick = onClick),
	) {
		Row(
			modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(14.dp),
		) {
			Surface(
				shape = CircleShape,
				color = cs.secondaryContainer,
				modifier = Modifier.size(40.dp),
			) {
				Box(contentAlignment = Alignment.Center) {
					Icon(
						painter = painterResource(iconRes),
						contentDescription = null,
						tint = cs.onSecondaryContainer,
						modifier = Modifier.size(20.dp),
					)
				}
			}
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = title,
					style = MaterialTheme.typography.titleSmall,
					fontWeight = FontWeight.SemiBold,
				)
				Text(
					text = subtitle,
					style = MaterialTheme.typography.bodySmall,
					color = cs.onSurfaceVariant,
				)
			}
			Box(
				modifier = Modifier
					.size(30.dp)
					.background(cs.surfaceContainerHighest, CircleShape),
				contentAlignment = Alignment.Center,
			) {
				Icon(
					painter = painterResource(R.drawable.ic_chevron_right),
					contentDescription = null,
					tint = cs.onSurfaceVariant,
					modifier = Modifier.size(18.dp),
				)
			}
		}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcesExtensionsSlide(
	locales: FilterProperty<Locale>,
	types: FilterProperty<ContentType>,
	isPrivateInstallEnabled: Boolean,
	actions: OnboardingActions,
) {
	val context = LocalContext.current
	var selectedTab by remember { mutableIntStateOf(0) }
	val cs = MaterialTheme.colorScheme

	Column(
		modifier = Modifier.fillMaxWidth(),
		verticalArrangement = Arrangement.spacedBy(14.dp),
	) {
		PillSegmentedToggle(
			options = listOf(
				0 to stringResource(R.string.onboarding_tab_builtin),
				1 to stringResource(R.string.onboarding_tab_extensions),
			),
			selected = selectedTab,
			onSelect = { selectedTab = it },
		)

		AnimatedContent(
			targetState = selectedTab,
			transitionSpec = { fadeIn() togetherWith fadeOut() },
			label = "sourcesTabSwitch",
		) { tab ->
			if (tab == 0) {
				Column(
					modifier = Modifier.fillMaxWidth(),
					verticalArrangement = Arrangement.spacedBy(2.dp),
				) {
					Surface(
						shape = GROUP_TOP_SHAPE,
						color = cs.surfaceContainerLow,
						modifier = Modifier.fillMaxWidth(),
					) {
						Column(
							modifier = Modifier.padding(16.dp),
							verticalArrangement = Arrangement.spacedBy(10.dp),
						) {
							Text(
								text = stringResource(R.string.content_types),
								style = MaterialTheme.typography.titleMedium,
								fontWeight = FontWeight.SemiBold,
							)
							FlowRow(
								horizontalArrangement = Arrangement.spacedBy(8.dp),
								verticalArrangement = Arrangement.spacedBy(4.dp),
							) {
								types.availableItems.forEach { type ->
									val checked = type in types.selectedItems
									FilterChip(
										selected = checked,
										onClick = { actions.onTypeToggle(type, !checked) },
										label = { Text(stringResource(type.titleResId)) },
									)
								}
							}
						}
					}

					Surface(
						shape = GROUP_BOTTOM_SHAPE,
						color = cs.surfaceContainerLow,
						modifier = Modifier.fillMaxWidth(),
					) {
						Column(
							modifier = Modifier.padding(16.dp),
							verticalArrangement = Arrangement.spacedBy(10.dp),
						) {
							Text(
								text = stringResource(R.string.languages),
								style = MaterialTheme.typography.titleMedium,
								fontWeight = FontWeight.SemiBold,
							)
							FlowRow(
								horizontalArrangement = Arrangement.spacedBy(8.dp),
								verticalArrangement = Arrangement.spacedBy(4.dp),
							) {
								var showAllLocales by remember { mutableStateOf(false) }
								val displayedLocales = remember(locales.availableItems, locales.selectedItems, showAllLocales) {
									if (showAllLocales || locales.availableItems.size <= 14) {
										locales.availableItems
									} else {
										val prioritized = locales.availableItems.filter { it in locales.selectedItems }
										(prioritized + locales.availableItems).distinct().take(14)
									}
								}
								displayedLocales.forEach { locale ->
									val checked = locale in locales.selectedItems
									FilterChip(
										selected = checked,
										onClick = { actions.onLocaleToggle(locale, !checked) },
										label = { Text(locale.getDisplayName(context)) },
									)
								}
								if (!showAllLocales && locales.availableItems.size > 14) {
									FilterChip(
										selected = false,
										onClick = { showAllLocales = true },
										label = { Text("+${locales.availableItems.size - 14}") },
									)
								}
							}
						}
					}
				}
			} else {
				Column(
					modifier = Modifier.fillMaxWidth(),
					verticalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Surface(
						shape = RoundedCornerShape(28.dp),
						color = cs.surfaceContainerHigh,
						modifier = Modifier.fillMaxWidth(),
					) {
						Column(
							modifier = Modifier.padding(20.dp),
							verticalArrangement = Arrangement.spacedBy(14.dp),
						) {
							Row(
								verticalAlignment = Alignment.CenterVertically,
								horizontalArrangement = Arrangement.spacedBy(14.dp),
							) {
								Surface(
									shape = ScallopedBadgeShape,
									color = cs.primaryContainer,
									modifier = Modifier.size(48.dp),
								) {
									Box(contentAlignment = Alignment.Center) {
										Icon(
											painter = painterResource(R.drawable.ic_extension_settings),
											contentDescription = null,
											tint = cs.onPrimaryContainer,
											modifier = Modifier.size(24.dp),
										)
									}
								}
								Column(modifier = Modifier.weight(1f)) {
									Text(
										text = stringResource(R.string.onboarding_ext_card_title),
										style = MaterialTheme.typography.titleMedium,
										fontWeight = FontWeight.Bold,
									)
									Spacer(Modifier.height(2.dp))
									Text(
										text = stringResource(R.string.onboarding_ext_card_desc),
										style = MaterialTheme.typography.bodySmall,
										color = cs.onSurfaceVariant,
									)
								}
							}
							Button(
								onClick = actions.onOpenExtensions,
								shape = CircleShape,
								modifier = Modifier
									.fillMaxWidth()
									.height(48.dp),
							) {
								Icon(
									painter = painterResource(R.drawable.ic_manga_source),
									contentDescription = null,
									modifier = Modifier.size(18.dp),
								)
								Spacer(Modifier.width(8.dp))
								Text(
									text = stringResource(R.string.onboarding_ext_browse),
									fontWeight = FontWeight.SemiBold,
								)
							}
							FilledTonalButton(
								onClick = actions.onOpenExtensionStores,
								shape = CircleShape,
								modifier = Modifier
									.fillMaxWidth()
									.height(48.dp),
							) {
								Text(
									text = stringResource(R.string.onboarding_ext_add_store),
									fontWeight = FontWeight.SemiBold,
								)
							}
						}
					}

					Surface(
						shape = CARD_SHAPE,
						color = cs.surfaceContainerLow,
						modifier = Modifier.fillMaxWidth(),
					) {
						Row(
							modifier = Modifier
								.fillMaxWidth()
								.padding(horizontal = 16.dp, vertical = 14.dp),
							horizontalArrangement = Arrangement.spacedBy(12.dp),
							verticalAlignment = Alignment.CenterVertically,
						) {
							Column(modifier = Modifier.weight(1f)) {
								Text(
									text = stringResource(R.string.onboarding_ext_sandbox_title),
									style = MaterialTheme.typography.titleSmall,
									fontWeight = FontWeight.SemiBold,
								)
								Spacer(Modifier.height(2.dp))
								Text(
									text = stringResource(R.string.onboarding_ext_sandbox_desc),
									style = MaterialTheme.typography.bodySmall,
									color = cs.onSurfaceVariant,
								)
							}
							SettingsSwitch(
								checked = isPrivateInstallEnabled,
								onCheckedChange = actions.onPrivateInstallChange,
							)
						}
					}

					Surface(
						shape = CARD_SHAPE,
						color = cs.surfaceContainerLow,
						modifier = Modifier.fillMaxWidth(),
					) {
						Column(
							modifier = Modifier.padding(16.dp),
							verticalArrangement = Arrangement.spacedBy(10.dp),
						) {
							Text(
								text = stringResource(R.string.onboarding_ext_builtin_title),
								style = MaterialTheme.typography.titleSmall,
								fontWeight = FontWeight.SemiBold,
							)
							Text(
								text = stringResource(R.string.onboarding_ext_builtin_desc),
								style = MaterialTheme.typography.bodySmall,
								color = cs.onSurfaceVariant,
							)
							OutlinedButton(
								onClick = actions.onFinish,
								shape = CircleShape,
								modifier = Modifier.fillMaxWidth(),
							) {
								Text(stringResource(R.string.onboarding_ext_use_builtin))
							}
						}
					}
				}
			}
		}
	}
}
