package com.aethertube.app.bitchord.player

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * Ported from BitChord (github.com/kushagrasinghx/BitChord),
 * app/.../ui/player/PlayerSheetMotion.kt — the spring every open and close
 * runs on: critically damped, so it never bounces, with about 0.45s of
 * response, which leaves briskly and then spends most of its time settling.
 * Adapted for AetherTube: the full-screen lyrics sheet opens over the music
 * player instead of an M3 modal sheet, so the window-touch tricks the
 * original needed (its sheet lives in its own window) do not apply, and the
 * class keeps only the held-position, pull and flick logic.
 */
private const val SLIDE_STIFFNESS = 195f

/** Close enough to stop, in pixels — rather than a spring's whole long tail. */
private const val SLIDE_SETTLED_PX = 0.5f

/** How fast a release has to be, in pixels a second, to be a flick. */
private const val FLING_VELOCITY_PX_S = 1_500f

@Stable
class BitchordSheetMotion(
    private val scope: CoroutineScope,
    private val shown: () -> Boolean,
    private val setShown: (Boolean) -> Unit,
) {
    /** 0 fully open; grows with how far the sheet has been pulled down. NaN when it stands where the host put it. */
    var held by mutableFloatStateOf(Float.NaN)
        private set

    /** Whether the app, not the sheet's own layout, is placing the sheet. */
    val holding: Boolean get() = !held.isNaN()

    /** How far the sheet travels from fully open to gone, in pixels. */
    var travel by mutableFloatStateOf(0f)

    private var settle: Job? = null
    private var closing = false
    private var pullStartNanos = 0L
    private var pullStartAt = 0f

    /** The sheet's offset this frame, in pixels below fully open. */
    fun position(): Float = if (holding) held else 0f

    fun open() {
        if (shown()) {
            if (closing && holding) {
                settle?.cancel()
                closing = false
                val from = held
                settle = scope.launch { slide(from, 0f); held = Float.NaN }
            }
            return
        }
        settle?.cancel()
        closing = false
        held = travel
        setShown(true)
        settle = scope.launch {
            slide(from = travel, to = 0f)
            held = Float.NaN
        }
    }

    /** A drag while the sheet is open: the sheet follows the finger down. */
    fun drag(delta: Float) {
        if (!holding && delta > 0f) {
            settle?.cancel()
            closing = false
            held = 0f
            pullStartAt = held
            pullStartNanos = System.nanoTime()
        }
        settle?.cancel()
        held = (if (held.isNaN()) 0f else held + delta).coerceIn(0f, travel)
    }

    fun release(velocity: Float) {
        if (!holding) return
        val seconds = (System.nanoTime() - pullStartNanos) / 1e9f
        val average = if (seconds > 0f) (held - pullStartAt) / seconds else 0f
        val speed = if (abs(average) > abs(velocity)) average else velocity
        val flick = abs(speed) >= FLING_VELOCITY_PX_S
        val open = if (flick) speed < 0f else held < travel / 2f
        closing = !open
        val from = held
        settle = scope.launch {
            slide(from = from, to = if (open) 0f else travel, velocity = speed)
            if (open) held = Float.NaN else setShown(false)
        }
    }

    /** From the host, once the sheet has left composition. */
    fun onSheetGone() {
        closing = false
        settle?.cancel()
        held = Float.NaN
    }

    private suspend fun slide(from: Float, to: Float, velocity: Float = 0f) {
        animate(
            initialValue = from,
            targetValue = to,
            initialVelocity = velocity,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = SLIDE_STIFFNESS,
                visibilityThreshold = SLIDE_SETTLED_PX,
            ),
        ) { value, _ ->
            held = value.coerceIn(0f, travel)
        }
    }
}
