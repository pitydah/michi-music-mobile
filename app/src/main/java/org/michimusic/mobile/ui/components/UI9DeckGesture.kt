package org.michimusic.mobile.ui.components

import kotlin.math.abs

internal enum class UI9DeckAxis { HORIZONTAL, VERTICAL }
internal enum class UI9DeckClaim { WAIT, OWN, REJECT }

/** Direction is physical; navigation semantics belong to each existing deck. */
internal fun ui9DeckClaim(axis: UI9DeckAxis, dx: Float, dy: Float, slop: Float): UI9DeckClaim {
    if (!dx.isFinite() || !dy.isFinite() || !slop.isFinite() || slop <= 0f) return UI9DeckClaim.REJECT
    val along = abs(if (axis == UI9DeckAxis.HORIZONTAL) dx else dy)
    val cross = abs(if (axis == UI9DeckAxis.HORIZONTAL) dy else dx)
    if (maxOf(along, cross) < slop) return UI9DeckClaim.WAIT
    return if (along >= slop && along >= cross * 1.25f) UI9DeckClaim.OWN else UI9DeckClaim.REJECT
}

internal data class UI9DeckRelease(val dx: Float, val dy: Float, val velocityX: Float, val velocityY: Float,
                                   private val permit: UI9GesturePermit? = null) {
    fun lifetimeCurrent(): Boolean = permit?.lifetimeCurrent() != false
    fun along(axis: UI9DeckAxis) = if (axis == UI9DeckAxis.HORIZONTAL) dx else dy
    fun velocity(axis: UI9DeckAxis) = if (axis == UI9DeckAxis.HORIZONTAL) velocityX else velocityY
    fun isDirectional(axis: UI9DeckAxis): Boolean {
        if (!dx.isFinite() || !dy.isFinite() || !velocityX.isFinite() || !velocityY.isFinite()) return false
        val a = abs(along(axis))
        val cross = abs(if (axis == UI9DeckAxis.HORIZONTAL) dy else dx)
        return a > 0f && a >= cross * 1.25f
    }
}

/** Preserve UI8 circular advance for either direction, with a density-normalized fling. */
internal fun ui9PlaylistSwipeAccepted(release: UI9DeckRelease, width: Float, height: Float, density: Float): Boolean {
    if (!width.isFinite() || !height.isFinite() || !density.isFinite() || width <= 0f || height <= 0f || density <= 0f ||
        !release.isDirectional(UI9DeckAxis.HORIZONTAL)) return false
    val distance = abs(release.dx)
    val matching = release.dx > 0f && release.velocityX > 0f || release.dx < 0f && release.velocityX < 0f
    return distance >= width * .20f ||
        (matching && distance >= width * .06f && abs(release.velocityX) / density >= 1500f)
}
