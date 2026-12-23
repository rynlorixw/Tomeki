package org.koitharu.kotatsu.list.ui.adapter

import coil3.toBitmap
import coil3.request.SuccessResult
import coil3.request.ImageRequest
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import org.koitharu.kotatsu.core.util.ext.hasGalleryLink
import androidx.compose.ui.layout.onPlaced
import org.koitharu.kotatsu.core.ui.motion.CoverAnchor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.LibraryLayout
import org.koitharu.kotatsu.core.util.ext.thumbnailRequest
import org.koitharu.kotatsu.list.ui.model.MangaGridModel
import kotlin.math.roundToInt

// Many cells share the same bundled PNG. Keep one small bitmap per source
// for the lifetime of this shelf, without a request or painter job on cache hits.
internal class ShelfBadges {
    private val icons = HashMap<Int, MutableState<ImageBitmap?>>()

    @Composable
    fun IconFor(mark: Int, loader: ImageLoader, modifier: Modifier) {
        val context = LocalContext.current
        val pixels = with(LocalDensity.current) { 18.dp.roundToPx() }
        val state = icons.getOrPut(mark) { mutableStateOf(null) }
        val icon = state.value
        if (icon != null) {
            Icon(bitmap = icon, contentDescription = null, modifier = modifier, tint = Color.Unspecified)
        } else {
            LaunchedEffect(mark, pixels) {
                val request = ImageRequest.Builder(context).data(mark).size(pixels).build()
                val result = loader.execute(request) as? SuccessResult ?: return@LaunchedEffect
                state.value = result.image.toBitmap().asImageBitmap()
            }
        }
    }
}

@Composable
internal fun ShelfBook(book: MangaGridModel, loader: ImageLoader, badges: ShelfBadges, anchor: CoverAnchor, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val mode = book.layout ?: LibraryLayout.GRID
    val cell = book.shelf
    val chapter = cell?.chapterLabel(gallery = book.source.name == "ny_nhentai_net_all")
    val unread = cell?.unread == true && (chapter != null || cell.newCount > 0)
    val caption = when {
        chapter != null -> chapter
        (cell?.newCount ?: 0) > 0 -> "${cell?.newCount} new"
        cell?.finished == true -> "Completed"
        (cell?.progress ?: 0) > 0 -> "Read · ${cell?.progress}"
        else -> ""
    }
    val context = LocalContext.current
    // Chapter counters and reading status can change without changing the image.
    val request = remember(context, book.id, book.source, book.coverUrl) {
        if (book.coverUrl.isNullOrBlank() && !book.manga.hasGalleryLink()) null
        else thumbnailRequest(context, book.manga, book.coverUrl)
    }
    val row = mode.columns == 1
    val compact = mode == LibraryLayout.COMPACT
    val lite = mode == LibraryLayout.LITE
    val icons = mode == LibraryLayout.ICONS
    val large = mode == LibraryLayout.ENLARGED
    val info = buildString {
        append(book.title).append(", ").append(caption.ifEmpty { "Chapter information unavailable" })
        if (unread) append(", unread chapters available") else if (chapter != null) append(", read")
        if (book.isPinned) append(", pinned")
        if (book.isSaved) append(", downloaded")
    }
    val cover: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier.clip(MaterialTheme.shapes.small).background(colors.surfaceContainerHigh)) {
            // The app loader owns the thumbnail cache, source headers and cover recovery.
            if (request == null) {
                Icon(painterResource(R.drawable.ic_images), null,
                    Modifier.align(Alignment.Center).size(24.dp), tint = colors.onSurfaceVariant)
            } else AsyncImage(model = request, imageLoader = loader, contentDescription = null,
                contentScale = ContentScale.Crop,
                error = painterResource(R.drawable.ic_images),
                onSuccess = { anchor.key = it.result.memoryCacheKey },
                modifier = Modifier.matchParentSize().onPlaced { anchor.coordinates = it })
            org.koitharu.kotatsu.core.parser.favicon.bundledSiteIcon(book.source.name)?.let { mark ->
                badges.IconFor(mark, loader, Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .size(if (compact) 15.dp else 22.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp))
                    .background(colors.surface).padding(2.dp))
            }
            if (book.isSaved) {
                Icon(painterResource(R.drawable.ic_download), null,
                    Modifier.align(Alignment.TopStart).padding(4.dp).background(colors.primaryContainer, CircleShape)
                        .padding(4.dp).size(14.dp), tint = colors.onPrimaryContainer)
            }
            if (book.isPinned) {
                Icon(painterResource(R.drawable.ic_pin), null,
                    Modifier.align(Alignment.TopEnd).padding(4.dp).background(colors.surface, CircleShape)
                        .padding(3.dp).size(14.dp), tint = colors.primary)
            }
        }
    }
    val chapterLabel: @Composable () -> Unit = {
        val label = if (lite || icons) type.labelSmall else type.labelMedium
        if (caption.isEmpty()) {
            Spacer(Modifier.height(with(LocalDensity.current) { label.lineHeight.toDp() }))
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (unread) Box(Modifier.size(6.dp).background(colors.primary, CircleShape))
            Text(caption, color = if (unread) colors.primary else colors.onSurfaceVariant,
                style = label,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val title: @Composable () -> Unit = {
        Text(book.title, maxLines = if (large || row && !compact) 2 else 1,
            style = when { lite -> type.bodySmall; large || row -> type.titleMedium; else -> type.bodyMedium },
            color = colors.onSurface, fontWeight = FontWeight.Medium, overflow = TextOverflow.Ellipsis)
    }
    val root = modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = info }
    if (row) {
        Row(root.padding(horizontal = 10.dp, vertical = if (compact) 6.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            cover(Modifier.width(if (compact) 38.dp else 74.dp).aspectRatio(0.73f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                title()
                chapterLabel()
            }
            if (!compact) Score(cell?.score)
        }
    } else {
        Column(root.padding(horizontal = if (icons) 3.dp else 5.dp, vertical = 7.dp)) {
            cover(Modifier.fillMaxWidth().aspectRatio(if (icons) 1f else 0.73f))
            Spacer(Modifier.height(6.dp))
            if (!icons) title()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                chapterLabel()
                if (large) Score(cell?.score)
            }
        }
    }
}

@Composable
private fun Score(score: Float?) {
    if (score == null || score <= 0f) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(painterResource(R.drawable.ic_star_rate), "Rating", Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
        Text("${(score * 10).roundToInt()}/10", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
