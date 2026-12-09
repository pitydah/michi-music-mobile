package org.michimusic.player.wave2

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi

/** A passive inventory of the exact Android-routed device. It neither sets a mixer preference
 * nor requests Bluetooth/USB permission, claims a device, changes playback, or reports a codec.
 * Call off the UI thread. Empty capability arrays mean unspecified, NOT no support. */
class Wave2PlatformRouteCapabilities(context: Context) {
    private val manager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    data class MixerProfile(val rateHz: Int, val encoding: Int, val channelMask: Int,
                            val indexMask: Int, val behavior: Int)
    data class DeviceProfile(val encoding: Int, val rates: List<Int>, val masks: List<Int>,
                             val indexMasks: List<Int>, val encapsulation: Int)
    enum class ProfileState { API_UNAVAILABLE, QUERY_FAILED, OBSERVED }
    enum class MixerState { NOT_USB, API_UNAVAILABLE, QUERY_FAILED, OBSERVED }
    data class Snapshot(
        val routeId: Int,
        val routeType: Int,
        val observedElapsedMs: Long,
        val sampleRates: List<Int>,
        val encodings: List<Int>,
        val channelCounts: List<Int>,
        val profileState: ProfileState,
        val deviceProfiles: List<DeviceProfile>,
        val mixerState: MixerState,
        val supportedMixerProfiles: List<MixerProfile>,
        val preferredMixerProfile: MixerProfile?,
        val truncated: Boolean,
    )
    fun assess(snapshot: Snapshot, request: Wave2PcmCapabilityMatrix.Request): Wave2PcmCapabilityMatrix.Result {
        fun mixer(m: MixerProfile) = Wave2PcmCapabilityMatrix.Mixer(
            Wave2PcmCapabilityMatrix.Request(m.rateHz,m.encoding,m.channelMask,m.indexMask),m.behavior)
        return Wave2PcmCapabilityMatrix.assess(request, snapshot.deviceProfiles.map {
            Wave2PcmCapabilityMatrix.Profile(it.encoding,it.rates,it.masks,it.indexMasks,it.encapsulation)
        }, snapshot.profileState == ProfileState.OBSERVED, snapshot.supportedMixerProfiles.map(::mixer),
            snapshot.mixerState == MixerState.OBSERVED,snapshot.preferredMixerProfile?.let(::mixer),snapshot.truncated)
    }
    /** Notification is only an invalidation, never evidence that the new preference is active. */
    fun watchMixerChanges(context: Context, routeId: Int, changed: () -> Unit): AutoCloseable? {
        if (Build.VERSION.SDK_INT < 34) return null
        val am = manager ?: return null
        return try { watchMixerChanges34(context,am,routeId,changed) } catch (_: RuntimeException) { null }
    }
    @RequiresApi(34)
    private fun watchMixerChanges34(context: Context, am: AudioManager, routeId: Int,
        changed: () -> Unit): AutoCloseable {
        val alive = java.util.concurrent.atomic.AtomicBoolean(true)
        val listener = AudioManager.OnPreferredMixerAttributesChangedListener { attributes, device, _ ->
            if (alive.get() && attributes.usage == AudioAttributes.USAGE_MEDIA && device.id == routeId) changed()
        }
        am.addOnPreferredMixerAttributesChangedListener(context.mainExecutor,listener)
        return AutoCloseable { if (alive.compareAndSet(true,false)) runCatching { am.removeOnPreferredMixerAttributesChangedListener(listener) } }
    }
    private data class DeviceFacts(val id: Int, val type: Int, val address: String,
                                   val rates: List<Int>, val encodings: List<Int>, val counts: List<Int>,
                                   val profiles: ProfileInventory, val truncated: Boolean)
    private fun facts(d: AudioDeviceInfo): DeviceFacts {
        val rates = d.sampleRates.distinct().sorted()
        val enc = d.encodings.distinct().sorted()
        val counts = d.channelCounts.distinct().sorted()
        val profiles = if (Build.VERSION.SDK_INT >= 31) try { queryProfiles(d) }
            catch (_: RuntimeException) { ProfileInventory(ProfileState.QUERY_FAILED) }
            else ProfileInventory(ProfileState.API_UNAVAILABLE)
        return DeviceFacts(d.id,d.type,d.address,rates.take(64),enc.take(64),counts.take(64),profiles,
            rates.size>64 || enc.size>64 || counts.size>64 || profiles.truncated)
    }
    private fun isUsb(type: Int) = type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_HEADSET
    private fun isEligible(type: Int) = isUsb(type) || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
        type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
        type == AudioDeviceInfo.TYPE_BLE_BROADCAST
    fun inspect(routeId: Int, routeType: Int, stillCurrent: () -> Boolean): Snapshot? {
        val am = manager ?: return null
        if (routeId <= 0 || !isEligible(routeType) || !stillCurrent()) return null
        fun current() = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).singleOrNull {
            it.id == routeId && it.type == routeType
        }
        return try {
            val device = current() ?: return null
            val before = facts(device)
            val started = SystemClock.elapsedRealtime()
            val mixer = when {
                !isUsb(routeType) -> MixerInventory(MixerState.NOT_USB)
                Build.VERSION.SDK_INT < 34 -> MixerInventory(MixerState.API_UNAVAILABLE)
                else -> try { queryMixer(am,device) } catch (_: RuntimeException) { MixerInventory(MixerState.QUERY_FAILED) }
            }
            // Re-read the preference and device capabilities: a mixed snapshot is not accepted.
            if (mixer.state == MixerState.OBSERVED && Build.VERSION.SDK_INT >= 34) {
                val fresh = current() ?: return null
                if (queryMixer(am,fresh) != mixer) return null
            }
            val after = current()?.let(::facts) ?: return null
            val ended = SystemClock.elapsedRealtime()
            if (!stillCurrent() || before != after || ended < started || ended-started > 2000L) return null
            Snapshot(routeId,routeType,ended,before.rates,before.encodings,before.counts,
                before.profiles.state,before.profiles.profiles,mixer.state,mixer.supported,mixer.preferred,before.truncated || mixer.truncated)
        } catch (_: RuntimeException) { null }
    }
    private data class ProfileInventory(val state: ProfileState, val profiles: List<DeviceProfile> = emptyList(),
                                        val truncated: Boolean = false)
    @RequiresApi(31)
    private fun queryProfiles(device: AudioDeviceInfo): ProfileInventory {
        val announced = device.audioProfiles
        // A partial list is explicitly marked; no inference from missing rows or wildcard arrays.
        var truncated = announced.size > 64
        fun values(a: IntArray): List<Int> {
            val sorted = a.distinct().sorted()
            if (sorted.size > 64) truncated = true
            return sorted.take(64)
        }
        val profiles = announced.take(64).map { p ->
            DeviceProfile(p.format, values(p.sampleRates), values(p.channelMasks),
                values(p.channelIndexMasks), p.encapsulationType)
        }.distinct().sortedWith(compareBy({it.encoding},{it.encapsulation},
            {it.rates.joinToString(",")},{it.masks.joinToString(",")},{it.indexMasks.joinToString(",")}))
        return ProfileInventory(ProfileState.OBSERVED, profiles, truncated)
    }
    private data class MixerInventory(val state: MixerState, val supported: List<MixerProfile> = emptyList(),
                                      val preferred: MixerProfile? = null, val truncated: Boolean = false)
    @RequiresApi(34)
    private fun queryMixer(am: AudioManager,device: AudioDeviceInfo): MixerInventory {
        fun profile(a: AudioMixerAttributes) = MixerProfile(a.format.sampleRate,a.format.encoding,
            a.format.channelMask,a.format.channelIndexMask,a.mixerBehavior)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_NEVER).build()
        val supported = am.getSupportedMixerAttributes(device).map(::profile).distinct().sortedWith(
            compareBy({it.rateHz},{it.encoding},{it.channelMask},{it.indexMask},{it.behavior}))
        return MixerInventory(MixerState.OBSERVED,supported.take(64),
            am.getPreferredMixerAttributes(attrs,device)?.let(::profile),supported.size>64)
    }
}
