@file:Suppress("DEPRECATION")

package org.koitharu.kotatsu.details.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.DetailsUiMode
import org.koitharu.kotatsu.core.ui.widgets.ChipsView
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.mangaSourceExtra
import org.koitharu.kotatsu.core.util.ext.stableMangaCoverKey
import org.koitharu.kotatsu.details.data.MangaDetails
import org.koitharu.kotatsu.details.ui.model.HistoryInfo
import org.koitharu.kotatsu.list.ui.model.MangaListModel
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.scrobbling.common.domain.model.ScrobblingInfo

/**
 * Navigation/action hooks for the expressive details screen. The activity owns the router
 * and supplies these so the Compose layer stays free of Android navigation plumbing.
 */
@Immutable
class DetailsExpressiveActions(
	val onCoverClick: (Manga) -> Unit,
	val onTitleClick: (String) -> Unit,
	val onAlternatives: (Manga) -> Unit,
	val onSourceClick: (Manga) -> Unit,
	val onLocalClick: (Manga) -> Unit,
	val onFavoriteClick: (Manga) -> Unit,
	val onQuickFavoriteClick: () -> Unit,
	val onAuthorClick: (String) -> Unit,
	val onTagClick: (MangaTag) -> Unit,
	val onScrobblingMore: () -> Unit,
	val onScrobblingCardClick: (Int) -> Unit,
	val onRelatedMore: (Manga) -> Unit,
	val onRelatedClick: (Manga) -> Unit,
	val onReadClick: () -> Unit,
	val onReadOnlineClick: () -> Unit,
	val onIncognitoClick: () -> Unit,
	val onForgetHistoryClick: () -> Unit,
	/** Null when the chapters are always on screen (two-pane layout), which hides the chapters pill. */
	val onChaptersClick: (() -> Unit)?,
	/** Where the chapters popup's top edge opens, on screen (px): the progress card's top, or just below the cover when centred. */
	val onChaptersSheetAnchorMoved: (Float) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsExpressiveScreen(
	readingLog: ReadingLogViewModel,
	details: MangaDetails?,
	tags: List<ChipsView.ChipModel>,
	historyInfo: HistoryInfo,
	isLoading: Boolean,
	sourceFailed: Boolean,
	favouriteCount: Int,
	favouriteLabel: String?,
	scrobblings: List<ScrobblingInfo>,
	related: List<MangaListModel>,
	localSize: Long,
	imageLoader: ImageLoader,
	coverUrl: String?,
	coverRefreshes: Int,
	backdropUrl: String?,
	isBackdropEnabled: Boolean,
	backdropBlurAmount: Int,
	style: DetailsUiMode,
	topInset: Dp,
	bottomContentPadding: Dp,
	onRefresh: () -> Unit,
	actions: DetailsExpressiveActions,
) {
	val manga = details?.toManga()

	val scheme = MaterialTheme.colorScheme
	val useCover by org.koitharu.kotatsu.settings.compose.rememberBooleanPref(
		org.koitharu.kotatsu.core.prefs.AppSettings.KEY_COVER_ACCENTS, false,
	)
	val tint = remember(manga?.id, coverUrl, coverRefreshes, useCover, scheme) {
		androidx.compose.runtime.mutableStateOf(scheme.primary)
	}
	val accentColor by androidx.compose.animation.animateColorAsState(
		tint.value, org.koitharu.kotatsu.core.ui.motion.TomekiMotion.select(), label = "Cover accent",
	)
	val sample: ((android.graphics.Bitmap) -> Unit)? = if (!useCover) null else remember(tint) {
		{ bitmap: android.graphics.Bitmap -> tint.value = coverAccent(bitmap, scheme.surface, scheme.primary) }
	}
	val centered = style != DetailsUiMode.COMPACT
	val view = LocalView.current
	val pull = rememberPullToRefreshState()
	val pulling by remember(pull) { derivedStateOf { pull.distanceFraction > 0f } }
	// Automatic loading is already reflected in the progress card and Read button.
	val refreshing = isLoading && coverRefreshes > 0
	PullToRefreshBox(
		state = pull,
		isRefreshing = refreshing,
		onRefresh = {
			view.hapticFeedback(HapticEffect.GESTURE_END)
			onRefresh()
		},
		indicator = {
			if (pulling || refreshing) {
				PullToRefreshDefaults.Indicator(
					state = pull,
					isRefreshing = refreshing,
					modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset),
				)
			}
		},
		modifier = Modifier
			.fillMaxSize()
			.background(scheme.surface),
	) {
		if (isBackdropEnabled && backdropUrl != null) {
			ExpressiveBackdrop(
				url = backdropUrl,
				coverRefreshes = coverRefreshes,
				manga = details?.sourceManga,
				imageLoader = imageLoader,
				surface = scheme.surface,
				blurAmount = backdropBlurAmount,
			)
		}

		LazyColumn(
			modifier = Modifier.fillMaxSize(),
			contentPadding = PaddingValues(
				top = topInset + if (centered) 84.dp else 72.dp,
				bottom = bottomContentPadding + DETAIL_DOCK_RESERVE + 28.dp,
			),
			horizontalAlignment = Alignment.CenterHorizontally,
		) {
			if (manga == null) {
				item(key = "hero") {
					if (sourceFailed) RecoveryActions(onRefresh, null) else LoadingHero()
				}
				return@LazyColumn
			}
			val isFavourite = favouriteCount > 0
			item(key = "hero", contentType = "hero") {
				val favLabel = favouriteLabel ?: stringResource(R.string.add_to_category)
				Column(horizontalAlignment = Alignment.CenterHorizontally) {
					HeroSection(
						onCoverLoaded = sample,
						centered = centered,
						manga = manga,
						details = details,
						accent = accentColor,
						imageLoader = imageLoader,
						coverUrl = coverUrl,
						coverRefreshes = coverRefreshes,
						favouriteLabel = favLabel,
						isFavourite = isFavourite,
						onFavouriteClick = { actions.onFavoriteClick(manga) },
						actions = actions,
					)
					if (centered) {
						Spacer(Modifier.height(20.dp))
						FavouriteButton(
							label = favLabel,
							isFavourite = isFavourite,
							accent = accentColor,
							onClick = { actions.onFavoriteClick(manga) },
							onQuickClick = actions.onQuickFavoriteClick,
						)
					}
					Spacer(Modifier.height(8.dp))
				}
			}
			if (sourceFailed || (details.isLoaded && !isLoading && details.allChapters.isEmpty())) {
				item(key = "recover") { RecoveryActions(onRefresh) { actions.onAlternatives(manga) } }
			}
			if (!sourceFailed || details.allChapters.isNotEmpty()) item(key = "progress", contentType = "progress") {
				ProgressCard(
					historyInfo = historyInfo,
					chapters = details.allChapters,
					isLoading = isLoading,
					accent = accentColor,
					modifier = if (centered) Modifier else Modifier.onGloballyPositioned {
						actions.onChaptersSheetAnchorMoved(it.positionOnScreen().y)
					},
				)
			}
			if (isFavourite) {
				item(key = "log", contentType = "log") { ReadingLogCard(manga.id, readingLog) }
			}
			if (!details.description.isNullOrBlank() || manga.hasRating) item(key = "description", contentType = "description") {
				DescriptionCard(details.description, manga, details, accentColor)
			}
			if (tags.isNotEmpty()) {
				item(key = "tags", contentType = "tags") {
					TagsSection(tags = tags, accent = accentColor, onTagClick = actions.onTagClick)
				}
			}
			if (scrobblings.isNotEmpty()) {
				item(key = "tracking", contentType = "tracking") {
					ScrobblingSection(
						items = scrobblings,
						imageLoader = imageLoader,
						accent = accentColor,
						onMore = actions.onScrobblingMore,
						onCardClick = actions.onScrobblingCardClick,
					)
				}
			}
			if (related.isNotEmpty()) {
				item(key = "related", contentType = "related") {
					RelatedSection(
						items = related,
						accent = accentColor,
						onMore = { actions.onRelatedMore(manga) },
						onItemClick = actions.onRelatedClick,
					)
				}
			}
			if (localSize > 0L) {
				item(key = "local", contentType = "local") {
					LocalSizeRow(size = localSize, manga = manga, onClick = actions.onLocalClick)
				}
			}
		}

		ActionDock(
			historyInfo = historyInfo,
			isLoading = isLoading,
			accent = accentColor,
			actions = actions,
			modifier = Modifier
				.align(Alignment.BottomEnd)
				.padding(end = SCREEN_PADDING, bottom = bottomContentPadding + 16.dp)
				.dockGlow(scheme.surface),
		)
		if (details != null) {
			ReadingEditorHost(
				model = readingLog,
				details = details,
				modifier = Modifier.align(Alignment.BottomCenter)
					.padding(bottom = bottomContentPadding + DETAIL_DOCK_RESERVE),
			)
		}
	}
}

/**
 * Soft radial halo behind the action dock so the pill and FAB keep contrast over scrolling content.
 * Drawn from the dock's own bounds and deliberately spills past them — a round falloff has no
 * visible edge, unlike a rectangular scrim.
 */
internal fun Modifier.dockGlow(surface: Color) = drawWithCache {
	val rx = size.width * 0.62f
	val ry = size.height * 0.60f
	if (rx <= 0f || ry <= 0f) {
		return@drawWithCache onDrawBehind {}
	}
	val centerOffset = Offset(size.width * 0.5f, size.height * 0.5f)
	val brush = Brush.radialGradient(
		0f to surface.copy(alpha = 0.92f),
		0.40f to surface.copy(alpha = 0.74f),
		0.72f to surface.copy(alpha = 0.32f),
		1f to Color.Transparent,
		center = centerOffset,
		radius = rx,
	)
	val scaleY = ry / rx
	onDrawBehind {
		// Squash the circle into an ellipse so the halo hugs the (wide, short) dock instead of ballooning.
		scale(scaleX = 1f, scaleY = scaleY, pivot = centerOffset) {
			drawCircle(brush = brush, radius = rx, center = centerOffset)
		}
	}
}

@Composable
private fun ExpressiveBackdrop(
	url: String,
	/** Changes when a pull-to-refresh saved a new copy of the cover, so it is loaded again. */
	coverRefreshes: Int,
	manga: Manga?,
	imageLoader: ImageLoader,
	surface: Color,
	blurAmount: Int,
) {
	val ctx = LocalContext.current
	// Keep the second image request and its state changes local to this layer.
	val ready by androidx.compose.runtime.produceState(false, manga?.id) {
		androidx.compose.runtime.withFrameNanos { }
		androidx.compose.runtime.withFrameNanos { }
		value = true
	}
	if (!ready) return
	val request = remember(url, manga?.id, manga?.source, coverRefreshes, blurAmount, ctx) {
		ImageRequest.Builder(ctx)
			.data(url)
			.apply {
				// A blurred backdrop needs far fewer pixels than the readable cover.
				if (blurAmount > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
					size(480, 640)
					.precision(coil3.size.Precision.INEXACT)
				}
			}
			.crossfade(false)
			.mangaSourceExtra(manga?.source)
			.stableMangaCoverKey(manga, url)
			.build()
	}
	Box(
		modifier = Modifier
			.fillMaxWidth()
			.height(480.dp),
	) {
		val blurDp = when (blurAmount) {
			0 -> 0.dp
			1 -> 16.dp
			else -> 28.dp
		}
		val blurMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurDp > 0.dp) {
			Modifier.blur(blurDp)
		} else {
			Modifier
		}
		AsyncImage(
			model = request,
			imageLoader = imageLoader,
			contentDescription = null,
			contentScale = ContentScale.Crop,
			modifier = Modifier
				.fillMaxSize()
				.then(blurMod),
		)
		val scrimBrush = remember(surface) {
			Brush.verticalGradient(
				0f to surface.copy(alpha = 0.30f),
				0.4f to surface.copy(alpha = 0.55f),
				0.78f to surface.copy(alpha = 0.94f),
				1f to surface,
			)
		}
		Box(
			modifier = Modifier
				.fillMaxSize()
				.background(scrimBrush),
		)
	}
}

@Composable
private fun RecoveryActions(retry: () -> Unit, alternatives: (() -> Unit)?) {
	Column(Modifier.padding(16.dp)) {
		androidx.compose.material3.Text(stringResource(R.string.source_retry_hint), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
		androidx.compose.foundation.layout.Row {
			androidx.compose.material3.TextButton(onClick = retry) {
				androidx.compose.material3.Text(stringResource(R.string.try_again))
			}
			if (alternatives != null) androidx.compose.material3.TextButton(onClick = alternatives) {
				androidx.compose.material3.Text(stringResource(R.string.alternatives))
			}
		}
	}
}
