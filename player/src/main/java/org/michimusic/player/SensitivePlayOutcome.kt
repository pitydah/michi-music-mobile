package org.michimusic.player

/**
 * Result of the controller-owned sensitive Play transaction.
 *
 * [Dispatched] means this transaction issued the authorized Play. [Handled]
 * means another already-running transaction owns it. [Rejected] means no Play
 * and no recovery started. [Revoked] means the context was lost before or
 * during dispatch. [RecoveryPending] is a real asynchronous recovery
 * transaction identified by [transactionId]; it is not a dispatched Play.
 */
internal sealed interface SensitivePlayOutcome {
    data object Dispatched : SensitivePlayOutcome
    data object Handled : SensitivePlayOutcome
    data object Rejected : SensitivePlayOutcome
    data object Revoked : SensitivePlayOutcome
    data class RecoveryPending(val transactionId: Long) : SensitivePlayOutcome
}
