package org.michimusic.mobile.artist

import kotlin.math.roundToInt

internal data class ArtistArtworkGalleryLayout(val columns: Int, val aspectRatio: Float)
/** A07: actual content width after padding, never orientation or device class alone. */
internal fun artistArtworkGalleryLayout(contentWidth: Float, fontScale: Float, hero: Boolean): ArtistArtworkGalleryLayout {
    val columns = when {
        !contentWidth.isFinite() || !fontScale.isFinite() || fontScale <= 0f || fontScale >= 1.6f -> 1
        contentWidth >= 608f && (contentWidth - 24f) / 3f >= 172f -> 3
        contentWidth >= 336f && (contentWidth - 12f) / 2f >= 156f -> 2
        else -> 1
    }
    return ArtistArtworkGalleryLayout(columns, if (hero) 16f / 9f else 1f)
}
internal fun artistArtworkFocusPercent(value: Float): Int =
    if (value.isFinite()) (value.coerceIn(0f, 1f) * 100f).roundToInt() else 50
