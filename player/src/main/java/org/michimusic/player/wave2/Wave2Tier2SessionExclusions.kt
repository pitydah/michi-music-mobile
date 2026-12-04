package org.michimusic.player.wave2

/**
 * Per-connection exclusions for OEM HAL profiles that advertised support but
 * failed AudioTrack init/write. Never persisted across USB detach or application restart.
 * Exclusions affect Tier 2 BIT_PERFECT negotiation, NOT normal Android mixer playback.
 */
class Wave2Tier2SessionExclusions {
    private val rejected = HashMap<Int, MutableSet<Int>>()

    @Synchronized fun markRejected(deviceId: Int, sampleRateHz: Int) {
        if (deviceId > 0 && sampleRateHz > 0) rejected.getOrPut(deviceId) { HashSet() }.add(sampleRateHz)
    }

    @Synchronized fun isRejected(deviceId: Int, sampleRateHz: Int): Boolean =
        rejected[deviceId]?.contains(sampleRateHz) == true

    @Synchronized fun snapshotFor(deviceId: Int): Set<Int> = rejected[deviceId]?.toSet() ?: emptySet()

    @Synchronized fun clearDevice(deviceId: Int) { rejected.remove(deviceId) }

    @Synchronized fun clearAll() { rejected.clear() }
}
