package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Test

class Wave2LegacyMediaKeyGateTest {
    private fun event(
        keyCode: Int = 126,
        deviceId: Int = 7,
        downTimeMs: Long = 9_000L,
        eventTimeMs: Long = 9_500L,
        down: Boolean = true,
        repeat: Int = 0,
        cancelled: Boolean = false,
    ) = Wave2LegacyMediaKeyGate.Event(
        keyCode = keyCode,
        deviceId = deviceId,
        downTimeMs = downTimeMs,
        eventTimeMs = eventTimeMs,
        down = down,
        repeat = repeat,
        cancelled = cancelled,
    )

    @Test fun onlyAndroid12And12LCanRecoverPlay() {
        val decisions = listOf(30, 31, 32, 33, 36).associateWith { sdk ->
            Wave2LegacyMediaKeyGate().decide(
                sdk = sdk,
                event = event(),
                nowUptimeMs = 10_000L,
                trusted = true,
                recoveryPending = true,
                toggleWouldPlay = false,
            )
        }
        assertEquals(Wave2LegacyMediaKeyGate.Decision.DELEGATE, decisions.getValue(30))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.RECOVER, decisions.getValue(31))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.RECOVER, decisions.getValue(32))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.DELEGATE, decisions.getValue(33))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.DELEGATE, decisions.getValue(36))
    }

    @Test fun untrustedStaleMalformedAndDuplicateKeysNeverFallThroughToMedia3() {
        val gate = Wave2LegacyMediaKeyGate()
        fun decide(event: Wave2LegacyMediaKeyGate.Event, trusted: Boolean = true, now: Long = 10_000L) =
            gate.decide(31, event, now, trusted, recoveryPending = true, toggleWouldPlay = false)

        assertEquals(Wave2LegacyMediaKeyGate.Decision.CONSUME, decide(event(), trusted = false))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.CONSUME, decide(event(down = false)))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.CONSUME, decide(event(repeat = 1)))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.CONSUME, decide(event(cancelled = true)))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.CONSUME, decide(event(downTimeMs = -1L)))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.CONSUME, decide(event(downTimeMs = 9_000L, eventTimeMs = 10_500L)))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.CONSUME, decide(event(downTimeMs = 8_000L)))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.RECOVER, decide(event()))
        assertEquals(Wave2LegacyMediaKeyGate.Decision.CONSUME, decide(event()))
    }
}
