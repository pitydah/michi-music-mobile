package org.michimusic.player.wave2

/**
 * Sticky playout clock validator for ONE authorized USB AudioOutput instance.
 * Caller must provide INDEPENDENT DAC playout evidence: USBFS queued/reaped
 * bytes and nominal sample rate are not a valid source. This class does not
 * manufacture time or infer audibility. Seek/flush requires a new instance.
 */
class Wave2UsbPlayoutClockFence(private val independentClockUs: () -> Long?) {
    private val lock = Any()
    private var lastUs: Long? = null
    private var reading = false
    @Volatile var faulted: Boolean = false
        private set

    fun read(): Long? {
        synchronized(lock) {
            if (faulted) return null
            // An overlapping or recursive external read has no ordered receipt.
            if (reading) { faulted = true; return null }
            reading = true
        }
        try {
            // Never hold the monitor across external IO: detach/revoke must win.
            val received = try { independentClockUs() } catch (_: Exception) { null }
            return synchronized(lock) {
                if (faulted || received == null || received < 0L ||
                    (lastUs != null && received < requireNotNull(lastUs))) {
                    faulted = true
                    null
                } else {
                    lastUs = received
                    received
                }
            }
        } finally {
            synchronized(lock) { reading = false }
        }
    }

    fun invalidate() { synchronized(lock) { faulted = true } }
}
