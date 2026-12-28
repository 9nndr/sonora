package com.anir.sonora.feature.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** A flick faster than this (px per second) wins over the distance travelled. */
private const val FLING_VELOCITY = 900f
private val SheetEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/** Position of the full player: 0 is tucked behind the mini player, 1 fills the screen. */
class PlayerSheetState(private val scope: CoroutineScope, initiallyExpanded: Boolean) {
    private val animatable = Animatable(if (initiallyExpanded) 1f else 0f)
    val progress: Float get() = animatable.value

    var heightPx = 0

    var isDragging by mutableStateOf(false)
        private set

    fun startDrag() {
        isDragging = true
        scope.launch { animatable.stop() }
    }

    /** [delta] is the finger movement in pixels, positive downwards. */
    fun dragBy(delta: Float) {
        if (heightPx <= 0) return
        // Read the value inside the coroutine so that quick successive deltas add up.
        scope.launch { animatable.snapTo((animatable.value - delta / heightPx).coerceIn(0f, 1f)) }
    }

    /** Ends a drag and returns whether the player should stay open. */
    fun endDrag(velocity: Float, wasExpanded: Boolean): Boolean {
        isDragging = false
        val expand = when {
            velocity < -FLING_VELOCITY -> true
            velocity > FLING_VELOCITY -> false
            wasExpanded -> progress > 0.75f
            else -> progress > 0.2f
        }
        scope.launch { animateTo(expand) }
        return expand
    }

    suspend fun animateTo(expanded: Boolean) {
        val target = if (expanded) 1f else 0f
        val full = if (expanded) 480 else 560
        // A sheet that was dragged most of the way needs less time to finish.
        val remaining = kotlin.math.abs(target - animatable.value)
        val duration = (full * remaining).toInt().coerceAtLeast(220)
        animatable.animateTo(target, tween(duration, easing = SheetEasing))
    }

    suspend fun reset() {
        isDragging = false
        animatable.snapTo(0f)
    }
}

@Composable
fun rememberPlayerSheetState(initiallyExpanded: Boolean): PlayerSheetState {
    val scope = rememberCoroutineScope()
    return remember { PlayerSheetState(scope, initiallyExpanded) }
}

/** Hosts the full player: it follows the finger, then shrinks softly towards the mini player. */
@Composable
fun PlayerSheet(state: PlayerSheetState, onExpandedChange: (Boolean) -> Unit, content: @Composable () -> Unit) {
    val dragState = rememberDraggableState(state::dragBy)
    // The gesture stays outside the moving layer so the movement doesn't skew drag distances.
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(Color.Black.copy(alpha = 0.55f * state.progress)) }
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                onDragStarted = { state.startDrag() },
                onDragStopped = { velocity -> onExpandedChange(state.endDrag(velocity, wasExpanded = true)) },
            ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = state.progress
                    translationY = (1f - p) * size.height
                    scaleX = 0.9f + 0.1f * p
                    scaleY = 0.9f + 0.1f * p
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    alpha = (p * 3f).coerceIn(0f, 1f)
                    val corner = 40.dp.toPx() * (1f - p).coerceIn(0f, 0.2f) * 5f
                    shape = RoundedCornerShape(topStart = corner, topEnd = corner)
                    clip = p < 1f
                },
        ) {
            content()
        }
    }
}
