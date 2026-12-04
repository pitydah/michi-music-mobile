package org.michimusic.mobile.playback

/** Phone, ReceiverLite, and remote-host handoffs share one epoch fence.
 * A newer user selection invalidates old network success/failure callbacks;
 * this prevents stale local state commits, but cannot undo a remote request
 * already accepted by another device. Not proof of delivered audio or route.
 */
internal object SignalTruthReceiverEpochPolicy {
    fun isCurrent(capturedEpoch: Long, activeEpoch: Long): Boolean =
        capturedEpoch > 0L && capturedEpoch == activeEpoch
}
