package org.michimusic.player
data class TestDevice(val androidDeviceId: Int, val androidType: Int)
sealed class AudioRouteStatus {
    data class Confirmed(val device: TestDevice, val observedAtMs: Long) : AudioRouteStatus()
}
