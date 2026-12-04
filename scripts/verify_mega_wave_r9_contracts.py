#!/usr/bin/env python3
"""R9 offline wiring invariants. Static checks complement JVM production-policy tests.
No Android runtime, network, USB hardware, or checkout writes are required.
"""
from pathlib import Path
ROOT=Path(__file__).resolve().parent.parent
P=lambda x: (ROOT/x).read_text()
ctrl=P('player/src/main/java/org/michimusic/player/AudioController.kt')
callback=P('player/src/main/java/org/michimusic/player/MichiMediaLibrarySessionCallback.kt')
provider=P('player/src/main/java/org/michimusic/player/LibraryProvider.kt')
meta=P('player/src/main/java/org/michimusic/player/PlaybackMediaMetadata.kt')
policy=P('player/src/main/java/org/michimusic/player/wave2/Wave2CuePlaybackCommitPolicy.kt')
mut=P('player/src/main/java/org/michimusic/player/wave2/Wave2CueQueueMutationPolicy.kt')
epoch=P('player/src/main/java/org/michimusic/player/wave2/Wave2CueMediaSessionEpoch.kt')
def section(data,start,end):
    return data.split(start,1)[1].split(end,1)[0]
checks={
    'service_only_receipt': 'cueServiceResolved = true' in provider,
    'verified_marker_only_for_cue': 'if (cueServiceResolved) putBoolean(EXTRA_CUE_SERVICE_RESOLVED, true)' in meta,
    'client_projection_no_service_marker': 'cueServiceResolved = true' not in P('player/src/main/java/org/michimusic/player/Wave2CueSessionFactory.kt'),
    'playback_needs_service_proof': 'timeline.none { it.serviceVerified }' in policy,
    'playback_requires_exact_all_clip_receipts': 'timeline.map { it.clip } != request.clips' in policy,
    'playback_requires_owner_revision': 'request.outputRevision != outputRevision' in policy,
    'playback_requires_intent_generation': 'request.intentGeneration != intentGeneration' in policy,
    'on_timeline_settles': 'settleCueCommit(ctrl)' in section(ctrl,'override fun onTimelineChanged','override fun onPositionDiscontinuity'),
    'no_immediate_cue_autoplay': not any(line.strip() == 'ctrl.play()' for line in section(ctrl,'fun playCueProgram(', 'private fun executePendingPlayQueue').splitlines()),
    'cue_early_ticket': 'pendingCueCommit = Wave2CuePlaybackCommitPolicy.Request(' in section(ctrl,'fun playCueProgram(', 'private fun executePendingPlayQueue'),
    'pause_cancels_pending': 'pendingCueCommit = null' in section(ctrl,'override fun pause()', 'override fun seekTo('),
    'normal_queue_cancels_pending': 'pendingCueCommit = null' in section(ctrl,'override fun playQueue(', 'fun playCueProgram('),
    'service_blocks_append_to_cue': 'Wave2CueQueueMutationPolicy.mayAppend' in callback,
    'service_blocks_stale_append': 'queueEpoch.mayAppend(epoch)' in callback,
    'service_blocks_stale_set': 'queueEpoch.isCurrent(ticket)' in callback,
    'callback_closes_epoch_on_exception': 'queueEpoch.finish(ticket)' in callback,
    'controller_blocks_append': 'if (isCueQueue()) return' in section(ctrl,'override fun addToQueue(', 'override fun moveQueueItem('),
    'controller_blocks_remove': 'if (isCueQueue()) return' in section(ctrl,'override fun removeFromQueue(', 'override fun clearQueue('),
    'controller_blocks_shuffle': 'if (isCueQueue()) return' in section(ctrl,'override fun toggleShuffle()', 'override fun setSleepTimer('),
    'controller_preserves_durable_clear': 'Wave2CuePersistencePolicy.containsTransientId' in ctrl,
    'serial_fences_pending_cue': 'pendingCue.get() == 0' in epoch and '!cueProgramIntent.get()' in epoch,
    'replacement_rejects_mixed': 'Wave2CueBatchPolicy.isCanonicalRequest' in mut,
    'new_jvm_runner_exists': (ROOT/'scripts/verify_mega_wave_cue_commit_jvm.sh').is_file(),
}
for key,ok in checks.items():
    print(('PASS' if ok else 'FAIL'),key)
if not all(checks.values()):
    raise SystemExit(f'R9_STATIC={sum(checks.values())}/{len(checks)}_FAIL')
print(f'R9_STATIC={len(checks)}/{len(checks)}_PASS')
