package org.michimusic.mobile.ui.components

/** Window constraints, not the physical display or an orientation assumption. */
internal data class UI9PlayerViewport(val compact: Boolean, val scroll: Boolean, val artworkHeightDp: Int)

internal fun ui9PlayerViewport(widthDp: Float, heightDp: Float, fontScale: Float,
                               fallbackWidthDp: Int, fallbackHeightDp: Int): UI9PlayerViewport {
    fun bound(measured: Float, fallback: Int): Int =
        if (measured.isFinite() && measured >= 0f) measured.toInt()
        else fallback.coerceAtLeast(0)
    val width = bound(widthDp, fallbackWidthDp)
    val height = bound(heightDp, fallbackHeightDp)
    val compact = height < 730 || !fontScale.isFinite() || fontScale > 1.15f || width < 340
    return UI9PlayerViewport(compact, shouldScrollNowPlaying(height, fontScale) || width < 340,
        scrollArtworkHeightDp(height).coerceAtMost((width - 36).coerceAtLeast(0)))
}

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

internal data class UI9MiniPlayerLayout(
    val rowPaddingDp: Int, val artDp: Int, val gapDp: Int, val endpointMaxDp: Int,
    val stackedTransport: Boolean = false, val verticalTransport: Boolean = false,
)

/** Width here is the measured surface, AFTER the outer screen margins.
 * Do not let a weighted opening target collapse between the two transport buttons. */
internal fun ui9MiniPlayerLayout(widthDp: Float, fontScale: Float): UI9MiniPlayerLayout {
    val width = if (widthDp.isFinite()) widthDp.coerceAtLeast(0f) else 360f
    val largeText = !fontScale.isFinite() || fontScale >= 1.30f
    val compact = width < 300f || largeText
    val padding = when { width < 60f -> 0; width < 240f -> 6; compact -> 8; else -> 12 }
    val usable = (width - 2 * padding).coerceAtLeast(0f)
    val stacked = usable < 96f + 6f + (if (largeText) 112f else 96f)
    val vertical = usable < 96f
    val titleBudget = usable - (if (stacked) 0f else 102f)
    val art = when {
        !compact && titleBudget >= 150f -> 42
        width >= 256f && titleBudget >= 134f -> 32
        else -> 0
    }
    val gap = when (art) { 42 -> 12; 32 -> 6; else -> 0 }
    return UI9MiniPlayerLayout(padding, art, gap,
        if (width < 240f) 36 else if (compact) 48 else 84, stacked, vertical)
}
internal data class UI9RemoteTransportLayout(val widthDp: Float, val paddingDp: Float, val stacked: Boolean)

/** The remote controls request 48 + 72 + 48dp. Avoid squeezing those native targets. */
internal fun ui9RemoteTransportLayout(availableDp: Float): UI9RemoteTransportLayout {
    val width = if (availableDp.isFinite()) availableDp.coerceIn(0f, 420f) else 420f
    val stacked = width < 168f
    val padding = if (stacked) 0f else ((width - 168f) / 2f).coerceIn(0f, 16f)
    return UI9RemoteTransportLayout(width, padding, stacked)
}
