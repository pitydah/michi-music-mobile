package org.michimusic.player

/** API 31/32 media-key recovery without a transferable Play lease. The callback
 * consumes a fresh trusted DOWN synchronously; the marker only suppresses replay.
 * KeyEvent timestamps use uptimeMillis, not elapsedRealtime (which includes sleep).
 */
internal class Wave2LegacyMediaKeyGate {
    data class Event(val keyCode: Int, val deviceId: Int, val downTimeMs: Long,
        val eventTimeMs: Long, val down: Boolean, val repeat: Int, val cancelled: Boolean)
    enum class Decision { DELEGATE, CONSUME, RECOVER }
    private var handled: Event? = null
    private var lastConsumedDownTime = -1L

    fun decide(sdk: Int, event: Event, nowUptimeMs: Long, trusted: Boolean,
               recoveryPending: Boolean, toggleWouldPlay: Boolean): Decision {
        if (sdk !in 31..32) return Decision.DELEGATE
        val play = event.keyCode == 126 // KEYCODE_MEDIA_PLAY
        val toggle = event.keyCode == 85 || event.keyCode == 79 // PLAY_PAUSE / HEADSETHOOK
        if (!play && !toggle) return Decision.DELEGATE
        val previous = handled
        if (previous != null && previous.keyCode == event.keyCode && previous.deviceId == event.deviceId &&
            previous.downTimeMs == event.downTimeMs) return Decision.CONSUME
        if (!recoveryPending || (toggle && !toggleWouldPlay)) return Decision.DELEGATE
        // Do not let an invalid recovery key fall through to Media3's default Play.
        if (!trusted || !event.down || event.repeat != 0 || event.cancelled ||
            event.downTimeMs < 0L || event.eventTimeMs < event.downTimeMs ||
            event.eventTimeMs > nowUptimeMs || nowUptimeMs - event.downTimeMs > 1500L ||
            event.downTimeMs <= lastConsumedDownTime) return Decision.CONSUME
        handled = event
        lastConsumedDownTime = event.downTimeMs
        return Decision.RECOVER
    }
}
