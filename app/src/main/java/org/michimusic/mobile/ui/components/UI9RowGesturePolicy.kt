package org.michimusic.mobile.ui.components

/** Render binding: a semantic callback must not borrow a later A→B→A row. */
internal class UI9RowBinding {
    private var token: Any? = null
    private var retired = false
    fun publish(value: Any) { if (!retired) token = value }
    fun current(value: Any): Boolean = !retired && token === value
    fun retire() { retired = true; token = null }
}

/** Main-thread, one physical gesture at a time. Identity updates invalidate even A->B->A. */
internal data class UI9WindowPoint(val x: Float, val y: Float) {
    val valid: Boolean get() = x.isFinite() && y.isFinite()
}

/** Snapshot of ancestor clipping and transformed corners, not merely origin/size. */
internal data class UI9WindowGeometry(val topRight: UI9WindowPoint, val bottomLeft: UI9WindowPoint,
    val bottomRight: UI9WindowPoint, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val valid: Boolean get() = topRight.valid && bottomLeft.valid && bottomRight.valid &&
        left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() && left < right && top < bottom
    fun contains(point: UI9WindowPoint?): Boolean = valid && point != null && point.valid &&
        point.x >= left && point.x < right && point.y >= top && point.y < bottom
}

internal data class UI9Hitbox(val x: Float, val y: Float, val width: Int, val height: Int,
                            val window: UI9WindowGeometry? = null) {
    val valid: Boolean get() = x.isFinite() && y.isFinite() && width > 0 && height > 0 && window?.valid != false
    // Half-open local bounds: adjacent targets cannot both own a shared edge.
    fun containsLocal(px: Float, py: Float): Boolean = valid && px.isFinite() && py.isFinite() &&
        px >= 0f && py >= 0f && px < width.toFloat() && py < height.toFloat()
    fun containsContact(px: Float, py: Float, point: UI9WindowPoint?): Boolean =
        containsLocal(px, py) && (window == null || window.contains(point))
}

internal class UI9RowGesturePolicy(initialIdentity: Any, initialEnabled: Boolean,
                                   private val requireMeasuredHitbox: Boolean = false) {
    private var hitbox: UI9Hitbox? = null

    /** Geometry changes revoke the physical lease, even if the target returns to its old bounds. */
    fun updateHitbox(next: UI9Hitbox?): Boolean {
        val measured = next?.takeIf { it.valid }
        if (hitbox == measured) return false
        hitbox = measured
        return invalidate()
    }
    private var identity = initialIdentity
    private var enabled = initialEnabled
    private var active = false
    private var valid = false
    private var released = false
    private var dispatched = false
    private var retired = false
    private var foreground = true

    fun update(nextIdentity: Any, nextEnabled: Boolean): Boolean {
        val changed = identity != nextIdentity || enabled != nextEnabled
        identity = nextIdentity
        enabled = nextEnabled
        return if (changed) invalidate() else false
    }

    fun setForeground(value: Boolean) {
        foreground = value
        if (!value) invalidate()
    }

    fun begin() {
        active = true
        valid = enabled && foreground && !retired && (!requireMeasuredHitbox || hitbox != null)
        released = false
        dispatched = false
    }

    /** Compose may hit-test outside layout bounds to enlarge a small target.
     * Such a hit cannot authorize a different musical action. Real targets are
     * sized by the layout; accessibility remains a separate semantic path. */
    fun beginAt(x: Float, y: Float, windowPoint: UI9WindowPoint? = null) {
        begin()
        if (hitbox?.containsContact(x, y, windowPoint) != true) invalidate()
    }

    fun releaseAt(x: Float, y: Float, windowPoint: UI9WindowPoint? = null) {
        if (hitbox?.containsContact(x, y, windowPoint) != true) invalidate()
        release()
    }

    /** Returns true once, for an opt-in diagnostic, without exposing identity. */
    fun invalidate(): Boolean {
        if (!active || !valid) return false
        valid = false
        return true
    }

    fun release() { if (active) released = true }

    val physicalContact: Boolean get() = active

    fun admit(expectedIdentity: Any = identity): Boolean {
        if (retired || !foreground || !enabled || identity != expectedIdentity) return false
        if (!active) return true // native accessibility/keyboard action, no physical gesture
        if (!valid || !released || dispatched) return false
        dispatched = true
        return true
    }

    fun retire() {
        retired = true
        reset()
    }

    fun reset() {
        active = false
        valid = false
        released = false
        dispatched = false
    }
}
