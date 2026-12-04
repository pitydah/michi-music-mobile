package org.michimusic.player

/** Identity and exact-profile receipt for the existing standard Android mixer control.
 * A confirmed preference is not an AudioTrack or physical DAC observation.
 * Null profile denotes a verified clear, never a failed or absent device query.
 */
class UsbMixerReadbackFence {
    data class Context(val ownerRevision: Long, val routeGeneration: Long, val deviceId: Int) {
        internal val valid: Boolean get() = ownerRevision >= 0 && routeGeneration >= 0 && deviceId > 0
    }
    data class Profile(val sampleRate: Int, val encoding: Int, val channelMask: Int,
        val channelIndexMask: Int, val normalBehavior: Boolean)
    data class Ticket internal constructor(val revision: Long, val context: Context, val profile: Profile?)
    private var revision = 0L
    private var active: Ticket? = null
    private var pending = false

    @Synchronized fun beginWrite(): Long { active = null; pending = true; return ++revision }
    @Synchronized fun commit(write: Long, captured: Context, live: Context?,
        requested: Profile?, actual: Profile?, accepted: Boolean): Ticket? {
        if (write != revision || !pending) return null
        pending = false
        if (!accepted || !captured.valid || captured != live ||
            requested != actual || requested?.let { !it.normalBehavior || it.sampleRate <= 0 } == true) return null
        return Ticket(write, captured, requested).also { active = it }
    }
    @Synchronized fun isCurrent(ticket: Ticket, live: Context?): Boolean {
        if (active !== ticket) return false
        if (ticket.context != live) { active = null; return false }
        return true
    }
    @Synchronized fun matches(ticket: Ticket, live: Context?, actual: Profile?): Boolean {
        if (!isCurrent(ticket, live)) return false
        if (actual != ticket.profile) { active = null; return false }
        return true
    }
    @Synchronized fun revoke(write: Long) { if (revision == write) { active = null; pending = false } }
}
