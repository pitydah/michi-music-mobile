#!/usr/bin/env python3
"""R17 policy wiring checks; intentionally NOT an Android or device integration proof."""
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
checks=0

def source(path):
    s=(ROOT/path).read_text()
    assert s,path
    return s

def check(cond,name):
    global checks
    assert cond,'MEGA_WAVE_R17:'+name
    checks+=1

service=source('player/src/main/java/org/michimusic/player/MichiPlaybackService.kt')
restore=source('player/src/main/java/org/michimusic/player/Wave2StartupRestoreFence.kt')
skip=source('player/src/main/java/org/michimusic/player/Wave2ErrorSkipFence.kt')
output=source('player/src/main/java/org/michimusic/player/wave2/Wave2UsbMedia3AudioOutput.kt')
clock=source('player/src/main/java/org/michimusic/player/wave2/Wave2UsbPlayoutClockFence.kt')
gapless=source('player/src/main/java/org/michimusic/player/wave2/Wave2GaplessPcmStitcher.kt')
for marker in (
    'private val restoreTimelineEpoch = java.util.concurrent.atomic.AtomicLong(0L)',
    'restoreTimelineEpoch.incrementAndGet()',
    'saveScope.launch { restorePlaybackState(libraryProvider) }',
    'Wave2StartupRestoreFence.mayCommit(before, before)',
    'val saved = stateStore.restore()',
    'provider.ensureLoaded()',
    'val items = saved.mediaIds.map { rawId ->',
    'Wave2StartupRestoreFence.canonicalSongId(rawId) ?: return',
    'provider.getItem(canonicalId) ?: return',
    'val resolved = provider.resolveForPlayback(items)',
    'Wave2StartupRestoreFence.completePhysicalQueue(',
    'Wave2StartupRestoreFence.mayCommit(before, restorationSnapshot(p))',
    'p.setMediaItems(resolved, saved.startIndex, saved.positionMs)',
    'p.prepare() // restored state is deliberately PAUSED',
):check(marker in service, 'restore production '+marker)
check(service.index('restoreTimelineEpoch.incrementAndGet()') <
      service.index('saveScope.launch { restorePlaybackState(libraryProvider) }'),
      'timeline watcher registered before restoring')
check(service.index('val resolved = provider.resolveForPlayback(items)') <
      service.index('Wave2StartupRestoreFence.mayCommit(before, restorationSnapshot(p))') <
      service.index('p.setMediaItems(resolved, saved.startIndex, saved.positionMs)'),
      'restore authority must be checked after async resolution')
check('mapNotNull { provider.getItem' not in service, 'no silent drop in service restore')
for marker in (
    'before == now', 'now.mediaItemCount == 0', '!now.playWhenReady',
    'now.ownerLocalPhone', 'now.intentLocalAllowed', '!now.intentPending',
    'now.serviceAlive', 'savedIds.map(::canonicalSongId) == fetchedIds', 'fetchedIds == resolvedIds',
    'startIndex in savedIds.indices', 'positionMs >= 0L',
):check(marker in restore, 'restore policy '+marker)
for marker in (
    'Wave2ErrorSkipFence.Ticket(', 'restoreTimelineEpoch.get()',
    'exoPlayer.nextMediaItemIndex', 'Wave2ErrorSkipFence.permitsBefore(ticket, observe())',
    'exoPlayer.seekTo(ticket.destination.queueIndex, 0L)',
    'exoPlayer.prepare()', 'exoPlayer.play()',
    'manager?.isRecoveryRequired == true',
    'manager?.speakerRecoveryPendingDeviceId != null',
    'MichiPlaybackIntentFence.permits(',
    'source.intentGeneration',
):check(marker in service, 'auto-skip production '+marker)
check(service.count('Wave2ErrorSkipFence.permitsAfterSeek(ticket, observe())') == 3,
      'fence after seek, prepare and play')
check(service.index('Wave2ErrorSkipFence.permitsBefore(ticket, observe())') <
      service.index('exoPlayer.seekTo(ticket.destination.queueIndex, 0L)') <
      service.index('exoPlayer.prepare()') <
      service.index('exoPlayer.play()') <
      service.rindex('Wave2ErrorSkipFence.permitsAfterSeek(ticket, observe())'),
      'auto-skip commit order')
for marker in (
    'ticket.source.remainsTheSame(observed.current)',
    'ticket.destination.remainsTheSame(observed.next)',
    'ticket.destination.remainsTheSame(observed.current)',
    '!observed.usbRecoveryRequired', '!observed.speakerRecoveryPending',
    'observed.playWhenReady', 'observed.serviceAlive',
    '!ticket.source.mediaId.contains("cue-v1-")',
    '!ticket.destination.mediaId.contains("cue-v1-")',
    'ticket.originalIntentGeneration == ticket.source.intentGeneration',
):check(marker in skip,'auto-skip policy '+marker)
for marker in (
    'private val clockFence = Wave2UsbPlayoutClockFence(',
    'if (readBoundedClock() == null) return',
    'if (readBoundedClock() == null) throw AudioOutput.WriteException',
    'val position = readBoundedClock() ?: return C.TIME_UNSET', 'clockFence.invalidate()',
):check(marker in output,'USB playout clock '+marker)
for marker in (
    'lastUs', 'if (faulted) return null', 'received < requireNotNull(lastUs)',
    'faulted = true', 'fun invalidate()',
):check(marker in clock,'USB clock identity '+marker)
for marker in (
    'private val seenOccurrences = HashSet<String>()',
    'track.occurrenceId !in seenOccurrences',
    'seenOccurrences.add(track.occurrenceId)',
    'receivedFrames <= track.encoderDelayFrames.toLong() + track.encoderPaddingFrames',
):check(marker in gapless,'gapless strengthened '+marker)
for p in (
    'scripts/verify_mega_wave_r17_safety_jvm.sh',
    'scripts/verify_mega_wave_r17_clock_jvm.sh',
    'scripts/mega-wave-r17-jvm/RunSafety.kt',
    'scripts/mega-wave-r17-jvm/RunPlayoutClock.kt',
):check((ROOT/p).is_file(),'runner '+p)
src=source('player/src/main/java/org/michimusic/player/wave2/Wave2OptionalPcmSrcAudioProcessor.kt')
for marker in (
    'C.ENCODING_PCM_16BIT -> 2', 'C.ENCODING_PCM_24BIT -> 3',
    'C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4',
    'C.ENCODING_PCM_16BIT -> view.short.toInt() / 32768f',
    'C.ENCODING_PCM_24BIT -> {',
    '((b2 shl 16) or (b1 shl 8) or b0) / 8_388_608f',
    'C.ENCODING_PCM_32BIT -> (view.int.toDouble() / 2_147_483_648.0).toFloat()',
    'check(floats.all { it.isFinite() })',
    'AudioProcessor.AudioFormat.NOT_SET',
):check(marker in src,'explicit PCM SRC signed input '+marker)
check('Wave2OptionalPcmSrcAudioProcessor' not in source('player/src/main/java/org/michimusic/player/MichiPlaybackService.kt'),
      'not silently enabled in playback service')
check('checkIntegerInput(C.ENCODING_PCM_16BIT' in
      source('scripts/mega-wave-usb-audio-output-jvm/RunSrcMedia3.kt'),
      'typed signed PCM SRC source test')
print(f'MEGA_WAVE_R17_STATIC_CONTRACTS={checks}/{checks} PASS')
