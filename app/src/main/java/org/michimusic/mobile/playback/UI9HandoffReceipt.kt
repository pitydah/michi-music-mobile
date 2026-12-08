package org.michimusic.mobile.playback

/** A typed, process-local outcome; none of these states certifies audible output. */
internal enum class UI9HandoffKind {
    NOT_VERIFIED, LOCAL_PREPARED, RECEIVER_STARTED, CONFIRMATION_REQUIRED, HOST_OBSERVED, OBSOLETE
}

internal class UI9HandoffAttempt internal constructor(val epoch: Long, val source: String, val target: String) {
    internal var finished = false
}
internal class UI9HandoffReceipt internal constructor(
    internal val attempt: UI9HandoffAttempt, val epoch: Long, val endpoint: String,
    val kind: UI9HandoffKind, val legacySuccess: Boolean, val message: String,
    internal val proof: (() -> Boolean)? = null,
)

/** A callback from an earlier request cannot claim the new destination, even after ABA.
 * The owning operation declares its expected epoch BEFORE an intentional endpoint switch.
 * A receiver session / prepared queue / confirmation dialog is not confirmed playback. */
internal class UI9HandoffReceiptAuthority {
    private var latest: UI9HandoffAttempt? = null
    @Synchronized fun begin(epoch: Long, source: String, target: String): UI9HandoffAttempt =
        UI9HandoffAttempt(epoch, source, target).also { latest = it }

    @Synchronized fun finish(attempt: UI9HandoffAttempt, expectedEpoch: Long, actualEpoch: Long,
        actualEndpoint: String, kind: UI9HandoffKind, success: Boolean, message: String,
        proof: (() -> Boolean)? = null): UI9HandoffReceipt? {
        if (attempt.finished) return null
        attempt.finished = true
        val obsolete = latest !== attempt || kind == UI9HandoffKind.OBSOLETE ||
            expectedEpoch != actualEpoch || actualEpoch < attempt.epoch ||
            (actualEndpoint != attempt.source && actualEndpoint != attempt.target) ||
            (kind != UI9HandoffKind.NOT_VERIFIED && actualEndpoint != attempt.target)
        return if (obsolete) UI9HandoffReceipt(attempt, actualEpoch, actualEndpoint,
            UI9HandoffKind.OBSOLETE, false, "Traspaso sustituido; resultado anterior retirado")
        else UI9HandoffReceipt(attempt, actualEpoch, actualEndpoint, kind, success, message,
            proof.takeIf { success && kind == UI9HandoffKind.HOST_OBSERVED })
    }

    @Synchronized fun current(receipt: UI9HandoffReceipt, epoch: Long, endpoint: String): Boolean =
        latest === receipt.attempt && receipt.kind != UI9HandoffKind.OBSOLETE &&
            receipt.epoch == epoch && receipt.endpoint == endpoint

    @Synchronized fun observedEffect(receipt: UI9HandoffReceipt, epoch: Long, endpoint: String): Boolean =
        current(receipt, epoch, endpoint) && receipt.proof?.invoke() == true && current(receipt, epoch, endpoint)
}
