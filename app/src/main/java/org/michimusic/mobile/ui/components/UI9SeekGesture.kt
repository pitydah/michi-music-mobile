package org.michimusic.mobile.ui.components

import kotlin.math.abs

/** One pointer owns one preview; only a valid release can produce a seek. */
internal class UI9SeekGesture(
    private val downX: Float,
    private val downY: Float,
    private val width: Float,
    private val slop: Float,
) {
    enum class Phase { PRESS, HORIZONTAL, CANCELLED, RELEASED }
    var phase = if (fraction(downX) != null && downY.isFinite() && slop.isFinite() && slop >= 0f)
        Phase.PRESS else Phase.CANCELLED
        private set
    var preview: Float? = if (phase == Phase.PRESS) fraction(downX) else null
        private set

    private fun fraction(x: Float): Float? = if (x.isFinite() && width.isFinite() && width > 0f)
        (x / width).coerceIn(0f, 1f) else null

    fun cancel() {
        if (phase != Phase.RELEASED) phase = Phase.CANCELLED
        preview = null
    }

    /** Returns a fraction exactly once, on an unconsumed single-pointer up. */
    fun update(x: Float, y: Float, pressed: Boolean, competingPointer: Boolean, consumed: Boolean): Float? {
        if (phase == Phase.CANCELLED || phase == Phase.RELEASED) return null
        val value = fraction(x)
        if (competingPointer || consumed || value == null || !y.isFinite()) {
            cancel(); return null
        }
        if (phase == Phase.PRESS) {
            val dx = abs(x - downX)
            val dy = abs(y - downY)
            if (dy > slop && dy >= dx) { cancel(); return null }
            if (dx > slop && dx > dy) phase = Phase.HORIZONTAL
        }
        preview = value
        if (pressed) return null
        phase = Phase.RELEASED
        preview = null
        return value
    }
}
