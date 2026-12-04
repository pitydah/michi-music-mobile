#!/usr/bin/env python3
"""R10 static cross-module guard: scoped CUE multifile import from owned queue.
Evidence is source wiring only, NOT Compose/Media3 typecheck or device proof.
"""
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
read=lambda path: (ROOT/path).read_text(encoding='utf-8')
policy=read('player/src/main/java/org/michimusic/player/wave2/Wave2CueOwnedQueuePolicy.kt')
ui=read('app/src/main/java/org/michimusic/mobile/ui/components/wave2/Wave2CueImportAction.kt')
now=read('app/src/main/java/org/michimusic/mobile/ui/screens/NowPlayingScreen.kt')
factory=read('player/src/main/java/org/michimusic/player/Wave2CueSessionFactory.kt')
manager=read('app/src/main/java/org/michimusic/mobile/playback/PlaybackSessionManager.kt')
provider=read('player/src/main/java/org/michimusic/player/LibraryProvider.kt')
callback=read('player/src/main/java/org/michimusic/player/MichiMediaLibrarySessionCallback.kt')
test=read('player/src/test/java/org/michimusic/player/wave2/Wave2CueOwnedQueuePolicyTest.kt')
projtests=read('player/src/test/java/org/michimusic/player/Wave2CueSessionFactoryTest.kt')
checks={
    'entry_receives_real_playback_queue': 'queueTracks = presentation.queue' in now,
    'picker_scopes_to_local_track': 'localPlaybackEligible && it.source == TrackSource.LOCAL' in ui,
    'picker_uses_explicit_user_document': 'ActivityResultContracts.OpenDocument()' in ui,
    'picker_reads_on_io_dispatcher': 'withContext(Dispatchers.IO) { readCuePreview(' in ui,
    'picker_bounded_bytes_and_strict_utf8': 'output.size() + n > Wave2CueImportPolicy.MAX_CUE_BYTES' in ui and 'CodingErrorAction.REPORT' in ui,
    'queue_inspection_is_bounded': 'const val MAX_QUEUE_ROWS = 128' in policy and 'queueTracks.size <= Wave2CueOwnedQueuePolicy.MAX_QUEUE_ROWS' in ui,
    'physical_names_from_existing_library_rows': 'physicalDisplayName(context, track.filepath)' in ui,
    'cue_names_never_used_as_uris': 'selection.files.mapValues' in ui and 'rows.single { it.first == candidate }.second' in ui,
    'owner_matches_selected_current_track': 'require(selected.values.any { it == anchor })' in policy,
    'exact_names_or_reject': 'it.displayName == name' in policy and 'require(matches.size == 1)' in policy,
    'no_cross_library_files': 'require(owner.sourceId == anchor.sourceId)' in policy,
    'no_duplicate_physical_uri': 'it.sourceUri }.distinct().size == selected.size' in policy,
    'no_remote_or_unverified_source_uri': 'candidate.local &&' in policy and 'Wave2CueSessionReceipt.allowedLocalPath(candidate.sourceUri)' in policy,
    'physical_time_windows_rechecked': 'Wave2CueProgram.plan(parsed' in policy,
    'picker_revokes_on_queue_change': 'submitted.sameQueue(latestQueue)' in ui and 'item.request.sameQueue(latestQueue)' in ui,
    'picker_revokes_on_owner_change': 'submitted.anchor.matches(latestTrack)' in ui and 'item.request.anchor.matches(latestTrack)' in ui,
    'manager_rechecks_local_authority': 'MichiLocalPlaybackGate.permits(' in manager[manager.index('fun playCueProgram('):manager.index('fun playQueue(')],
    'session_revalidates_physical_rows': 'Wave2CueSessionReceipt.authorized(' in provider and 'resolveVerifiedCueClip' in provider,
    'cue_whole_program_is_atomic': 'Wave2CueBatchPolicy.acceptsWholeProgram' in provider and 'queueEpoch.isCurrent(ticket)' in callback,
    'physical_uri_projection_not_cue_filename': 'uriForOwnedPath(physical.filepath)' in factory,
    'no_implicit_file_scan_or_persisted_grant': 'listFiles(' not in ui and 'takePersistableUriPermission' not in ui,
    'explicit_confirmation_only': 'wave2_cue_import_confirm' in ui and 'manager.playCueProgram(item.cueText, item.verifiedFiles, 0)' in ui,
    'owned_queue_regression_inventory': test.count('@Test fun ') == 20,
    'media3_multifile_regression_inventory': projtests.count('@Test fun ') == 15,
    'owned_queue_jvm_runner_present': (ROOT/'scripts/verify_mega_wave_cue_owned_queue_jvm.sh').is_file(),
}
for name,pass_ in checks.items():
    print(('PASS' if pass_ else 'FAIL')+' R10_'+name)
if not all(checks.values()):
    raise SystemExit(f'MEGA_WAVE_R10_STATIC={sum(checks.values())}/{len(checks)}_FAIL')
print(f'MEGA_WAVE_R10_STATIC={len(checks)}/{len(checks)}_PASS')
