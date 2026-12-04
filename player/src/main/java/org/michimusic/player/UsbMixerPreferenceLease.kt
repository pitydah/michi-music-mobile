package org.michimusic.player

import org.michimusic.player.wave2.ProcessUsbReclamationRegistry
import org.michimusic.player.wave2.UsbAudioOutputTier
import org.michimusic.player.wave2.UsbReclamationLease

/** DEFAULT preference ownership, independent of a short-lived UI receipt. Caller serializes
 * operations and supplies verified live identity and profile. A failed cleanup keeps the
 * registry claim; ordinary Android playback remains available, exclusive acquisition does not. */
internal class UsbMixerPreferenceLease(
    private val registry: ProcessUsbReclamationRegistry = ProcessUsbReclamationRegistry.shared,
) {
    data class Identity(val id: Int, val type: Int, val address: String)
    private var claim: UsbReclamationLease? = null
    var identity: Identity? = null
        private set
    var ownerRevision: Long? = null
        private set
    var expectedProfile: UsbMixerReadbackFence.Profile? = null
        private set
    var mutationPossible = false
        private set

    fun acquire(device: Identity, owner: Long): Boolean {
        val current = claim
        if (current != null) return registry.isCurrentOwner(current) && identity == device && ownerRevision == owner
        val next = registry.tryAcquire("android-mixer:${device.id}", UsbAudioOutputTier.TIER_3A_ANDROID_DEFAULT)
            ?: return false
        claim = next; identity = device; ownerRevision = owner
        return true
    }
    fun beforeWrite(expected: UsbMixerReadbackFence.Profile?, before: UsbMixerReadbackFence.Profile?) {
        check(claim != null)
        expectedProfile = expected ?: before
        mutationPossible = true
    }
    fun mayClear(actual: UsbMixerReadbackFence.Profile?): Boolean =
        actual == null || (actual.normalBehavior && actual == expectedProfile)
    fun releaseIfNeverMutated() { if (!mutationPossible) release() }
    /** Null is proof only if the caller re-read a present, identical device successfully. */
    fun releaseAfterVerifiedClear(device: Identity, actual: UsbMixerReadbackFence.Profile?): Boolean {
        if (identity != device || actual != null) return false
        return release()
    }
    private fun release(): Boolean {
        val current = claim ?: return true
        if (!registry.releaseIfOwned(current)) return false
        claim = null; identity = null; ownerRevision = null; expectedProfile = null; mutationPossible = false
        return true
    }
}
