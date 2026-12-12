package org.michimusic.player

/**
 * Result of asking the product owner whether a local Play may reach the engine.
 *
 * This is deliberately not a Boolean: a denial, a revoked context, and a
 * recovery transaction that already owns the Play all require different caller
 * behavior. Only [Allowed] lets the caller issue the final Play.
 */
internal sealed interface LocalPlayAdmission {
    /** The caller may execute exactly one Play after its own post-admission checks. */
    data object Allowed : LocalPlayAdmission

    /** No Play may be issued; the caller must leave recovery/pause state intact. */
    data object Rejected : LocalPlayAdmission

    /** Another authority owns the Play/recovery transaction; the caller must not play or pause. */
    data object PlaybackHandled : LocalPlayAdmission

    /**
     * A real asynchronous recovery transaction owns the eventual Play.
     * [transactionId] identifies it; the caller must not issue a second Play.
     */
    data class RecoveryPending(val transactionId: Long) : LocalPlayAdmission

    /** The controller, queue, route or session was revoked before dispatch. */
    data object Revoked : LocalPlayAdmission
}
