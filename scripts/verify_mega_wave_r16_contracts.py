#!/usr/bin/env python3
"""R16 offline structural checks; they are not an Android/Media3 typecheck."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
count = 0

def source(path):
    value = (ROOT / path).read_text()
    assert value, path
    return value

def check(ok, label):
    global count
    if not ok:
        raise AssertionError(f"R16_CONTRACT:{label}")
    count += 1

player = source("player/src/main/java/org/michimusic/player/PlayerController.kt")
provider = source("player/src/main/java/org/michimusic/player/wave2/Wave2UsbMedia3OutputProvider.kt")
recovery = source("player/src/main/java/org/michimusic/player/UsbHotplugResumeCompletion.kt")
gapless = source("player/src/main/java/org/michimusic/player/wave2/Wave2GaplessPcmStitcher.kt")
master = source("scripts/verify_signal_truth_candidate.sh")
for marker in (
    "UsbHotplugResumeCompletion.Expected(queueEpoch, expectedSpeaker, identity,",
    "fun resumeStillAuthorized(): Boolean",
    "manager.markSpeakerPreferenceRequested()",
    "player.play()",
    "org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits(",
    "recoveryIdentity?.remainsTheSame(captureRecoveryIdentity()) == true",
    "owner.revision == expected.track.ownerRevision",
):
    check(marker in player, f"recovery wiring: {marker}")
check(player.count("if (!resumeStillAuthorized())") == 1 and "if (player.playWhenReady || !resumeStillAuthorized())" in player, "pre/post play double check")
check(player.index("manager.markSpeakerPreferenceRequested()") < player.index("fun resumeStillAuthorized()") <
      player.index("player.play()") < player.rindex("if (!resumeStillAuthorized())"), "recovery order")
for marker in (
    "observed.pendingSpeakerId == null", "observed.authorizedSpeakerId == expected.speakerId",
    "observed.outputIsLocalPhone", "observed.playbackIntentPermitsOriginalGeneration",
    "expected.track.remainsTheSame(observed.track)", "!observed.controllerReleased",
):
    check(marker in recovery, f"post-gesture fence: {marker}")
for marker in (
    "val openingGeneration = generation", "generation != openingGeneration",
    "lease !== active", "runCatching { port.close() }", "port.prepared(active.deviceKey, active.queueEpoch)",
    "!hasVerifiedClock(active)",
    "return generation == armedGeneration && lease === candidate",
):
    check(marker in provider, f"USBFS open atomicity: {marker}")
check("androidOutput.getAudioOutput(config)" in provider, "normal Android path retained")
check("exclusiveEverArmed" in provider, "no speaker fallback after USB lease")
for marker in (
    "encoderDelayFrames", "encoderPaddingFrames", "containsUntrimmedCodecPriming",
    "FloatArray(track.encoderPaddingFrames * channels)",
    "if (delayLeft > 0L)", "tailHead = (tailHead + 1) % padding", "src?.process(pcm, endOfStream = finish)",
    "endTrack(): Boolean", "receivedFrames <= track.encoderDelayFrames.toLong() + track.encoderPaddingFrames",
    "require(track.sampleRateHz == sampleRateHz && track.channels == channels)",
    "require(pcm.size % channels == 0 && pcm.all { it.isFinite() })", "fun abort()",
):
    check(marker in gapless, f"gapless DSP metadata: {marker}")
for path in (
    "scripts/verify_mega_wave_gapless_pcm_jvm.sh", "scripts/verify_mega_wave_usb_resume_commit_jvm.sh",
    "scripts/mega-wave-gapless-jvm/RunGapless.kt",
    "scripts/mega-wave-usb-recovery-jvm/RunResumeCommit.kt",
):
    check((ROOT / path).is_file(), f"offline runner {path}")
for marker in (
    "bash scripts/verify_mega_wave_gapless_pcm_jvm.sh",
    "bash scripts/verify_mega_wave_usb_resume_commit_jvm.sh",
    "python3 scripts/verify_mega_wave_r16_contracts.py",
):
    check(marker in master, f"master candidate verifier: {marker}")
print(f"MEGA_WAVE_R16_STATIC_CONTRACTS={count}/{count} PASS")
