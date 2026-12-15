package org.michimusic.mobile.ui.motion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import org.michimusic.mobile.ui.theme.AeroGradientRole
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundIntensity
import org.michimusic.mobile.ui.theme.AeroNowPlayingBackgroundSpeed
import org.michimusic.mobile.ui.theme.aeroGradientStops

internal val AeroDynamicMeshBaseBrush: Brush =
    Brush.verticalGradient(listOf(Color(0xFF16111F), Color(0xFF0E0D16)))

internal fun aeroNowPlayingScrimBrush(
    intensity: AeroNowPlayingBackgroundIntensity,
): Brush {
    val lower = aeroNowPlayingVisualProfile(intensity).lowerScrimAlpha
    return Brush.verticalGradient(
        listOf(
            Color(0x08000000),
            Color(0x30080A12),
            Color(0xFF080A13).copy(alpha = lower),
        ),
    )
}

internal val AeroDynamicMeshHighContrastColor: Color =
    aeroGradientStops(AeroGradientRole.HeroToCanvas, highContrast = true).single()

/**
 * The single production draw program, also used by the deterministic bitmap
 * verification. One surface, four soft lobes, no blur, shader or audio analysis.
 */
internal fun DrawScope.drawAeroDynamicMesh(
    palette: AeroDynamicPalette,
    phase: Float,
    intensity: AeroNowPlayingBackgroundIntensity,
    drawPalette: Boolean,
    highContrast: Boolean,
    contrastColor: Color = AeroDynamicMeshHighContrastColor,
    baseBrush: Brush = AeroDynamicMeshBaseBrush,
    scrimBrush: Brush = aeroNowPlayingScrimBrush(intensity),
) {
    if (highContrast) {
        drawRect(color = contrastColor)
        return
    }
    drawRect(brush = baseBrush)
    if (!drawPalette) return
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    for (index in 0..3) {
        val lobe = aeroFluidLobe(index, phase, intensity)
        val color = when (index) {
            0 -> palette.upper
            1 -> palette.center
            2 -> aeroFluidColorBetween(palette.upper, palette.center, 0.42f)
            else -> palette.lower
        }
        drawRect(
            brush = Brush.radialGradient(
                0f to color.copy(alpha = 0.90f),
                0.36f to color.copy(alpha = 0.67f),
                0.76f to color.copy(alpha = 0.18f),
                1f to color.copy(alpha = 0f),
                center = Offset(w * lobe.x, h * lobe.y),
                radius = maxOf(w, h) * lobe.radius,
            ),
        )
    }
    drawRect(brush = scrimBrush)
}

private class RunLimitHolder {
    var elapsedNs: Long = 0L
}

private class AeroFluidTransitionHolder {
    var target: AeroDynamicPalette? = null
    var from: AeroDynamicPalette? = null
    var elapsedNs: Long = AERO_FLUID_TRANSITION_NS
    var previousBase: AeroDynamicPalette? = null
    var previousIntensity: AeroNowPlayingBackgroundIntensity? = null

    fun clear() {
        target = null
        from = null
        elapsedNs = AERO_FLUID_TRANSITION_NS
    }
}

/**
 * Shared renderer and single clock for Now Playing and the explicit Settings
 * preview. Frame state is read only during draw; policy decides whether its one
 * LaunchedEffect may drift, perform a finite transition, or must stay static.
 */
@Composable
internal fun AeroDynamicMeshSurface(
    basePalette: AeroDynamicPalette,
    intensity: AeroNowPlayingBackgroundIntensity,
    speed: AeroNowPlayingBackgroundSpeed,
    policy: AeroDynamicMeshPolicy,
    highContrast: Boolean,
    modifier: Modifier = Modifier,
    testTag: String = "aero_dynamic_mesh_background",
    onFramePhase: ((Float) -> Unit)? = null,
    onPaletteResolved: ((AeroDynamicPalette) -> Unit)? = null,
    /** Optional preview-only activation cap; production leaves it null. */
    maxRunMs: Long? = null,
    onRunLimitReached: (() -> Unit)? = null,
) {
    val targetPalette = remember(basePalette, intensity) {
        aeroNowPlayingBackgroundPalette(basePalette, intensity)
    }
    val frame = remember { mutableStateOf(AeroFluidFrame(targetPalette)) }
    val transition = remember { AeroFluidTransitionHolder() }
    val scrimBrush = remember(intensity) { aeroNowPlayingScrimBrush(intensity) }
    val phaseObserver by rememberUpdatedState(onFramePhase)
    val paletteObserver by rememberUpdatedState(onPaletteResolved)
    val runLimitObserver by rememberUpdatedState(onRunLimitReached)
    val runClock = remember { RunLimitHolder() }

    LaunchedEffect(targetPalette, policy.drawPalette, highContrast) {
        if (policy.drawPalette && !highContrast) paletteObserver?.invoke(targetPalette)
    }

    LaunchedEffect(targetPalette, basePalette, intensity, speed, policy, highContrast) {
        if (highContrast || !policy.drawPalette) {
            if (maxRunMs != null) runClock.elapsedNs = 0L
            transition.clear()
            return@LaunchedEffect
        }
        val windowAllowsMotion = policy.allowFiniteTransition || policy.allowDrift
        val intensityChangedWhileStill = transition.previousBase == basePalette &&
            transition.previousIntensity != intensity && !policy.allowDrift
        transition.previousBase = basePalette
        transition.previousIntensity = intensity
        if (!policy.allowFiniteTransition || intensityChangedWhileStill || !windowAllowsMotion) {
            frame.value = frame.value.copy(palette = targetPalette)
            transition.target = targetPalette
            transition.from = targetPalette
            transition.elapsedNs = AERO_FLUID_TRANSITION_NS
            return@LaunchedEffect
        }

        val currentShown = frame.value.palette
        val previousTarget = transition.target
        val from: AeroDynamicPalette
        var elapsed: Long
        if (previousTarget == targetPalette && transition.from != null) {
            from = requireNotNull(transition.from)
            elapsed = transition.elapsedNs
        } else {
            from = currentShown
            elapsed = if (currentShown == targetPalette) AERO_FLUID_TRANSITION_NS else 0L
            transition.target = targetPalette
            transition.from = from
            transition.elapsedNs = elapsed
        }
        val animate = policy.allowDrift
        if (maxRunMs != null && !animate) runClock.elapsedNs = 0L
        if (maxRunMs != null && animate && maxRunMs > 0L &&
            runClock.elapsedNs >= maxRunMs * 1_000_000L) {
            runLimitObserver?.invoke()
            return@LaunchedEffect
        }
        if (!animate && elapsed >= AERO_FLUID_TRANSITION_NS) {
            if (frame.value.palette != targetPalette) {
                frame.value = frame.value.copy(palette = targetPalette)
            }
            return@LaunchedEffect
        }

        var last = withFrameNanos { it }
        while (animate || elapsed < AERO_FLUID_TRANSITION_NS) {
            val now = withFrameNanos { it }
            val delta = aeroFluidFrameDelta(last, now)
            if (delta == 0L) continue
            last = now
            if (elapsed < AERO_FLUID_TRANSITION_NS) {
                elapsed = (elapsed + delta).coerceAtMost(AERO_FLUID_TRANSITION_NS)
                transition.elapsedNs = elapsed
            }
            val nextPhase = aeroDynamicMeshNextPhase(
                previous = frame.value.phase,
                enabled = animate,
                elapsedMillis = delta / 1_000_000f,
                periodMs = speed.periodMs.toFloat(),
            )
            val nextPalette = if (from == targetPalette) targetPalette
            else aeroFluidBlend(from, targetPalette, elapsed)
            frame.value = AeroFluidFrame(nextPalette, nextPhase)
            phaseObserver?.invoke(nextPhase)
            if (maxRunMs != null && animate) {
                runClock.elapsedNs += delta
                if (maxRunMs > 0L && runClock.elapsedNs >= maxRunMs * 1_000_000L) {
                    runLimitObserver?.invoke()
                    break
                }
            }
        }
    }

    Canvas(modifier = modifier.fillMaxSize().testTag(testTag)) {
        val current = frame.value
        drawAeroDynamicMesh(
            palette = current.palette,
            phase = current.phase,
            intensity = intensity,
            drawPalette = policy.drawPalette,
            highContrast = highContrast,
            baseBrush = AeroDynamicMeshBaseBrush,
            scrimBrush = scrimBrush,
        )
    }
}
