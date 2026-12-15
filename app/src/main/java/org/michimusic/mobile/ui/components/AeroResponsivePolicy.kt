package org.michimusic.mobile.ui.components

/** Decisions use dp and font scale, with no Android dependencies for JVM regression tests. */
fun shouldStackAudioActions(availableWidthDp: Float, fontScale: Float): Boolean =
    !availableWidthDp.isFinite() || availableWidthDp < 350f ||
        !fontScale.isFinite() || fontScale >= 1.30f

internal data class UI9NowPlayingSpacing(
    val horizontalMarginDp: Float,
    val topMarginDp: Float,
    val bottomMarginDp: Float,
    val headerToArtworkDp: Float,
    val artworkToMetadataDp: Float,
    val metadataToSeekerDp: Float,
    val seekerToTransportDp: Float,
    val transportToActionsDp: Float,
    val actionsToFooterDp: Float,
) {
    val externalGapsDp: List<Float> get() = listOf(
        headerToArtworkDp,
        artworkToMetadataDp,
        metadataToSeekerDp,
        seekerToTransportDp,
        transportToActionsDp,
        actionsToFooterDp,
    )
    val externalGapTotalDp: Float get() = externalGapsDp.sum()
}

internal val UI9_NOW_PLAYING_NORMAL_SPACING = UI9NowPlayingSpacing(
    horizontalMarginDp = 18f,
    topMarginDp = 8f,
    bottomMarginDp = 8f,
    headerToArtworkDp = 8f,
    artworkToMetadataDp = 12f,
    metadataToSeekerDp = 8f,
    seekerToTransportDp = 4f,
    transportToActionsDp = 8f,
    actionsToFooterDp = 8f,
)

internal val UI9_NOW_PLAYING_COMPACT_SPACING = UI9NowPlayingSpacing(
    horizontalMarginDp = 18f,
    topMarginDp = 6f,
    bottomMarginDp = 6f,
    headerToArtworkDp = 6f,
    artworkToMetadataDp = 8f,
    metadataToSeekerDp = 6f,
    seekerToTransportDp = 4f,
    transportToActionsDp = 4f,
    actionsToFooterDp = 4f,
)

internal const val UI9_NOW_PLAYING_PREFERRED_ARTWORK_DP = 144f
internal const val UI9_NOW_PLAYING_MIN_FIT_ARTWORK_DP = 96f

internal data class UI9NowPlayingLayoutInput(
    val safeWidthDp: Float,
    val safeHeightDp: Float,
    val fontScale: Float,
    val headerHeightDp: Float,
    val metadataNormalHeightDp: Float,
    val metadataCompactHeightDp: Float,
    val seekerHeightDp: Float,
    val transportHeightDp: Float,
    val actionsHeightDp: Float,
    val footerHeightDp: Float,
)

internal data class UI9NowPlayingLayoutMetrics(
    val compact: Boolean,
    val scrollable: Boolean,
    val spacing: UI9NowPlayingSpacing,
    val contentWidthDp: Float,
    val artworkSideDp: Float,
    val contentHeightDp: Float,
    val layoutHeightDp: Float,
)

private fun ui9NowPlayingFixedHeightDp(
    input: UI9NowPlayingLayoutInput,
    spacing: UI9NowPlayingSpacing,
    metadataHeightDp: Float,
): Float = spacing.topMarginDp + spacing.bottomMarginDp + spacing.externalGapTotalDp +
    input.headerHeightDp + metadataHeightDp + input.seekerHeightDp +
    input.transportHeightDp + input.actionsHeightDp + input.footerHeightDp

/**
 * Single vertical budget for Now Playing. All block heights are measured real
 * Compose heights; only the artwork is flexible. [forcedCompact] lets the
 * layout keep the profile it selected after replacing the text estimate with
 * the measured metadata height, so a measurement never triggers a profile loop.
 */
internal fun ui9NowPlayingLayoutMetrics(
    input: UI9NowPlayingLayoutInput,
    forcedCompact: Boolean? = null,
): UI9NowPlayingLayoutMetrics {
    val width = if (input.safeWidthDp.isFinite()) input.safeWidthDp.coerceAtLeast(0f) else 0f
    val height = if (input.safeHeightDp.isFinite()) input.safeHeightDp.coerceAtLeast(0f) else 0f
    val fontScale = input.fontScale
    val normalFixed = ui9NowPlayingFixedHeightDp(
        input, UI9_NOW_PLAYING_NORMAL_SPACING, input.metadataNormalHeightDp,
    )
    val compactFixed = ui9NowPlayingFixedHeightDp(
        input, UI9_NOW_PLAYING_COMPACT_SPACING, input.metadataCompactHeightDp,
    )
    val compactByDimensions = width < 340f || !fontScale.isFinite() || fontScale > 1.15f
    val normalRemaining = height - normalFixed
    val compactRemaining = height - compactFixed
    val compact = forcedCompact ?: (
        compactByDimensions ||
            (normalRemaining < UI9_NOW_PLAYING_PREFERRED_ARTWORK_DP &&
                compactRemaining > normalRemaining)
        )
    val spacing = if (compact) UI9_NOW_PLAYING_COMPACT_SPACING else UI9_NOW_PLAYING_NORMAL_SPACING
    val metadataHeight = if (compact) input.metadataCompactHeightDp else input.metadataNormalHeightDp
    val fixedHeight = ui9NowPlayingFixedHeightDp(input, spacing, metadataHeight)
    val contentWidth = (width - spacing.horizontalMarginDp * 2f).coerceAtLeast(0f)
    val remaining = height - fixedHeight
    val minimumFitArtwork = minOf(UI9_NOW_PLAYING_MIN_FIT_ARTWORK_DP, contentWidth)
    val scrollable = remaining < minimumFitArtwork
    val artworkSide = if (scrollable) {
        minOf(contentWidth, maxOf(UI9_NOW_PLAYING_PREFERRED_ARTWORK_DP, minimumFitArtwork))
    } else {
        minOf(contentWidth, remaining.coerceAtLeast(0f))
    }
    val contentHeight = fixedHeight + artworkSide
    return UI9NowPlayingLayoutMetrics(
        compact = compact,
        scrollable = scrollable,
        spacing = spacing,
        contentWidthDp = contentWidth,
        artworkSideDp = artworkSide,
        contentHeightDp = contentHeight,
        layoutHeightDp = maxOf(height, contentHeight),
    )
}
