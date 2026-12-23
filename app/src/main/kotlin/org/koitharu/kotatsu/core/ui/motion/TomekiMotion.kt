package org.koitharu.kotatsu.core.ui.motion

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal object TomekiMotion {
    const val PRESS = 110
    const val SELECTION = 180
    const val EXPAND = 220
    const val SCREEN = 280
    const val SHEET = 300
    const val PRESSED = 0.97f
    fun <T> select() = tween<T>(SELECTION, easing = FastOutSlowInEasing)
    fun <T> settle() = spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 720f)
}

/**
 * Visual feedback only. The real clickable/toggleable keeps ownership of gestures,
 * accessibility and ripples. No per-cell animation or coroutine until a touch.
 */
internal fun Modifier.pressFeedback(enabled: Boolean = true): Modifier =
    if (enabled) then(PressFeedback) else this

private object PressFeedback : ModifierNodeElement<PressNode>() {
    override fun create() = PressNode()
    override fun update(node: PressNode) = Unit
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 317
}

private class PressNode : Modifier.Node(), PointerInputModifierNode, DrawModifierNode, CompositionLocalConsumerModifierNode {
    private var down: Offset? = null
    private var zoom: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>? = null
    private var animation: Job? = null

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        val pointer = pointerEvent.changes.singleOrNull()
        if (pointer == null || !pointer.pressed) {
            release()
        } else if (pointerEvent.type == PointerEventType.Press && ValueAnimator.areAnimatorsEnabled()) {
            down = pointer.position
            val scale = zoom ?: Animatable(1f).also { zoom = it; invalidateDraw() }
            animation?.cancel()
            animation = coroutineScope.launch {
                scale.animateTo(TomekiMotion.PRESSED, tween(TomekiMotion.PRESS))
            }
        } else {
            val start = down ?: return
            if ((pointer.position - start).getDistance() > currentValueOf(LocalViewConfiguration).touchSlop) release()
        }
    }

    override fun onCancelPointerInput() = release()

    private fun release() {
        if (down == null) return
        down = null
        animation?.cancel()
        animation = coroutineScope.launch { zoom?.animateTo(1f, TomekiMotion.settle()) }
    }

    override fun ContentDrawScope.draw() {
        val factor = zoom?.value ?: 1f
        if (factor == 1f) drawContent() else scale(factor) { this@draw.drawContent() }
    }

    override fun onReset() {
        clear()
        if (isAttached) invalidateDraw()
    }
    override fun onDetach() = clear()

    private fun clear() {
        animation?.cancel()
        down = null
        zoom = null
    }
}
