package org.michimusic.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred

/**
 * Terminal result of an asynchronous sensitive recovery transaction.
 *
 * [Dispatched] means the transaction issued the authorized Play. [Rejected] and
 * [Revoked] mean no Play. [Cancelled] and [Failed] are terminal too; a pending
 * transaction is never converted into success by silence.
 */
internal sealed interface SensitiveRecoveryTerminal {
    val transactionId: Long

    data class Dispatched(override val transactionId: Long) : SensitiveRecoveryTerminal

    data class Rejected(
        override val transactionId: Long,
        val reason: Reason,
    ) : SensitiveRecoveryTerminal

    data class Revoked(override val transactionId: Long) : SensitiveRecoveryTerminal

    data class Cancelled(override val transactionId: Long) : SensitiveRecoveryTerminal

    data class Failed(
        override val transactionId: Long,
        val error: Throwable? = null,
    ) : SensitiveRecoveryTerminal

    enum class Reason { PREPARE_FAILED, AUTHORITY_LOST, EXCEPTION }
}

/**
 * Main-confined registry of sensitive recovery transactions.
 *
 * A terminal result is retained in a bounded history so a caller that receives
 * [LocalPlayAdmission.RecoveryPending] can still observe a result that resolved
 * before it subscribed. No polling and no retry live here.
 */
internal class SensitiveRecoveryTransactions {
    private val pending = LinkedHashMap<Long, CompletableDeferred<SensitiveRecoveryTerminal>>()
    private val resolved = LinkedHashMap<Long, SensitiveRecoveryTerminal>()
    private val historyLimit = 64

    @Synchronized
    fun open(transactionId: Long): CompletableDeferred<SensitiveRecoveryTerminal> {
        require(transactionId > 0) { "transactionId must be positive" }
        resolved.remove(transactionId)
        return pending.getOrPut(transactionId) { CompletableDeferred() }
    }

    @Synchronized
    fun resolve(transactionId: Long, terminal: SensitiveRecoveryTerminal): Boolean {
        if (terminal.transactionId != transactionId) return false
        val deferred = pending.remove(transactionId) ?: return false
        resolved[transactionId] = terminal
        while (resolved.size > historyLimit) {
            resolved.remove(resolved.keys.first())
        }
        return deferred.complete(terminal)
    }

    @Synchronized
    fun terminal(transactionId: Long): SensitiveRecoveryTerminal? = resolved[transactionId]

    @Synchronized
    fun await(transactionId: Long): Deferred<SensitiveRecoveryTerminal>? {
        pending[transactionId]?.let { return it }
        val terminal = resolved[transactionId] ?: return null
        return CompletableDeferred<SensitiveRecoveryTerminal>().also { it.complete(terminal) }
    }

    @Synchronized
    fun cancelAll(terminal: (Long) -> SensitiveRecoveryTerminal) {
        val ids = pending.keys.toList()
        ids.forEach { transactionId -> resolve(transactionId, terminal(transactionId)) }
    }
}
