package org.michimusic.mobile.ui.motion

import android.graphics.Bitmap

/** Semantic identity of one effective palette extraction request. Speed/intensity
 * are intentionally absent: changing them never invalidates or re-runs resolution. */
internal sealed interface AeroPaletteRequestKey {
    val owner: AeroTrackArtSnapshot

    data class Local(
        override val owner: AeroTrackArtSnapshot,
        val source: AeroLocalPaletteSource,
    ) : AeroPaletteRequestKey

    data class Remote(
        override val owner: AeroTrackArtSnapshot,
        val receipt: AeroVisibleArtwork,
        val bitmap: Bitmap,
    ) : AeroPaletteRequestKey
}

internal data class AeroPaletteRequest(
    val token: Long,
    val key: AeroPaletteRequestKey,
)

internal data class AeroPaletteResolution(
    val token: Long,
    val key: AeroPaletteRequestKey,
    val palette: AeroDynamicPalette,
) {
    val owner: AeroTrackArtSnapshot get() = key.owner
}

/** Local generation gate for the single resolver active on one surface. */
internal class AeroPaletteResolutionGate {
    private var generation = 0L
    private var activeToken = 0L
    private var activeOwner: AeroTrackArtSnapshot? = null

    fun begin(owner: AeroTrackArtSnapshot): Long {
        generation += 1L
        activeToken = generation
        activeOwner = owner
        return activeToken
    }

    fun invalidate() {
        generation += 1L
        activeToken = generation
        activeOwner = null
    }

    fun isCurrent(token: Long, owner: AeroTrackArtSnapshot?): Boolean =
        token > 0L && token == activeToken && owner != null && owner == activeOwner
}
