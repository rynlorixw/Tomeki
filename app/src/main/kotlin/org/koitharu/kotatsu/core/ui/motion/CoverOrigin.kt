package org.koitharu.kotatsu.core.ui.motion

import android.animation.ValueAnimator
import android.os.Parcelable
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.core.content.IntentCompat
import coil3.ImageLoader
import coil3.memory.MemoryCache
import kotlinx.parcelize.Parcelize
import org.koitharu.kotatsu.core.image.CoilMemoryCacheKey

/** Keep coordinates local to the cell. Only read screen geometry at the actual tap. */
internal class CoverAnchor {
    var coordinates: LayoutCoordinates? = null
    var key: MemoryCache.Key? = null

    fun capture(id: Long): CoverOrigin? {
        val image = key ?: return null
        val node = coordinates?.takeIf { it.isAttached } ?: return null
        if (!ValueAnimator.areAnimatorsEnabled() || image.key.length > 2048) return null
        val point = node.positionOnScreen()
        if (!point.x.isFinite() || !point.y.isFinite() || point.y < 0) return null
        return CoverOrigin(id, point.x, point.y, node.size.width, node.size.height, CoilMemoryCacheKey(image))
    }
}

// The library and details have separate Compose roots in separate activities.
// Pass only geometry and a Coil cache key. Never parcel a bitmap or retain a view.
@Parcelize
internal class CoverOrigin(
    val id: Long, val x: Float, val y: Float, val width: Int, val height: Int,
    val image: CoilMemoryCacheKey,
) : Parcelable {
    companion object { const val EXTRA = "tomeki.cover.origin" }
}

@Composable
internal fun rememberCoverOrigin(id: Long, loader: ImageLoader): CoverOrigin? {
    val intent = LocalActivity.current?.intent
    return remember(intent, id) {
        if (intent == null || !intent.hasExtra(CoverOrigin.EXTRA)) return@remember null
        val origin = IntentCompat.getParcelableExtra(intent, CoverOrigin.EXTRA, CoverOrigin::class.java)
        intent.removeExtra(CoverOrigin.EXTRA)
        origin?.takeIf {
            it.id == id && it.width > 0 && it.height > 0 && ValueAnimator.areAnimatorsEnabled() &&
                loader.memoryCache?.get(it.image.data) != null
        }
    }
}

@Composable
internal fun Modifier.coverEntrance(origin: CoverOrigin?): Modifier {
    if (origin == null) return this
    var destination by remember(origin) { mutableStateOf<Offset?>(null) }
    val progress = remember(origin) { Animatable(0f) }
    var finished by remember(origin) { mutableStateOf(false) }
    if (finished) return this
    val scope = rememberCoroutineScope()
    // Start on the first placement. Only the layer observes the destination
    // and progress, so the first frame does not recompose the whole poster.
    return onGloballyPositioned {
        if (destination == null) {
            destination = it.positionOnScreen()
            scope.launch {
                progress.animateTo(1f, tween(TomekiMotion.SCREEN))
                finished = true
            }
        }
    }.graphicsLayer {
        val target = destination ?: return@graphicsLayer
        if (size.width <= 0 || size.height <= 0 || !target.x.isFinite() || !target.y.isFinite()) return@graphicsLayer
        val remaining = 1f - progress.value
        scaleX = 1f + (origin.width / size.width - 1f) * remaining
        scaleY = 1f + (origin.height / size.height - 1f) * remaining
        translationX = (origin.x - target.x + (origin.width - size.width) / 2f) * remaining
        translationY = (origin.y - target.y + (origin.height - size.height) / 2f) * remaining
    }
}
