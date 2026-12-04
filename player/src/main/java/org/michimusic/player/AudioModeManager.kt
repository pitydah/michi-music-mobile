package org.michimusic.player

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.michimusic.core.models.AudioProcessingMode

private const val TAG = "AudioModeManager"
private const val PREFS_NAME = "michi_audio_mode_prefs"
private const val KEY_AUDIO_MODE = "audio_processing_mode"

/**
 * Autoridad única persistente para el modo de procesamiento de audio
 * (AUTO, TRANSPARENT, DSP).
 */
class AudioModeManager(
    context: Context,
    private val audioEffects: MichiAudioEffects? = null,
    private val replayGainProcessor: ReplayGainAudioProcessor? = null,
    private val usbDacManager: UsbDacManager? = null,
) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _currentMode = MutableStateFlow(loadInitialMode())
    val currentMode: StateFlow<AudioProcessingMode> = _currentMode.asStateFlow()

    private fun loadInitialMode(): AudioProcessingMode {
        val saved = prefs.getString(KEY_AUDIO_MODE, AudioProcessingMode.DSP.name)
        return runCatching { AudioProcessingMode.valueOf(saved ?: AudioProcessingMode.DSP.name) }
            .getOrDefault(AudioProcessingMode.DSP)
    }

    data class ModeWriteReceipt internal constructor(
        val mode: AudioProcessingMode, val revision: Long, val expectedBypass: Boolean,
    )
    private var latestWrite: ModeWriteReceipt? = null

    init { applyMode(_currentMode.value) }

    fun setMode(mode: AudioProcessingMode) { setModeWithReadback(mode) }

    @Synchronized fun setModeWithReadback(mode: AudioProcessingMode): ModeWriteReceipt? {
        latestWrite = null
        prefs.edit().putString(KEY_AUDIO_MODE, mode.name).apply()
        _currentMode.value = mode
        usbDacManager?.scheduleOwnedMixerReconciliation()
        applyMode(mode)
        val processor = replayGainProcessor ?: return null
        return ModeWriteReceipt(mode, processor.beginModeReadback(), processor.isBypassed)
            .also { latestWrite = it }
    }

    /** This receipt proves only the ReplayGain/preamp stage under the chosen mode. */
    @Synchronized fun currentModeReadback(ticket: ModeWriteReceipt,
        liveProcessor: ReplayGainAudioProcessor?): ReplayGainAudioProcessor.CausalReadback? {
        if (latestWrite !== ticket || _currentMode.value != ticket.mode ||
            liveProcessor == null || liveProcessor !== replayGainProcessor ||
            bypassFor(ticket.mode) != ticket.expectedBypass ||
            audioEffects?.isBypassedByMode?.let { it != ticket.expectedBypass } == true) return null
        val proof = liveProcessor.currentModePcmReadback(ticket.revision) ?: return null
        return proof.takeIf { it.bypassed == ticket.expectedBypass && it.rampFramesRemaining == 0 &&
            (!ticket.expectedBypass || it.renderedGain == 1f) }
    }

    /** Passive readback for the graph, including initial configuration and AUTO route changes.
     * Proves the ReplayGain/preamp stage only, not effects in Android or the DAC. */
    data class EffectiveModeReadback(val mode: AudioProcessingMode, val bypassed: Boolean,
        val pcm: ReplayGainAudioProcessor.CausalReadback)

    @Synchronized fun currentEffectiveModeReadback(liveProcessor: ReplayGainAudioProcessor?,
        expected: org.michimusic.player.wave2.Wave2StageOwnerFence.Owner): EffectiveModeReadback? {
        if (liveProcessor == null || liveProcessor !== replayGainProcessor) return null
        val mode = _currentMode.value
        if (expected.mode != mode.name) return null
        val bypass = bypassFor(mode)
        if (audioEffects?.isBypassedByMode?.let { it != bypass } == true) return null
        val proof = liveProcessor.currentGraphReadback(expected) ?: return null
        if (proof.bypassed != bypass || proof.rampFramesRemaining != 0 ||
            (bypass && proof.renderedGain != 1f) || _currentMode.value != mode || bypassFor(mode) != bypass) return null
        return EffectiveModeReadback(mode, bypass, proof)
    }

    private fun bypassFor(mode: AudioProcessingMode): Boolean = when (mode) {
        AudioProcessingMode.TRANSPARENT -> true
        AudioProcessingMode.DSP -> false
        AudioProcessingMode.AUTO -> {
            val observed = currentlyObservedOutput(usbDacManager?.routeStatus?.value)
            observed?.androidType?.let { type ->
                type == android.media.AudioDeviceInfo.TYPE_USB_DEVICE ||
                    type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET ||
                    type == android.media.AudioDeviceInfo.TYPE_USB_ACCESSORY
            } == true
        }
    }

    @Synchronized fun applyMode(mode: AudioProcessingMode) {
        // Route collectors may have captured an earlier mode. Never reapply it.
        if (mode != _currentMode.value) return
        runCatching { Log.i(TAG, "Aplicando modo de audio: $mode") }
        val bypass = bypassFor(mode)
        if (latestWrite?.expectedBypass != bypass) latestWrite = null
        if (audioEffects?.isBypassedByMode != bypass) audioEffects?.isBypassedByMode = bypass
        replayGainProcessor?.isBypassed = bypass
    }
}
