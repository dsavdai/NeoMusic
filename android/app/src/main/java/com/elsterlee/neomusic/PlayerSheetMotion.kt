package com.elsterlee.neomusic

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Coordinates the full-screen player's continuous open/close progress (0f = collapsed, 1f = expanded)
 * so tap transitions, drag-to-dismiss, mini-player swipe-up, and background depth stay in lockstep
 * with preserved release velocity and full interruptibility.
 */
@Stable
class PlayerSheetController(
    private val scope: CoroutineScope,
    initialExpanded: Boolean = false,
) {
    private val animatable = Animatable(if (initialExpanded) 1f else 0f)
    private var targetExpanded = initialExpanded
    private var rawDragProgress = if (initialExpanded) 1f else 0f

    /** Continuous expansion progress; 0f is collapsed, 1f is fully open (may slightly overshoot). */
    val progress: Float get() = animatable.value

    /** True while a user finger is actively driving the sheet. */
    var isDragging by mutableStateOf(false)
        private set

    /** True whenever the sheet is visible on screen or animating/dragging. */
    val isActive: Boolean get() = isDragging || targetExpanded || animatable.value > SETTLE_EPSILON

    /**
     * Syncs external boolean state (e.g. model.playerVisible) without interrupting an
     * in-flight gesture handoff animation already targeting the same state.
     */
    fun syncExpanded(expanded: Boolean) {
        if (isDragging || targetExpanded == expanded) return
        if (expanded) open() else close()
    }

    fun open(initialVelocity: Float = 0f) {
        isDragging = false
        targetExpanded = true
        scope.launch {
            animatable.animateTo(
                targetValue = 1f,
                animationSpec = OpenSpring,
                initialVelocity = initialVelocity.coerceIn(-MAX_PROGRESS_VELOCITY, MAX_PROGRESS_VELOCITY),
            )
        }
    }

    fun close(initialVelocity: Float = 0f) {
        isDragging = false
        targetExpanded = false
        scope.launch {
            animatable.animateTo(
                targetValue = 0f,
                animationSpec = CloseSpring,
                initialVelocity = initialVelocity.coerceIn(-MAX_PROGRESS_VELOCITY, MAX_PROGRESS_VELOCITY),
            )
        }
    }

    fun beginDrag() {
        isDragging = true
        rawDragProgress = animatable.value.coerceIn(0f, 1f)
        scope.launch { animatable.stop() }
    }

    /**
     * Advances the sheet from a vertical drag delta in pixels (positive = downward).
     * Pulling upward past fully-expanded applies gentle rubber-band resistance.
     */
    fun dragBy(deltaPx: Float, containerHeightPx: Float) {
        val height = containerHeightPx.coerceAtLeast(1f)
        rawDragProgress += -deltaPx / height
        val mapped = when {
            rawDragProgress < 0f -> 0f
            rawDragProgress > 1f -> 1f + rubberBand(rawDragProgress - 1f, limit = 0.045f)
            else -> rawDragProgress
        }
        scope.launch { animatable.snapTo(mapped) }
    }

    /**
     * Finishes an interactive drag with velocity handoff.
     * Returns true if the sheet commits to expanded (open), false if it commits to collapsed (closed).
     */
    fun endDrag(
        velocityYPx: Float,
        containerHeightPx: Float,
        fromExpanded: Boolean,
        dismissThresholdPx: Float,
        flingVelocityPx: Float,
    ): Boolean {
        isDragging = false
        val height = containerHeightPx.coerceAtLeast(1f)
        val progressVelocity = (-velocityYPx / height).coerceIn(-MAX_PROGRESS_VELOCITY, MAX_PROGRESS_VELOCITY)
        val current = animatable.value
        val shouldOpen = if (fromExpanded) {
            val draggedDownPx = (1f - current) * height
            val shouldDismiss = draggedDownPx > dismissThresholdPx ||
                current < 0.78f ||
                velocityYPx > flingVelocityPx
            !shouldDismiss
        } else {
            val draggedUpPx = current * height
            draggedUpPx > dismissThresholdPx * 0.75f ||
                current > 0.22f ||
                velocityYPx < -flingVelocityPx
        }
        targetExpanded = shouldOpen
        scope.launch {
            if (shouldOpen) {
                animatable.animateTo(
                    targetValue = 1f,
                    animationSpec = if (fromExpanded) SettleBackSpring else OpenSpring,
                    initialVelocity = progressVelocity,
                )
            } else {
                animatable.animateTo(
                    targetValue = 0f,
                    animationSpec = CloseSpring,
                    initialVelocity = progressVelocity,
                )
            }
        }
        return shouldOpen
    }

    fun cancelDrag(restoreExpanded: Boolean) {
        isDragging = false
        targetExpanded = restoreExpanded
        scope.launch {
            animatable.animateTo(
                targetValue = if (restoreExpanded) 1f else 0f,
                animationSpec = if (restoreExpanded) SettleBackSpring else CloseSpring,
            )
        }
    }

    companion object {
        const val SETTLE_EPSILON = 0.001f
        private const val MAX_PROGRESS_VELOCITY = 9f

        val OpenSpring = spring<Float>(
            dampingRatio = 0.84f,
            stiffness = 340f,
            visibilityThreshold = 0.0005f,
        )

        val CloseSpring = spring<Float>(
            dampingRatio = 0.92f,
            stiffness = 380f,
            visibilityThreshold = 0.0005f,
        )

        val SettleBackSpring = spring<Float>(
            dampingRatio = 0.80f,
            stiffness = 380f,
            visibilityThreshold = 0.0005f,
        )

        internal fun rubberBand(overshoot: Float, limit: Float): Float {
            val x = abs(overshoot)
            return (x * limit) / (x + limit * 2.2f)
        }
    }
}

@Composable
fun rememberPlayerSheetController(initialExpanded: Boolean = false): PlayerSheetController {
    val scope = rememberCoroutineScope()
    return remember(scope) { PlayerSheetController(scope, initialExpanded) }
}
