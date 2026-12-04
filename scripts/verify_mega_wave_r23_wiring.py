#!/usr/bin/env python3
"""Check that core R23 components are actually referenced by production code.

A static wiring gate is not a replacement for Android Gradle and physical DAC tests.
"""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
CHECKS = {
    'player/src/main/java/org/michimusic/player/PlayerController.kt': [
        'Wave2SwitchingAudioOutputProvider(', '.setAudioOutputProvider(switchingOutputProvider)',
        'onAndroidTrackCreated = ::registerProviderAudioTrack',
        'onAndroidTrackReleased = ::releaseProviderAudioTrack',
    ],
    'player/src/main/java/org/michimusic/player/MichiPlaybackService.kt': [
        'Wave2PostDspPcmObserver(', 'localFloatDsp, postDspPcmObserver)',
        'signalTruthPcmPulse.pulses.debounce(150L)',
        'postDspPcmObserver.beginMediaEpoch(generation)',
    ],
    'player/src/main/java/org/michimusic/player/Wave2PostDspPcmObserver.kt': [
        'override fun queueInput(inputBuffer: ByteBuffer)',
        'output.put(inputBuffer.slice())', 'peakMeter.recordBufferMetrics',
        'override fun onFlush()',
    ],
    'app/src/main/java/org/michimusic/mobile/playback/PlaybackSessionManager.kt': [
        'client.transferQueue(req).onSuccess {',
        'client.sendPlaybackCommand("play").onSuccess {',
        'scope.launch(ioDispatcher)',
        'runCatching { client.sendPlaybackCommand("pause") }',
    ],
}

def main():
    missing=[]
    for rel, needles in CHECKS.items():
        content=(ROOT / rel).read_text(encoding='utf-8')
        for needle in needles:
            if needle not in content:missing.append(f'{rel} missing {needle}')
    if missing:
        print('FAIL R23 WIRING:', *missing, sep='\n- ')
        return 1
    print('PASS R23 WIRING: playback provider, PCM stage + epoch/pulse and remote compensation')
    return 0

if __name__ == '__main__':
    raise SystemExit(main())
