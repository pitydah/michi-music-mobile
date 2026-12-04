package org.michimusic.player

import kotlinx.coroutines.flow.MutableStateFlow

class AudioModeManager
class MichiAudioEffects {
    val effectsState = MutableStateFlow(EffectSettings())
    val hasActiveAudioSession = false
    val isBassBoostEffective = false
    val isVirtualizerEffective = false
}
class EffectSettings(val isEnabled: Boolean = false, val bassBoostStrength: Int = 0,
    val virtualizerStrength: Int = 0)
class ReplayGainReceipt(val rampFramesRemaining: Int = 0, val processedFrames: Long = 0L)
class ReplayGainAudioProcessor {
    val isGainActive = false
    val currentReplayGainVolume = 1f
    val currentDspPreampDb = 0f
    val pcmClipSamples = 0L
    val safetyReductionDb = 0f
    fun currentRenderReceipt(): ReplayGainReceipt? = null
    fun invalidateRenderEvidence() {}
    fun invalidateOccurrenceEvidence() {}
}
class PeqReceipt(val revision: Long = 1L, val headroomDb: Float = 0f,
    val processedFrames: Long = 0L, val clippedSamples: Long = 0L, val observedAtMs: Long = 0L)
class HeadphonePeqAudioProcessor {
    fun currentRenderReceipt(): PeqReceipt? = null
    fun invalidateRenderEvidence() {}
}
class HeadphoneProfileStore {
    val state = MutableStateFlow(HeadphoneState())
}
class HeadphoneState(val enabled: Boolean = false)
object PlayerDependencies { val headphoneProfileStore: HeadphoneProfileStore? = null }
class Device(val name: String)
sealed class AudioRouteStatus {
    data class Confirmed(val device: Device): AudioRouteStatus()
    data class RoutedElsewhere(val actual: Device, val requested: Device): AudioRouteStatus()
    data class LastObserved(val device: Device): AudioRouteStatus()
    data class Requested(val device: Device): AudioRouteStatus()
    data class Detected(val device: Device): AudioRouteStatus()
    class Failed: AudioRouteStatus()
    class Unknown: AudioRouteStatus()
    object NoDevice: AudioRouteStatus()
}
class UsbDacManager { val routeStatus = MutableStateFlow<AudioRouteStatus>(AudioRouteStatus.NoDevice) }
class SourceAudioFileFacts(val mimeType: String? = null, val sampleRateHz: Int? = null,
    val bitrateBps: Int? = null, val bitsPerSample: Int? = null)
