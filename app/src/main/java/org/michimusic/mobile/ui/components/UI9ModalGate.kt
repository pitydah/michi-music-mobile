package org.michimusic.mobile.ui.components

/** In-memory identity only; never persisted or logged. */
internal data class UI9ModalTrackIdentity(
    val id: String,
    val sourceId: String,
    val origin: String,
    val uri: String,
    val size: Long,
    val digest: String,
)

/** Main-thread, per modal owner. Closing consumes the owner; failure permits retry. */
internal class UI9ModalGate {
    private enum class Phase { OPEN, BUSY, REVIEW, CLOSED }
    private var phase = Phase.OPEN
    private var attempt: Any? = null
    val isOpen: Boolean get() = phase == Phase.OPEN
    val isBusy: Boolean get() = phase == Phase.BUSY
    val requiresReview: Boolean get() = phase == Phase.REVIEW
    fun canDismiss(externalBusy: Boolean = false): Boolean = requiresReview || (isOpen && !externalBusy)

    fun begin(ownerCurrent: Boolean = true): Any? {
        if (!ownerCurrent) { invalidate(); return null }
        if (!isOpen) return null
        val token = Any()
        attempt = token
        phase = Phase.BUSY
        return token
    }

    fun tryClose(ownerCurrent: Boolean = true, externalBusy: Boolean = false): Boolean {
        if (!ownerCurrent) { invalidate(); return false }
        if (!canDismiss(externalBusy)) return false
        phase = Phase.CLOSED
        return true
    }

    fun finish(token: Any, success: Boolean, ownerCurrent: Boolean = true): Boolean {
        if (!isBusy || attempt !== token) return false
        if (!ownerCurrent) { invalidate(); return false }
        attempt = null
        phase = if (success) Phase.CLOSED else Phase.OPEN
        return true
    }

    /** A write may have committed before its callback failed. Permit dismissal,
     * never another attempt using the same snapshot. */
    fun finishUncertain(token: Any, ownerCurrent: Boolean = true): Boolean {
        if (!isBusy || attempt !== token) return false
        if (!ownerCurrent) { invalidate(); return false }
        attempt = null
        phase = Phase.REVIEW
        return true
    }

    fun invalidate() { attempt = null; phase = Phase.CLOSED }
}
