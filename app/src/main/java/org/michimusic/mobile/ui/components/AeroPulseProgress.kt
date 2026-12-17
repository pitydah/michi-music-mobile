package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.LayoutDirection as ComposeLayoutDirection

/**
 * Production Aero Pulse draw path. The modifier wraps the AeroSurface so
 * drawContent() renders the canonical material, children and border first;
 * only then is the static pulse painted inside the same rounded clip.
 */
internal fun Modifier.mpxPulseOverlay(
    paddingDp: Float,
    palette: MpxResolvedPalette,
    sampleState: State<MpxTemporalSample>,
    identityKey: String,
    shape: Shape,
    densityScale: Float,
): Modifier = drawWithCache {
    val widthPx = size.width
    val heightPx = size.height
    val safeDensity = if (densityScale.isFinite() && densityScale > 0f) densityScale else 1f
    val rtl = layoutDirection == ComposeLayoutDirection.Rtl
    val base = mpxPulseGeometry(widthPx, heightPx, paddingDp, safeDensity, null, rtl)
    if (!base.valid) {
        return@drawWithCache onDrawWithContent { drawContent() }
    }
    val outline = shape.createOutline(size, layoutDirection, this)
    val clip = Path().apply { addOutline(outline) }
    val railHeight = base.railBottomPx - base.railTopPx
    val railRadius = CornerRadius(minOf(railHeight / 2f, base.railWidthPx / 2f))
    val brush: Brush = if (palette.highContrast || palette.fallbackSolid || palette.pulseStart == palette.pulseEnd) {
        SolidColor(palette.pulseStart)
    } else {
        Brush.horizontalGradient(
            colors = if (rtl) listOf(palette.pulseEnd, palette.pulseStart)
            else listOf(palette.pulseStart, palette.pulseEnd),
            startX = base.railLeftPx,
            endX = base.railRightPx,
        )
    }
    onDrawWithContent {
        drawContent()
        val sample = sampleState.value
        val fraction = mpxCompatibleFraction(sample, identityKey)
        val geometry = if (fraction == null) base else {
            mpxPulseGeometry(widthPx, heightPx, paddingDp, safeDensity, fraction, rtl)
        }
        clipPath(clip) {
            drawRoundRect(
                color = if (fraction == null) palette.unknownRail else palette.rail,
                topLeft = Offset(base.railLeftPx, base.railTopPx),
                size = Size(base.railWidthPx, railHeight),
                cornerRadius = railRadius,
            )
            if (fraction != null && geometry.valid) {
                if (geometry.hasFill && geometry.fillWidthPx > 0f) {
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(geometry.fillStartPx, base.railTopPx),
                        size = Size(geometry.fillWidthPx, railHeight),
                        cornerRadius = CornerRadius(minOf(railHeight / 2f, geometry.fillWidthPx / 2f)),
                    )
                }
                val markerLeft = geometry.markerLeftPx
                if (geometry.hasMarker && markerLeft != null) {
                    drawRoundRect(
                        color = palette.marker,
                        topLeft = Offset(markerLeft, geometry.markerTopPx),
                        size = Size(geometry.markerWidthPx, geometry.markerHeightPx),
                        cornerRadius = CornerRadius(geometry.markerWidthPx / 2f),
                    )
                }
            }
        }
    }
}

/**
 * Passive 8 dp semantic band. It draws nothing itself: the cached overlay above
 * paints rail/marker. Reading the State happens only in the semantics block.
 */
@Composable
internal fun MpxPulseBand(
    sampleState: State<MpxTemporalSample>,
    identityKey: String,
    paddingDp: Int,
    modifier: Modifier = Modifier,
) {
    val recompositionProbe = LocalMpxRecompositionProbe.current
    SideEffect { recompositionProbe?.invoke("pulse") }
    val q = maxOf(paddingDp.toFloat(), MPX_SURFACE_CORNER_RADIUS_DP + 1f)
    val progressLabel = stringResource(org.michimusic.mobile.R.string.mpx_progress)
    val unknownDurationLabel = stringResource(org.michimusic.mobile.R.string.mpx_duration_unknown)
    val unknownPositionLabel = stringResource(org.michimusic.mobile.R.string.mpx_position_unknown)
    val staleLabel = stringResource(org.michimusic.mobile.R.string.mpx_progress_stale)
    Box(modifier = modifier.fillMaxWidth().padding(horizontal = q.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(MPX_PULSE_BAND_DP.dp)
                .testTag("mini_player_pulse")
                .semantics {
                    val sample = sampleState.value
                    val compatible = sample.valid && sample.identityKey == identityKey
                    val fraction = mpxCompatibleFraction(sample, identityKey)
                    contentDescription = when {
                        compatible -> progressLabel
                        !sample.hasKnownDuration -> unknownDurationLabel
                        else -> unknownPositionLabel
                    }
                    if (fraction != null) {
                        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                        if (sample.stale) stateDescription = staleLabel
                    } else {
                        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    }
                },
        )
    }
}

/** Small bounded helper to retain the last accredited sample while an authority is stale. */
internal class MpxTemporalProjection {
    private var last: MpxTemporalSample? = null

    fun update(
        identityKey: String,
        positionMs: Long?,
        durationMs: Long?,
        temporalValid: Boolean,
        stale: Boolean,
    ): MpxTemporalSample {
        val fresh = if (temporalValid) {
            mpxTemporalSample(identityKey, positionMs, durationMs, stale)
        } else {
            MpxTemporalSample(identityKey = identityKey, positionMs = positionMs, durationMs = durationMs,
                valid = false, stale = stale)
        }
        if (stale && temporalValid) {
            val previous = last
            if (previous != null && previous.valid && previous.identityKey == identityKey) {
                return previous.copy(stale = true).also { last = it }
            }
            // Stale freezes the last accredited sample of this same identity; it
            // never becomes the first valid sample for a new/revoked identity.
            val unknown = MpxTemporalSample(
                identityKey = identityKey,
                positionMs = positionMs,
                durationMs = durationMs,
                valid = false,
                stale = true,
            )
            last = unknown
            return unknown
        }
        last = fresh
        return fresh
    }

    fun peek(): MpxTemporalSample? = last

    fun reset() {
        last = null
    }
}
