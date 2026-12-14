package org.michimusic.player

import android.util.Log

/**
 * Single settlement point of an asynchronous sensitive recovery transaction.
 *
 * The controller owns the transaction; this class owns only the ordering of its
 * terminal. Three properties are structural, not stylistic:
 *
 * 1. Exactly one terminal reaches [SensitiveRecoveryTransactions]; the registry
 *    keeps the first resolution and rejects a later one.
 * 2. The terminal is published before any teardown, so a consumer that awaits the
 *    transaction can never be left pending because an unrelated cleanup failed.
 * 3. [SensitivePlayOutcome.Dispatched] is preserved once the transaction issued
 *    the authorized Play. The current-entry check only decides whether that entry
 *    must be cancelled; it cannot rewrite a real dispatch into a rejection.
 */
internal class SensitiveRecoveryLifecycle(
    private val registry: SensitiveRecoveryTransactions,
    private val log: (String, Throwable) -> Unit = { message, error -> Log.w(TAG, message, error) },
) {
    /** Facts the transaction observed when it reached settlement. */
    data class Inputs(
        /** The transaction returned [SensitivePlayOutcome.Dispatched]. */
        val dispatched: Boolean,
        /** The controller or owning service was released. */
        val released: Boolean,
        /** Preparation produced a usable replacement entry to clean up. */
        val prepared: Boolean,
        /** Failure observed while executing the transaction. */
        val failure: Throwable?,
    )

    /**
     * Publishes the terminal exactly once, then clears the in-flight latch and
     * runs [cleanup]. Neither teardown step may skip or rewrite the terminal.
     */
    fun settle(
        transactionId: Long,
        explicit: SensitiveRecoveryTerminal?,
        inputs: Inputs,
        onSettled: () -> Unit = {},
        cleanup: () -> Unit = {},
    ): SensitiveRecoveryTerminal {
        require(transactionId > 0L) { "transactionId must be positive" }
        val outcome = explicit ?: when {
            inputs.dispatched -> SensitiveRecoveryTerminal.Dispatched(transactionId)
            inputs.released -> SensitiveRecoveryTerminal.Revoked(transactionId)
            !inputs.prepared -> SensitiveRecoveryTerminal.Rejected(
                transactionId, SensitiveRecoveryTerminal.Reason.PREPARE_FAILED)
            inputs.failure != null -> SensitiveRecoveryTerminal.Failed(transactionId, inputs.failure)
            else -> SensitiveRecoveryTerminal.Rejected(
                transactionId, SensitiveRecoveryTerminal.Reason.AUTHORITY_LOST)
        }
        // Publish first: no teardown step below may be able to skip the terminal.
        // The latch and the entry cleanup run after it, each one isolated, so a
        // consumer resumed by resolve() can only observe the published terminal.
        registry.resolve(transactionId, outcome)
        guarded("latch", onSettled)
        guarded("cleanup", cleanup)
        return outcome
    }

    private fun guarded(step: String, block: () -> Unit) {
        try {
            block()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: RuntimeException) {
            log("sensitive recovery $step failed after the terminal", error)
        }
    }

    private companion object {
        const val TAG = "SensitiveRecovery"
    }
}
