package org.michimusic.mobile.ui.screens

import kotlin.math.hypot

internal data class UI9FrameDelta(val x: Float, val y: Float)
internal data class UI9FrameUpdate(val consume: Boolean, val delta: UI9FrameDelta? = null)

/** One down-to-up sequence; authority and scale are sampled on every event. */
internal class UI9PlaylistFrameGesture(
    private val width: Int,
    private val height: Int,
    private val slop: Float,
) {
    private var owned = false
    private var previousX = 0f
    private var previousY = 0f
    var finished = false
        private set

    fun update(x: Float, y: Float, scale: Float, valid: Boolean, released: Boolean): UI9FrameUpdate {
        if (finished) return UI9FrameUpdate(false)
        if (!valid || width <= 0 || height <= 0 || !slop.isFinite() || slop <= 0f ||
            !x.isFinite() || !y.isFinite() || !scale.isFinite() || scale !in 1f..3f) {
            finished = true
            return UI9FrameUpdate(false)
        }
        if (!owned) {
            if (released) {
                finished = true
                return UI9FrameUpdate(false)
            }
            val distance = hypot(x.toDouble(), y.toDouble())
            if (distance < slop) return UI9FrameUpdate(false)
            // Remove the slop portion rather than jumping the crop at recognition.
            val fraction = (slop / distance).toFloat()
            previousX = x * fraction
            previousY = y * fraction
            owned = true
        }
        val dx = -(x - previousX) / width / scale
        val dy = -(y - previousY) / height / scale
        previousX = x
        previousY = y
        if (released) finished = true
        val delta = if (dx.isFinite() && dy.isFinite() && (dx != 0f || dy != 0f)) {
            UI9FrameDelta(dx.coerceIn(-1f, 1f), dy.coerceIn(-1f, 1f))
        } else null
        return UI9FrameUpdate(true, delta)
    }
}
