package org.michimusic.mobile.ui.components

/** Main-thread authority for one physical contact group, shared by sibling targets. */
internal class UI9TouchArbiter {
    private var active = false
    private var released = false
    private var claimed = false
    private var group: Any? = null
    private var owner: UI9ContactPermit? = null
    private var target: Any? = null
    var blocked = false
        private set

    fun begin(pointerCount: Int) {
        active = true
        group = Any()
        owner = null
        released = false
        claimed = false
        target = null
        blocked = pointerCount != 1
    }

    /** Count previous and current contacts, so lifting a second finger cannot reauthorize. */
    fun observe(pointerCount: Int, allReleased: Boolean) {
        if (!active) return
        if (pointerCount != 1) blocked = true
        if (allReleased) released = true
    }

    val physicalContact: Boolean get() = active

    /** Initial-pass order is ancestor before descendant. Keep the last target,
     * even if disabled or later disposed; never fall back to a parent. */
    fun nominate(owner: Any) {
        if (active && !released && !claimed) target = owner
    }

    fun claim(physical: Boolean = active, owner: Any? = null): Boolean {
        if (!active) return !physical
        if (!physical || this.owner != null || blocked || !released || claimed || target !== owner) return false
        claimed = true
        return true
    }

    fun capture(targetOwner: Any? = null): UI9ContactPermit? = group?.takeIf { active && !blocked && !released && !claimed }
        ?.let { UI9ContactPermit(this, it, targetOwner) }

    internal fun current(groupId: Any, permit: UI9ContactPermit): Boolean =
        active && group === groupId && !blocked && !claimed && (owner == null || owner === permit)

    internal fun reserve(groupId: Any, permit: UI9ContactPermit): Boolean {
        if (!current(groupId, permit) || released ||
            (permit.targetOwner != null && target !== permit.targetOwner)) return false
        owner = permit
        return true
    }

    internal fun finish(groupId: Any, permit: UI9ContactPermit): Boolean {
        if (!current(groupId, permit) || !released ||
            (owner !== permit && target !== permit.targetOwner)) return false
        owner = permit
        claimed = true
        return true
    }

    internal fun abandon(groupId: Any, permit: UI9ContactPermit) {
        // Once owned, a cancelled drag must not become a sibling tap.
        if (group === groupId && owner === permit && !claimed) revoke()
    }

    /** A window or destination change cannot turn an old release into a new tap. */
    fun revoke() { if (active) blocked = true }

    fun reset() {
        active = false
        group = null
        owner = null
        released = false
        claimed = false
        target = null
        blocked = false
    }
}

/** Referential receipt captured at down, never borrowed from a later contact. */
internal class UI9ContactPermit internal constructor(private val arbiter: UI9TouchArbiter, private val group: Any,
                                                    internal val targetOwner: Any? = null) {
    fun current(): Boolean = arbiter.current(group, this)
    fun reserve(): Boolean = arbiter.reserve(group, this)
    fun finish(): Boolean = arbiter.finish(group, this)
    fun abandon() = arbiter.abandon(group, this)
}

internal data class UI9IconPressVisual(val scale: Float, val alpha: Float, val immediate: Boolean)

/** First-frame response, accessible high-contrast ink, no scale in reduced motion. */
internal fun ui9IconPressVisual(pressed: Boolean, enabled: Boolean, loading: Boolean,
                               blocked: Boolean, reducedMotion: Boolean, highContrast: Boolean): UI9IconPressVisual {
    val down = pressed && enabled && !loading && !blocked
    return UI9IconPressVisual(
        scale = if (down && !reducedMotion) 0.90f else 1f,
        alpha = if (!down) 1f else if (highContrast) 0.85f else 0.60f,
        immediate = down || blocked || reducedMotion || !enabled || loading,
    )
}
