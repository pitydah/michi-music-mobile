package org.michimusic.mobile.playback

internal enum class UI9ReceiverAction { PLAY, PAUSE, STOP, TOGGLE }

/** The queue intention and session ID are both required, in addition to the token/epoch. */
internal data class UI9ReceiverAuthority(
    val stamp: UI9ReceiverCommandStamp, val sessionId: String, val queueIntent: String?,
) {
    val valid: Boolean get() = sessionId.isNotBlank() && !stamp.token.isNullOrBlank() && stamp.endpointId.isNotBlank()
    override fun toString(): String = "UI9ReceiverAuthority(redacted)"
}

/** Referential receipt; duplicate completion cannot remove another request. */
internal class UI9ReceiverIntent(
    val authority: UI9ReceiverAuthority, val action: UI9ReceiverAction, val paused: Boolean,
    val occurrence: String?,
) {
    override fun toString(): String = "UI9ReceiverIntent(redacted)"
}

/** Bounded pending intentions, not optimistic playback state. Relative taps use the
 * last pending explicit target; once idle, they start from the observed decoder.
 */
internal class UI9ReceiverIntentLedger(private val capacity: Int = 32) {
    init { require(capacity > 0) }
    private val pending = ArrayList<UI9ReceiverIntent>()

    @Synchronized fun reserve(authority: UI9ReceiverAuthority, action: UI9ReceiverAction,
                              observedPlaying: Boolean?, occurrence: String?): UI9ReceiverIntent? {
        if (!authority.valid || pending.size >= capacity) return null
        val previous = pending.lastOrNull { it.authority == authority }
        val paused = when (action) {
            UI9ReceiverAction.PLAY -> false
            UI9ReceiverAction.PAUSE, UI9ReceiverAction.STOP -> true
            UI9ReceiverAction.TOGGLE -> previous?.let { !it.paused } ?: observedPlaying ?: return null
        }
        return UI9ReceiverIntent(authority, action, paused, occurrence).also { pending.add(it) }
    }

    @Synchronized fun finish(intent: UI9ReceiverIntent) { pending.removeAll { it === intent } }
}

/** A successful HTTP exchange with an empty/foreign session or wrong state is not evidence. */
internal fun ui9ReceiverAckMatches(intent: UI9ReceiverIntent, sessionId: String, paused: Boolean?): Boolean =
    intent.authority.valid && sessionId == intent.authority.sessionId && paused == intent.paused
