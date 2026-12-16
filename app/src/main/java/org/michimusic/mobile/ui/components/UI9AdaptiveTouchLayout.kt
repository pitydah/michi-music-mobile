package org.michimusic.mobile.ui.components

/** Keep primary controls within the central reach zone on expanded windows. */
internal data class UI9TransportLayout(val widthDp: Float, val compact: Boolean,
                                      val vertical: Boolean, val sideSlotDp: Float, val playSlotDp: Float)

internal fun ui9TransportLayout(availableDp: Float, minTargetDp: Float = 48f,
                                playWeight: Float = 1.35f): UI9TransportLayout {
    require(minTargetDp.isFinite() && minTargetDp > 0f && playWeight.isFinite() && playWeight >= 1f)
    val width = if (availableDp.isFinite()) availableDp.coerceIn(0f, 420f) else 420f
    val vertical = width < minTargetDp * 3f
    val compact = width < maxOf(280f, minTargetDp * (4f + playWeight))
    val side = when { vertical -> width; compact -> width / 3f; else -> width / (4f + playWeight) }
    return UI9TransportLayout(width, compact, vertical, side, if (compact) side else side * playWeight)
}

internal enum class MpxMiniPlayerProfile {
    NORMAL, COMPACT, NARROW, TIGHT, STACK, EXTREME, ACCESSIBLE, HEIGHT_LIMITED_HORIZONTAL,
}

internal data class UI9MiniPlayerLayout(
    val profile: MpxMiniPlayerProfile,
    val widthDp: Float,
    val rowPaddingDp: Int,
    val artDp: Int,
    val gapDp: Int,
    val stackedTransport: Boolean,
    val verticalTransport: Boolean,
    val openingWidthDp: Float,
    val textWidthDp: Float,
    val viable: Boolean = true,
    val accessible: Boolean = false,
    val effectiveScale: Float = 1f,
) {
    val horizontalTransport: Boolean get() = !stackedTransport
    val transportWidthDp: Float get() = if (stackedTransport && verticalTransport) 48f else 96f
}

private fun mpxFiniteWidth(widthDp: Float): Float =
    if (widthDp.isFinite()) widthDp.coerceAtLeast(0f) else 360f

private fun mpxAccessibleScale(fontScale: Float): Float =
    if (fontScale.isFinite() && fontScale > 0f) fontScale else 2f

private fun mpxStackedLayout(
    profile: MpxMiniPlayerProfile, width: Float, padding: Int, art: Int, gap: Int, scale: Float,
    accessible: Boolean,
): UI9MiniPlayerLayout {
    var p = padding
    var usable = (width - 2 * p).coerceAtLeast(0f)
    if (width >= 48f && usable < 48f) {
        // P=0 only when nominal padding would make a 48 dp target physically impossible.
        p = 0
        usable = width
    }
    val vertical = usable < 96f
    val textWidth = (usable - if (art > 0) art + gap else 0).coerceAtLeast(0f)
    return UI9MiniPlayerLayout(
        profile = profile,
        widthDp = width,
        rowPaddingDp = p,
        artDp = art,
        gapDp = if (art > 0) gap else 0,
        stackedTransport = true,
        verticalTransport = vertical,
        openingWidthDp = usable,
        textWidthDp = textWidth,
        viable = width >= 48f,
        accessible = accessible,
        effectiveScale = scale,
    )
}

/** Width here is the measured surface, AFTER the outer screen margins. */
internal fun ui9MiniPlayerLayout(widthDp: Float, fontScale: Float): UI9MiniPlayerLayout {
    val width = mpxFiniteWidth(widthDp)
    val scale = mpxAccessibleScale(fontScale)
    val accessible = !fontScale.isFinite() || fontScale <= 0f || fontScale >= 1.30f
    if (accessible) {
        val padding = when {
            width < 60f -> 0
            width < 240f -> 6
            else -> 8
        }
        val p = if (width < 60f) 0 else padding
        val usable = (width - 2 * p).coerceAtLeast(0f)
        val artCandidate = width >= 256f
        val withArtUsable = (usable - 36f - 6f).coerceAtLeast(0f)
        val minText = maxOf(96f, kotlin.math.ceil(96.0 * scale.toDouble()).toFloat())
        val retainArt = artCandidate && withArtUsable >= minText
        return mpxStackedLayout(MpxMiniPlayerProfile.ACCESSIBLE, width, p,
            if (retainArt) 36 else 0, 6, scale, accessible = true)
    }
    val base = when {
        width >= 316f -> Triple(MpxMiniPlayerProfile.NORMAL, 12, 48)
        width >= 270f -> Triple(MpxMiniPlayerProfile.COMPACT, 8, 36)
        width >= 240f -> Triple(MpxMiniPlayerProfile.NARROW, 8, 0)
        width >= 210f -> Triple(MpxMiniPlayerProfile.TIGHT, 6, 0)
        width >= 60f -> Triple(MpxMiniPlayerProfile.STACK, 6, 0)
        else -> return mpxStackedLayout(MpxMiniPlayerProfile.EXTREME, width, 0, 0, 0, scale, false)
    }
    val profile = base.first
    val p = base.second
    val art = base.third
    if (profile == MpxMiniPlayerProfile.STACK) {
        return mpxStackedLayout(profile, width, p, 0, 0, scale, accessible = false)
    }
    val gap = when (art) { 48 -> 8; 36 -> 6; else -> 0 }
    val usable = (width - 2 * p).coerceAtLeast(0f)
    val opening = (usable - 6f - 96f).coerceAtLeast(0f)
    val textWithArt = (opening - (if (art > 0) art + gap else 0)).coerceAtLeast(0f)
    if (opening >= 96f && textWithArt >= 96f) {
        return UI9MiniPlayerLayout(
            profile = profile, widthDp = width, rowPaddingDp = p, artDp = art, gapDp = gap,
            stackedTransport = false, verticalTransport = false,
            openingWidthDp = opening, textWidthDp = textWithArt, viable = width >= 48f,
            accessible = false, effectiveScale = scale,
        )
    }
    // Degrade to no artwork first, then to STACK if the opening/text budget still fails.
    val textNoArt = opening
    if (opening >= 96f && textNoArt >= 96f) {
        return UI9MiniPlayerLayout(
            profile = profile, widthDp = width, rowPaddingDp = p, artDp = 0, gapDp = 0,
            stackedTransport = false, verticalTransport = false,
            openingWidthDp = opening, textWidthDp = textNoArt, viable = width >= 48f,
            accessible = false, effectiveScale = scale,
        )
    }
    return mpxStackedLayout(MpxMiniPlayerProfile.STACK, width, 6, 0, 0, scale, accessible = false)
}

internal fun mpxSurfaceWidthDp(availableWidthDp: Float, dockSurfaceWidthDp: Float?, dockVisible: Boolean): Float {
    val available = if (availableWidthDp.isFinite()) availableWidthDp.coerceAtLeast(0f) else 360f
    if (dockVisible && dockSurfaceWidthDp != null && dockSurfaceWidthDp.isFinite() &&
        dockSurfaceWidthDp >= 48f && dockSurfaceWidthDp <= available) {
        return minOf(420f, dockSurfaceWidthDp)
    }
    val margin = minOf(16f, maxOf(0f, (available - 48f) / 2f))
    return minOf(420f, maxOf(0f, available - 2f * margin))
}

internal fun mpxNaturalSurfaceHeightDp(layout: UI9MiniPlayerLayout, textHeightDp: Float): Float {
    val text = if (textHeightDp.isFinite()) textHeightDp.coerceAtLeast(0f) else 52f
    val openingHeight = maxOf(48f, text, layout.artDp.toFloat())
    val body = if (layout.stackedTransport) {
        openingHeight + 4f + if (layout.verticalTransport) 96f else 48f
    } else openingHeight
    return 6f + body + 8f
}

internal enum class MpxChromeMode { NORMAL, HEIGHT_LIMITED_HORIZONTAL, SCROLL, HIDDEN }

internal data class MpxMiniPlayerPlan(
    val mode: MpxChromeMode,
    val widthDp: Float,
    val horizontalMarginDp: Float,
    val layout: UI9MiniPlayerLayout?,
    val surfaceHeightDp: Float,
    val occupancyHeightDp: Float,
    val viewportHeightDp: Float,
) {
    val visible: Boolean get() = mode != MpxChromeMode.HIDDEN
    val scrollable: Boolean get() = mode == MpxChromeMode.SCROLL
    val surfaceWidthDp: Float get() = layout?.widthDp ?: widthDp
}

internal fun mpxHeightLimitedHorizontalLayout(
    base: UI9MiniPlayerLayout, widthDp: Float, density: Float,
): UI9MiniPlayerLayout? {
    val p = if (base.widthDp >= 48f && (base.widthDp - 2 * base.rowPaddingDp) < 48f) 0 else base.rowPaddingDp
    val usable = (widthDp - 2 * p).coerceAtLeast(0f)
    val opening = (usable - 6f - 96f).coerceAtLeast(0f)
    val scale = base.effectiveScale
    val minText = maxOf(96f, kotlin.math.ceil(96.0 * scale.toDouble()).toFloat())
    if (opening < minText || widthDp < 48f) return null
    val targetPx = kotlin.math.ceil(48.0 * density.toDouble()).toFloat()
    if (usable * density + 0.001f < targetPx) return null
    return UI9MiniPlayerLayout(
        profile = MpxMiniPlayerProfile.HEIGHT_LIMITED_HORIZONTAL,
        widthDp = widthDp,
        rowPaddingDp = p,
        artDp = 0,
        gapDp = 0,
        stackedTransport = false,
        verticalTransport = false,
        openingWidthDp = opening,
        textWidthDp = opening,
        viable = true,
        accessible = base.accessible,
        effectiveScale = scale,
    )
}

/**
 * Single deterministic host plan: width, profile, natural height, exceptional
 * height-limited horizontal fallback, bounded scroll or explicit removal.
 */
internal fun mpxMiniPlayerPlan(
    availableWidthDp: Float,
    availableHeightDp: Float?,
    dockSurfaceWidthDp: Float?,
    dockVisible: Boolean,
    fontScale: Float,
    textHeightDp: Float,
    density: Float = 1f,
): MpxMiniPlayerPlan {
    val available = if (availableWidthDp.isFinite()) availableWidthDp.coerceAtLeast(0f) else 360f
    val width = mpxSurfaceWidthDp(available, dockSurfaceWidthDp, dockVisible)
    val margin = if (dockVisible && dockSurfaceWidthDp != null && dockSurfaceWidthDp.isFinite() &&
        dockSurfaceWidthDp >= 48f && dockSurfaceWidthDp <= available && dockSurfaceWidthDp <= 420f) {
        ((available - width) / 2f).coerceAtLeast(0f)
    } else {
        minOf(16f, maxOf(0f, (available - 48f) / 2f))
    }
    val base = ui9MiniPlayerLayout(width, fontScale)
    val safeDensity = if (density.isFinite() && density > 0f) density else 1f
    val targetPx = kotlin.math.ceil(48.0 * safeDensity.toDouble()).toFloat()
    val physicalWidthOk = width * safeDensity + 0.001f >= targetPx && base.viable
    if (!physicalWidthOk) {
        return MpxMiniPlayerPlan(MpxChromeMode.HIDDEN, width, margin, null, 0f, 0f, 0f)
    }
    val text = if (textHeightDp.isFinite()) textHeightDp.coerceAtLeast(0f) else 52f
    val naturalSurface = mpxNaturalSurfaceHeightDp(base, text)
    val naturalOccupancy = naturalSurface + 8f
    if (availableHeightDp == null || !availableHeightDp.isFinite()) {
        return MpxMiniPlayerPlan(MpxChromeMode.NORMAL, width, margin, base,
            naturalSurface, naturalOccupancy, naturalOccupancy - 8f)
    }
    val availableHeight = availableHeightDp.coerceAtLeast(0f)
    val targetDp = 48f
    val budgetDp = (availableHeight - targetDp).coerceAtLeast(0f)
    if (naturalOccupancy <= budgetDp + 0.001f) {
        return MpxMiniPlayerPlan(MpxChromeMode.NORMAL, width, margin, base,
            naturalSurface, naturalOccupancy, naturalOccupancy - 8f)
    }
    if (base.profile == MpxMiniPlayerProfile.STACK || base.profile == MpxMiniPlayerProfile.ACCESSIBLE) {
        val limited = mpxHeightLimitedHorizontalLayout(base, width, safeDensity)
        if (limited != null) {
            val limitedSurface = mpxNaturalSurfaceHeightDp(limited, text)
            val limitedOccupancy = limitedSurface + 8f
            if (limitedOccupancy <= budgetDp + 0.001f) {
                return MpxMiniPlayerPlan(MpxChromeMode.HEIGHT_LIMITED_HORIZONTAL, width, margin, limited,
                    limitedSurface, limitedOccupancy, limitedOccupancy - 8f)
            }
        }
    }
    // Bounded scroll region: budget includes the 4+4 outer margins; viewport is budget-8.
    val availableHeightPx = availableHeight * safeDensity
    val marginPx = 4f * safeDensity
    val budgetPx = (availableHeightPx - targetPx).coerceAtLeast(0f)
    val innerViewportMaxPx = (budgetPx - marginPx - marginPx).coerceAtLeast(0f)
    if (budgetPx >= 56f * safeDensity - 0.001f && innerViewportMaxPx >= targetPx - 0.001f) {
        val occupancy = budgetPx / safeDensity
        val viewport = innerViewportMaxPx / safeDensity
        return MpxMiniPlayerPlan(MpxChromeMode.SCROLL, width, margin, base,
            naturalSurface, occupancy, viewport)
    }
    return MpxMiniPlayerPlan(MpxChromeMode.HIDDEN, width, margin, null, 0f, 0f, 0f)
}

internal data class UI9RemoteTransportLayout(val widthDp: Float, val paddingDp: Float, val stacked: Boolean)

/** The remote controls request 48 + 72 + 48dp. Avoid squeezing those native targets. */
internal fun ui9RemoteTransportLayout(availableDp: Float): UI9RemoteTransportLayout {
    val width = if (availableDp.isFinite()) availableDp.coerceIn(0f, 420f) else 420f
    val stacked = width < 168f
    val padding = if (stacked) 0f else ((width - 168f) / 2f).coerceIn(0f, 16f)
    return UI9RemoteTransportLayout(width, padding, stacked)
}
