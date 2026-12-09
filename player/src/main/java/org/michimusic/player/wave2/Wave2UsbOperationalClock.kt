package org.michimusic.player.wave2

/** Operational clock for Media3 only. HOST_USBFS_REAP_OPERATIONAL, never physical DAC evidence.
 * No prediction of unreaped URBs. All time comes from one native CLOCK_MONOTONIC domain.
 * FIFO allowance is an engineering estimate, not a proven upper latency bound. */
internal class Wave2UsbOperationalClock(private val rate: Int, private val frameBytes: Int) {
    init { require(rate in 8000..384000 && frameBytes in 2..32) }
    private var last: Wave2UsbHostClockReceipt? = null
    private var accepted = 0L
    private var reported = 0L
    private var waitingSince = 0L
    private var revoked = false
    fun invalidate() { revoked = true }
    /** Integer position from the last validated receipt, including the existing
     * operational FIFO allowance. No second clock or timestamp inversion. */
    fun reportedFrameCount(): Long? = reported.takeUnless { revoked }
    fun read(s: Wave2UsbHostClockReceipt?, acceptedBytes: Long): Long? {
        fun bad(): Long? { revoked = true; return null }
        if (revoked || s == null) return bad()
        val old = last
        if (acceptedBytes < accepted || acceptedBytes % frameBytes != 0L ||
            s.completedBytes < 0 || s.completedBytes > s.submittedBytes || s.submittedBytes > acceptedBytes ||
            s.completedBytes % frameBytes != 0L || s.submittedBytes % frameBytes != 0L ||
            s.pendingOut !in 0..16 || (s.pendingOut == 0) != (s.submittedBytes == s.completedBytes) ||
            s.observedNs <= 0 || s.lastReapNs < 0 || s.lastReapNs > s.observedNs ||
            (s.completedBytes == 0L) != (s.lastReapNs == 0L) ||
            (old != null && (s.observedNs < old.observedNs || s.lastReapNs < old.lastReapNs ||
                s.completedBytes < old.completedBytes || s.submittedBytes < old.submittedBytes ||
                (s.completedBytes == old.completedBytes && s.lastReapNs != old.lastReapNs)))) return bad()
        val all = s.completedBytes == acceptedBytes && s.pendingOut == 0
        if (all) waitingSince = 0L
        else if (waitingSince == 0L || s.completedBytes > (old?.completedBytes ?: 0L)) waitingSince = s.observedNs
        else if (s.observedNs - waitingSince >= 500_000_000L) return bad() // cannot invent progress for a stalled/staged tail
        last = s; accepted = acceptedBytes
        val completed = s.completedBytes / frameBytes
        // Wait after the *last reap*, not last write. Never drop FIFO estimate with data still in flight.
        val tailElapsed = all && s.lastReapNs > 0 && s.observedNs - s.lastReapNs >= 20_000_000L
        val delay = if (tailElapsed) 0L else minOf(completed, rate.toLong() * 2 / 1000)
        reported = maxOf(reported, completed - delay)
        return framePositionUs(reported, rate) ?: bad()
    }
    companion object {
        /** Media3 1.9 Util.durationUsToSampleCount uses RoundingMode.UP.
         * Floor the exact frame duration, not ceil: the latter can acknowledge
         * one extra frame and report EOS early. Rates <1MHz preserve the inverse. */
        internal fun framePositionUs(frames: Long, rate: Int): Long? {
            if (frames < 0L || rate !in 8000..384000) return null
            val rest = (frames % rate) * 1_000_000L / rate
            val secs = frames / rate
            return if (secs > (Long.MAX_VALUE - rest) / 1_000_000L) null else secs * 1_000_000L + rest
        }
    }
}
