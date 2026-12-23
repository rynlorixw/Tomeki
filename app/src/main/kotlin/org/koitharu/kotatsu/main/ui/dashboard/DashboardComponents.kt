package org.koitharu.kotatsu.main.ui.dashboard

import org.koitharu.kotatsu.core.ui.motion.pressFeedback

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.ImageLoader
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.util.ext.thumbnailRequest
import org.koitharu.kotatsu.parsers.model.Manga

@Composable
internal fun DashboardHeading(@StringRes title: Int, actions: @Composable () -> Unit = {}) {
	Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Column(Modifier.weight(1f)) {
			Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
			Text(stringResource(title), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onSurface)
		}
		actions()
	}
}

@Composable
internal fun DashboardSection(@StringRes title: Int, @StringRes action: Int, onAction: () -> Unit) {
	Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
		TextButton(onClick = onAction) {
			Text(stringResource(action), color = MaterialTheme.colorScheme.onSurface)
		}
	}
}

@Composable
internal fun FilledDashboardAction(@DrawableRes icon: Int, @StringRes description: Int, onClick: () -> Unit) {
	FilledIconButton(modifier = Modifier.pressFeedback(), onClick = onClick) {
		Icon(painterResource(icon), stringResource(description))
	}
}

@Composable
internal fun DashboardCover(manga: Manga, width: Dp, loader: ImageLoader) {
	val context = LocalContext.current
	val request = remember(context, manga.id, manga.source, manga.coverUrl, manga.largeCoverUrl) {
		thumbnailRequest(context, manga, manga.coverUrl?.takeIf { it.isNotBlank() } ?: manga.largeCoverUrl)
	}
	AsyncImage(
		model = request,
		imageLoader = loader,
		error = painterResource(R.drawable.ic_images),
		contentDescription = null,
		contentScale = ContentScale.Crop,
		modifier = Modifier.width(width).aspectRatio(0.72f).clip(MaterialTheme.shapes.small)
			.background(MaterialTheme.colorScheme.surfaceVariant),
	)
}

@Composable
internal fun DashboardTitleRow(manga: Manga, loader: ImageLoader, onClick: () -> Unit) {
	Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
		Row(
			modifier = Modifier.fillMaxWidth().pressFeedback().clickable(onClick = onClick).padding(8.dp),
			horizontalArrangement = Arrangement.spacedBy(10.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			DashboardCover(manga, width = 38.dp, loader = loader)
			Text(
				manga.title,
				style = MaterialTheme.typography.bodyLarge,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
			)
		}
	}
}
