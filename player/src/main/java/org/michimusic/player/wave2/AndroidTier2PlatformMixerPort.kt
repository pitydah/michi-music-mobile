package org.michimusic.player.wave2

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioMixerAttributes
import androidx.annotation.RequiresApi
import java.util.concurrent.Executor

/** B23/B17-D: public API 34 HAL adapter. Call on the route owner worker, never UI/PCM.
 * A shared lease prevents concurrent USBFS claims; unverified cleanup retains it.
 * Construction installs no preference and conveys no physical DAC evidence.
 */
@RequiresApi(34)
internal class AndroidTier2PlatformMixerPort(
    private val audioManager: AudioManager,
    private val callbackExecutor: Executor,
    private val registry: ProcessUsbReclamationRegistry = ProcessUsbReclamationRegistry.shared,
    private val mediaAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_NEVER).build(),
) : Tier2PlatformMixerPort {
    private data class Identity(val id: Int, val type: Int, val address: String)
    private fun AudioDeviceInfo.identity() = Identity(id, type, address)
    private var mutationPossible = false
    private var expectedOwnedProfile: Tier2MixerProfileSpec? = null
    private var owned: Pair<Identity, UsbReclamationLease>? = null
    private var listener: AudioManager.OnPreferredMixerAttributesChangedListener? = null
    private var listenerEpoch = 0L

    private fun device(id: Int): AudioDeviceInfo? = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .singleOrNull { it.id == id && (it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET) }
    private fun requireDevice(id: Int): AudioDeviceInfo = device(id) ?: error("USB HAL route unavailable")
    private fun AudioMixerAttributes.profile() = Tier2MixerProfileSpec(
        format.sampleRate, format.encoding, format.channelMask,
        mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT,
        format.channelIndexMask,
    )
    private fun matches(dev: AudioDeviceInfo): Boolean = owned?.let {
        it.first == dev.identity() && registry.isCurrentOwner(it.second)
    } ?: false

    /** Ordinary diagnostic consumer: no ownership acquisition, instrument,
     * preference write or implied admission. Two bounded reads reject a
     * changing profile inventory or foreign preference. Not an ABA proof. */
    internal data class Inspection(val supported: List<Tier2MixerProfileSpec>,
        val preferred: Tier2MixerProfileSpec?)
    @Synchronized
    internal fun inspect(deviceId: Int, address: String): Inspection? {
        val initial = device(deviceId)?.identity() ?: return null
        if (address.isBlank() || initial.address != address) return null
        fun read(): Inspection? {
            if (device(deviceId)?.identity() != initial) return null
            val supported = getSupportedMixerProfiles(deviceId)
            if (supported.size > 256 || supported.size != supported.distinct().size) return null
            val preferred = getPreferredMixerProfile(deviceId)
            if (device(deviceId)?.identity() != initial) return null
            return Inspection(supported.sortedWith(compareBy({ it.sampleRateHz },
                { it.encoding }, { it.channelMask }, { it.channelIndexMask }, { it.isBitPerfectBehavior })), preferred)
        }
        return try {
            val first = read() ?: return null
            val second = read() ?: return null
            second.takeIf { it == first && device(deviceId)?.identity() == initial }
        } catch (_: RuntimeException) { null }
    }

    @Synchronized
    override fun getSupportedMixerProfiles(deviceId: Int): List<Tier2MixerProfileSpec> {
        val dev = requireDevice(deviceId)
        val identity = dev.identity()
        val result = audioManager.getSupportedMixerAttributes(dev).map { it.profile() }
        check(device(deviceId)?.identity() == identity) { "USB HAL identity changed during profile query" }
        return result
    }

    @Synchronized
    override fun setPreferredMixerProfile(deviceId: Int, profile: Tier2MixerProfileSpec): Boolean {
        if (!profile.isBitPerfectBehavior || profile.encoding !in setOf(2,21,22) ||
            profile.sampleRateHz !in 8_000..384_000 || profile.channelMask !in setOf(4,12) || profile.channelIndexMask != 0) return false
        val dev = requireDevice(deviceId)
        val inventory = audioManager.getSupportedMixerAttributes(dev)
        if (inventory.size > 256 || device(deviceId)?.identity() != dev.identity()) return false
        val attr = inventory.singleOrNull { it.profile() == profile } ?: return false
        if (owned == null) {
            val lease = registry.tryAcquire("hal:$deviceId", UsbAudioOutputTier.TIER_2_ANDROID14_HAL_BIT_PERFECT) ?: return false
            // Check the existing preference only AFTER acquiring the shared lease.
            // Otherwise a concurrent DEFAULT write can occur between the read and claim.
            val vacant = try {
                device(deviceId)?.identity() == dev.identity() &&
                    audioManager.getPreferredMixerAttributes(mediaAttributes, dev) == null
            } catch (_: RuntimeException) { false }
            if (!vacant) { registry.releaseIfOwned(lease); return false }
            owned = dev.identity() to lease
        }
        if (!matches(dev) || device(deviceId)?.identity() != dev.identity()) return false
        val before = audioManager.getPreferredMixerAttributes(mediaAttributes, dev)?.profile()
        // Even an identical-looking profile is not ours before the first write.
        if (before != null && (!mutationPossible || before != expectedOwnedProfile)) return false
        if (device(deviceId)?.identity() != dev.identity() || !matches(dev)) return false
        expectedOwnedProfile = profile
        mutationPossible = true
        // A clean false with successful identity-bound readback proving OUR
        // profile absent does not authorize clearing a foreign DEFAULT preference.
        val accepted = audioManager.setPreferredMixerAttributes(mediaAttributes, dev, attr)
        if (!accepted) {
            try {
                if (matches(dev) && device(deviceId)?.identity() == dev.identity()) {
                    val after = audioManager.getPreferredMixerAttributes(mediaAttributes, dev)?.profile()
                    if (after != profile && device(deviceId)?.identity() == dev.identity()) {
                        mutationPossible = false
                        clearPreferredMixerProfile(deviceId)
                    }
                }
            } catch (_: RuntimeException) { /* retain cleanup obligation */ }
        }
        return accepted
    }

    @Synchronized
    override fun getPreferredMixerProfile(deviceId: Int): Tier2MixerProfileSpec? {
        val dev = requireDevice(deviceId) // absence is NOT proof of no preference
        if (owned != null && !matches(dev)) error("USB HAL identity changed")
        val result = audioManager.getPreferredMixerAttributes(mediaAttributes, dev)?.profile()
        check(device(deviceId)?.identity() == dev.identity() && (owned == null || matches(dev))) {
            "USB HAL identity changed during readback"
        }
        return result
    }

    @Synchronized
    override fun clearPreferredMixerProfile(deviceId: Int): Boolean {
        // No acquired claim means no own mutation to undo. Do not query or clear
        // another owner's preference after a denied acquisition.
        val claim = owned ?: return true
        if (claim.first.id != deviceId) return false
        if (!mutationPossible) {
            if (!registry.releaseIfOwned(claim.second)) return false
            owned = null
            expectedOwnedProfile = null
            return true
        }
        val dev = device(deviceId) ?: return false
        if (!matches(dev)) return false
        val before = audioManager.getPreferredMixerAttributes(mediaAttributes, dev)
        // Do not clear an externally installed DEFAULT preference.
        if (before != null && before.profile() != expectedOwnedProfile) return false
        if (before != null && !audioManager.clearPreferredMixerAttributes(mediaAttributes, dev)) return false
        if (device(deviceId)?.identity() != claim.first || audioManager.getPreferredMixerAttributes(mediaAttributes, dev) != null ||
            device(deviceId)?.identity() != claim.first || !matches(dev)) return false
        if (!registry.releaseIfOwned(claim.second)) return false
        owned = null
        expectedOwnedProfile = null
        mutationPossible = false
        return true
    }

    // No extra read outside the lease: another legitimate owner may acquire immediately.
    override fun clearAndVerifyPreferredMixerProfile(deviceId: Int): Boolean = clearPreferredMixerProfile(deviceId)

    @Synchronized
    override fun registerPreferredMixerListener(onChanged: (Int, Tier2MixerProfileSpec?) -> Unit): Boolean {
        unregisterPreferredMixerListener()
        val epoch = ++listenerEpoch
        val next = AudioManager.OnPreferredMixerAttributesChangedListener { attrs, dev, _ ->
            if (attrs.usage == mediaAttributes.usage) {
                // Re-read actual preference rather than delayed callback payload.
                val event = synchronized(this) {
                    if (epoch != listenerEpoch || !matches(dev)) null else
                        dev.id to runCatching { getPreferredMixerProfile(dev.id) }.getOrNull()
                }
                if (event != null) onChanged(event.first, event.second)
            }
        }
        listener = next
        try { audioManager.addOnPreferredMixerAttributesChangedListener(callbackExecutor, next) }
        catch (e: RuntimeException) {
            ++listenerEpoch
            // A registration may have partially succeeded; try exact removal.
            runCatching { audioManager.removeOnPreferredMixerAttributesChangedListener(next) }
            listener = null
            throw e
        }
        return true
    }

    @Synchronized
    override fun unregisterPreferredMixerListener() {
        ++listenerEpoch
        val old = listener ?: return
        audioManager.removeOnPreferredMixerAttributesChangedListener(old)
        listener = null
    }
}
