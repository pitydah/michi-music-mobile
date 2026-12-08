package org.michimusic.player

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Transient observation, not an instruction to play and not proof of audible audio.
 * Consumers must revalidate at delivery on the player application thread. */
class UI9SelectionPlaybackReceipt internal constructor(
    val result: UI9LocalControlResult,
    private val current: () -> Boolean,
) {
    fun isCurrent(): Boolean = try { current() } catch (_: Exception) { false }
}

/** Never convert a failure after potential dispatch into a definite rejection. */
internal fun ui9SelectionFeedbackResult(dispatched: Boolean, current: Boolean,
    exactPlaying: Boolean, definitePreflightRejection: Boolean): UI9LocalControlResult? = when {
    !current -> null
    dispatched && exactPlaying -> UI9LocalControlResult.CONFIRMED
    !dispatched && definitePreflightRejection -> UI9LocalControlResult.REJECTED
    else -> null
}

/** End the UI wait without falsely confirming a dispatch. Revocation is silent. */
internal fun ui9SelectionTerminalResult(live: Boolean, observed: Boolean): UI9LocalControlResult? = when {
    !live -> null
    observed -> UI9LocalControlResult.CONFIRMED
    else -> UI9LocalControlResult.ACCEPTED
}

/** Bounded observation on the existing state stream. A timeout is not evidence.
 * Cancellation propagates; no retries, polling or work after the deadline. */
internal suspend fun <T> ui9AwaitSelectionPlayback(states: Flow<T>, timeoutMs: Long,
    live: () -> Boolean, candidate: (T) -> Boolean, proof: () -> Boolean): Boolean {
    fun confirmed() = live() && proof() && live()
    if (confirmed()) return true
    if (!live()) return false
    val signalled = withTimeoutOrNull(timeoutMs) {
        states.first { state -> !live() || (candidate(state) && confirmed()) }
        true
    } == true
    return signalled && confirmed()
}
