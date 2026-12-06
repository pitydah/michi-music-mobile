package org.michimusic.mobile.ui.components

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the one-shot publication of a decoded QR payload.
 *
 * The analyzer thread only *offers* a payload. The payload is published on the
 * supplied main executor after [cancel] has had a chance to run, so a dialog
 * that closes while a frame is in flight can never pair a device with a stale
 * code. [beforeDeliver] runs on the main executor before the callback; the
 * CameraX binding uses it to unbind its own use cases safely.
 */
internal class QrScannerDelivery(
    private val mainExecutor: Executor,
    private val beforeDeliver: () -> Unit = {},
    private val onDeliver: (String) -> Unit,
) {
    private val delivered = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)

    /** Offers a decoded payload; returns true only when this offer owns delivery. */
    fun offer(payload: String): Boolean {
        if (payload.isBlank() || cancelled.get()) return false
        if (!delivered.compareAndSet(false, true)) return false
        mainExecutor.execute {
            if (cancelled.get()) return@execute
            runCatching { beforeDeliver() }
            onDeliver(payload)
        }
        return true
    }

    /** Cancels a queued delivery and every future offer. */
    fun cancel() {
        cancelled.set(true)
        delivered.set(true)
    }

    val isCancelled: Boolean get() = cancelled.get()
}
