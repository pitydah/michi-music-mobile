package org.michimusic.mobile.ui.components

import kotlin.math.max

/**
 * MPX-01 Aero Pulse Precision — pure geometry and temporal validation.
 *
 * The band belongs to the bottom 8 dp of the card surface. Coordinates here are
 * local pixels to the AeroSurface; callers convert dp once through [density].
 */
internal data class MpxPulseGeometry(
    val valid: Boolean,
    val bandTopPx: Float = 0f,
    val bandBottomPx: Float = 0f,
    val railLeftPx: Float = 0f,
    val railRightPx: Float = 0f,
    val railTopPx: Float = 0f,
    val railBottomPx: Float = 0f,
    val railWidthPx: Float = 0f,
    val fillStartPx: Float = 0f,
    val fillEndPx: Float = 0f,
    val fillWidthPx: Float = 0f,
    val hasFill: Boolean = false,
    val markerLeftPx: Float? = null,
    val markerTopPx: Float = 0f,
    val markerWidthPx: Float = 0f,
    val markerHeightPx: Float = 0f,
    val hasMarker: Boolean = false,
    val rtl: Boolean = false,
)

internal const val MPX_SURFACE_CORNER_RADIUS_DP = 16f
internal const val MPX_PULSE_BAND_DP = 8f
internal const val MPX_PULSE_RAIL_DP = 2f
internal const val MPX_PULSE_MARKER_WIDTH_DP = 2.5f
internal const val MPX_PULSE_MARKER_HEIGHT_DP = 8f

internal fun mpxPulseGeometry(
    widthPx: Float,
    heightPx: Float,
    paddingDp: Float,
    density: Float,
    fraction: Float?,
    rtl: Boolean,
): MpxPulseGeometry {
    if (!widthPx.isFinite() || !heightPx.isFinite() || !density.isFinite() || density <= 0f) {
        return MpxPulseGeometry(valid = false)
    }
    if (widthPx <= 0f || heightPx <= 0f || !paddingDp.isFinite()) {
        return MpxPulseGeometry(valid = false)
    }
    val bandHeightPx = MPX_PULSE_BAND_DP * density
    if (heightPx + 0.001f < bandHeightPx) return MpxPulseGeometry(valid = false)
    val safePadding = paddingDp.coerceAtLeast(0f)
    val q = max(safePadding, MPX_SURFACE_CORNER_RADIUS_DP + 1f)
    val left = q * density
    val right = widthPx - left
    val railWidth = right - left
    if (!railWidth.isFinite() || railWidth <= 0f) return MpxPulseGeometry(valid = false)

    val bandTop = heightPx - bandHeightPx
    val bandBottom = heightPx
    val centerY = heightPx - bandHeightPx / 2f
    val railHalf = MPX_PULSE_RAIL_DP * density / 2f
    val railTop = centerY - railHalf
    val railBottom = centerY + railHalf

    val safeFraction = fraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val markerWidth = MPX_PULSE_MARKER_WIDTH_DP * density
    val markerHeight = MPX_PULSE_MARKER_HEIGHT_DP * density
    val hasMarker = safeFraction != null && railWidth >= markerWidth
    val hasFill = safeFraction != null && safeFraction > 0f
    val fillWidth = if (hasFill) safeFraction!! * railWidth else 0f
    val fillStart = if (rtl) right - fillWidth else left
    val fillEnd = if (rtl) right else left + fillWidth
    val markerLeft = if (hasMarker) {
        val half = markerWidth / 2f
        val center = if (rtl) {
            right - half - safeFraction!! * (railWidth - markerWidth)
        } else {
            left + half + safeFraction!! * (railWidth - markerWidth)
        }
        center - half
    } else null

    return MpxPulseGeometry(
        valid = true,
        bandTopPx = bandTop,
        bandBottomPx = bandBottom,
        railLeftPx = left,
        railRightPx = right,
        railTopPx = railTop,
        railBottomPx = railBottom,
        railWidthPx = railWidth,
        fillStartPx = fillStart,
        fillEndPx = fillEnd,
        fillWidthPx = fillWidth,
        hasFill = hasFill,
        markerLeftPx = markerLeft,
        markerTopPx = bandTop,
        markerWidthPx = markerWidth,
        markerHeightPx = markerHeight,
        hasMarker = hasMarker,
        rtl = rtl,
    )
}

private const val MPX_TIME_UNSET = -9223372036854775807L

/**
 * A coherent temporal sample for one visible musical identity. Position and
 * duration are consumed together; a missing/invalid pair never fabricates 0%.
 */
data class MpxTemporalSample(
    val identityKey: String = "",
    val positionMs: Long? = null,
    val durationMs: Long? = null,
    val valid: Boolean = false,
    val stale: Boolean = false,
) {
    internal val hasKnownDuration: Boolean
        get() = durationMs != null && durationMs > 0L &&
            durationMs != MPX_TIME_UNSET && durationMs != Long.MAX_VALUE
    internal val hasKnownPosition: Boolean
        get() = positionMs != null && positionMs >= 0L &&
            positionMs != MPX_TIME_UNSET && positionMs != Long.MAX_VALUE
}

/** Position/duration in ms, validated independently of UI preferences. */
internal fun mpxProgressFraction(positionMs: Long?, durationMs: Long?): Float? {
    if (positionMs == null || durationMs == null) return null
    if (durationMs <= 0L || durationMs == MPX_TIME_UNSET || durationMs == Long.MAX_VALUE) return null
    if (positionMs < 0L || positionMs == MPX_TIME_UNSET || positionMs == Long.MAX_VALUE) return null
    val fraction = positionMs.toDouble() / durationMs.toDouble()
    if (!fraction.isFinite()) return null
    return fraction.coerceIn(0.0, 1.0).toFloat()
}

/**
 * Draw/semantics read this with the stable UI identity key. A sample belonging
 * to another identity is treated as unknown until the visible state matches.
 */
internal fun mpxCompatibleFraction(sample: MpxTemporalSample?, visibleIdentityKey: String): Float? {
    if (sample == null || !sample.valid || sample.identityKey != visibleIdentityKey) return null
    return mpxProgressFraction(sample.positionMs, sample.durationMs)
}

/** Builds a sample from a coherent presentation snapshot and its remote evidence. */
internal fun mpxTemporalSample(
    identityKey: String,
    positionMs: Long?,
    durationMs: Long?,
    stale: Boolean = false,
): MpxTemporalSample {
    val fraction = mpxProgressFraction(positionMs, durationMs)
    return if (fraction == null) {
        MpxTemporalSample(identityKey = identityKey, positionMs = positionMs, durationMs = durationMs,
            valid = false, stale = stale)
    } else {
        MpxTemporalSample(identityKey = identityKey, positionMs = positionMs, durationMs = durationMs,
            valid = true, stale = stale)
    }
}
