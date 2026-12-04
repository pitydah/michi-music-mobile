package org.michimusic.mobile.playback

import org.michimusic.core.models.AudioSignalObservation
import org.michimusic.core.models.DspPipelineStatus

/** Prevent the UI from attaching PCM and local-DSP observations to a different
 * visible track while independent StateFlows are settling after a handoff.
 * Source ID + track ID is necessary, but not sufficient to prove PCM ownership:
 * playback/queue epochs are separate. A blank sourceId is the VALID local library; null means unknown.
 */
internal object SignalTruthOwnerPolicy {
    fun isVisibleTrackCurrent(
        observation: AudioSignalObservation,
        visibleTrackId: String?,
        visibleSourceId: String?,
    ): Boolean = visibleTrackId != null && visibleSourceId != null &&
        observation.trackIdentity == visibleTrackId &&
        observation.trackSourceId != null && observation.trackSourceId == visibleSourceId

    fun forVisibleTrack(
        observation: AudioSignalObservation,
        visibleTrackId: String?,
        usesLocalDecoder: Boolean,
        visibleSourceId: String? = null,
    ): AudioSignalObservation {
        if (!usesLocalDecoder || isVisibleTrackCurrent(observation, visibleTrackId, visibleSourceId)) return observation
        // Preserve route status as status, not as a sample or sink receipt.
        // In particular, a recent route event must never refresh stale PCM.
        return observation.copy(
            sourceFormat = null,
            decodedFormat = null,
            outputConfig = null,
            dspStatus = DspPipelineStatus(),
            sourceObservedAtMs = 0L,
            decodedObservedAtMs = 0L,
            outputObservedAtMs = 0L,
        )
    }
}
