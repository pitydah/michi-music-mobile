package org.michimusic.mobile.playback

import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.SignalTruthPlaybackOccurrence
import org.michimusic.core.models.SignalTruthRuntimeEvidenceGate
import org.michimusic.core.models.SignalTruthEvidenceStage

/** Match a live queue occurrence, then consume the existing AudioTrack evidence gate.
 * A HAL preference alone must never produce a new AudioTrack receipt. */
object UsbMixerTrackEvidence {
    fun project(observation: AudioSignalObservation?, occurrence: SignalTruthPlaybackOccurrence,
        nowElapsedMs: Long, halConfirmed: Boolean): ControlReadbackEvidence {
        val filtered = observation?.let {
            SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(it, nowElapsedMs,
                occurrence.queueEntryId, occurrence.trackId, occurrence.sourceId, occurrence)
        }
        val validTrack = filtered != null && filtered.outputConfig != null &&
            SignalTruthRuntimeEvidenceGate.isCurrentlyObserved(filtered, SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK, nowElapsedMs)
        return ControlReadbackEvidence(engineAcceptedConfig = halConfirmed,
            halReadbackMatchesRequest = halConfirmed,
            observedAudioTrackGeneration = if (validTrack) filtered!!.audioTrackGeneration else 0L,
            observedAudioTrackSampleRateHz = if (validTrack) filtered!!.outputConfig?.sampleRate else null)
    }
}
