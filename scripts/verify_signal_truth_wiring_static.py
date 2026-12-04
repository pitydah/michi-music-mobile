#!/usr/bin/env python3
"""R50 source-link audit: guards wiring presence only, NOT Android compilation."""
from pathlib import Path
root = Path(__file__).resolve().parent.parent
checks = {
    'player/src/main/java/org/michimusic/player/MichiPlaybackService.kt': [
        'playbackSessionId = evidenceServiceSessionId',
        'playbackOccurrenceId = queueOccurrence',
        'SignalTruthQueueEntryPolicy.verifiedEntryId(',
        'rtpTap.formatReceipts.collect',
        'truthTracker.onPcmFormatDecoded(receipt.format, receipt.mediaEpoch, receipt.sequence)',
        'controller.sampleActiveAudioTrackForSignalTruth()',
    ],
    'player/src/main/java/org/michimusic/player/SignalTruthTracker.kt': [
        'SignalTruthEvidencePolicy.isObserved(',
        'SignalTruthEvidenceStage.PCM_PROCESSOR',
        'SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK',
        'SignalTruthEvidenceStage.DSP_APPLIED',
        'playbackOccurrenceId',
    ],
    'core/src/main/java/org/michimusic/core/models/SignalTruthRuntimeEvidenceGate.kt': [
        'SignalTruthEvidencePolicy.isObserved(',
        'fun filterForPresentation(',
        'fun filterForVisibleQueue(',
        'sourceOwnerId(observation.trackSourceId)',
    ],
    'player/src/main/java/org/michimusic/player/LibraryProvider.kt': [
        'SignalTruthQueueResolutionPolicy.resolve(',
        'queueEntryId = resolvedTrack.queueEntryId',
        'PlaybackMediaMetadata.build(this, queueEntryId = queueEntryId)',
    ],
    'player/src/main/java/org/michimusic/player/SignalTruthQueueResolutionPolicy.kt': [
        'SignalTruthQueueEntryPolicy.verifiedEntryId(',
        'SignalTruthTrackCandidatePolicy.chooseWithFallback(',
    ],
    'player/src/main/java/org/michimusic/player/PlaybackMediaMetadata.kt': [
        'EXTRA_QUEUE_ENTRY_ID',
        'putString(EXTRA_QUEUE_ENTRY_ID, queueEntryId)',
    ],
    'player/src/main/java/org/michimusic/player/AudioController.kt': [
        'PlaybackMediaMetadata.build(track, queueEntryId = entries[index].entryId)',
        'PlaybackMediaMetadata.build(track, queueEntryId = newEntries.last().entryId)',
        'PlaybackMediaMetadata.build(track, queueEntryId = currentEntries[insertIndex].entryId)',
        'val rowOrderChanged =',
        'SignalTruthQueueEntryPolicy.verifiedEntryId(',
        'SignalTruthQueueEntryPolicy.findRow(',
    ],
    'michi-link-client/src/main/java/org/michimusic/link/rtp/RtpAudioSender.kt': [
        'lastSentPacketAgeMs', 'thisSocket.send(packet)',
        'lastSentPacketNanos = System.nanoTime()',
    ],
    'app/src/main/java/org/michimusic/mobile/playback/SignalTruthRtpSenderReceipt.kt': [
        'fun verifiedSenderReceipt(',
        'SignalTruthEvidenceStage.RTP_SENDER',
        'SignalTruthEvidencePolicy.isObserved(',
        'metrics.lastSentPacketAgeMs',
    ],
    'app/src/main/java/org/michimusic/mobile/playback/SignalTruthGraphProjector.kt': [
        'rtpSenderReceipt: org.michimusic.core.models.SignalTruthReceipt?',
        'SignalTruthEvidencePolicy.isObserved(',
    ],
    'player/src/main/java/org/michimusic/player/PlayerController.kt': [
        'sampleActiveAudioTrackForSignalTruth()',
        'candidate.track.playState == android.media.AudioTrack.PLAYSTATE_PLAYING',
        'candidate.generation == activeTrackGeneration',
    ],
    'app/src/main/java/org/michimusic/mobile/ui/components/SignalTruthMobileSheet.kt': [
        'SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(',
        'SignalTruthResolver.resolveProvenance(safeObservation',
        'SignalTruthGraphProjector.project(',
        'android.os.SystemClock.elapsedRealtime()',
        'verifiedSenderReceipt(',
        'rtpSenderReceipt = currentSenderSample.senderReceipt',
    ],
}
for path, needles in checks.items():
    text = (root / path).read_text()
    for needle in needles:
        assert needle in text, f"Missing source link: {path} :: {needle}"
sheet = (root / 'app/src/main/java/org/michimusic/mobile/ui/components/SignalTruthMobileSheet.kt').read_text()
assert sheet.index('SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(') < sheet.index('SignalTruthResolver.resolveProvenance(safeObservation')
assert sheet.index('SignalTruthResolver.resolveProvenance(safeObservation') < sheet.index('SignalTruthGraphProjector.project(')
print(f"SIGNAL_TRUTH_PRODUCTION_WIRING_STATIC={len(checks)}/{len(checks)}_PASS (source presence/order only)")
