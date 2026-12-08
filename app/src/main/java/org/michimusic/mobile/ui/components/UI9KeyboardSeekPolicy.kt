package org.michimusic.mobile.ui.components

/** Same chronological axis as the rail, independently of layout direction. */
internal fun ui9KeyboardSeekTarget(position: Float, duration: Float, forward: Boolean): Float? {
    if (!position.isFinite() || !duration.isFinite() || duration <= 0f || position !in 0f..duration) return null
    val target = if (forward) position + minOf(5f, duration - position) else position - minOf(5f, position)
    return target.takeIf { it.isFinite() && it != position }
}
