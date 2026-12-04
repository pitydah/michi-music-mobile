#!/usr/bin/env python3
"""R15 source and wiring invariants; structural evidence only, not Android runtime."""
from pathlib import Path
p=Path(__file__).resolve().parents[1]
def read(path):return (p/path).read_text(encoding="utf-8")
base="player/src/main/java/org/michimusic/player/"
provider=read(base+"wave2/Wave2UsbMedia3OutputProvider.kt")
src=read(base+"wave2/Wave2SincPcmResampler.kt")
adapter=read(base+"wave2/Wave2OptionalPcmSrcAudioProcessor.kt")
player=read(base+"PlayerController.kt")
audio=read(base+"AudioController.kt")
identity=read(base+"UsbHotplugRecoveryIdentity.kt")
service=read(base+"MichiPlaybackService.kt")
preflight=read("scripts/verify_signal_truth_candidate.sh")
checks={
  "implements_media3_1_9_provider":"AudioOutputProvider" in provider and "override fun getAudioOutput" in provider,
  "never_install_provider_without_dac_clock":"Wave2UsbMedia3OutputProvider" not in player and "Wave2UsbMedia3OutputProvider" not in service,
  "single_exclusive_issue":"exclusiveOutputIssued" in provider and "stale or second exclusive output" in provider,
  "normal_audio_outputs_can_reconfigure":"return androidOutput.getAudioOutput(config)" in provider,
  "revoked_exclusive_no_android_fallback":"exclusiveEverArmed" in provider and "exclusive lease revoked" in provider,
  "format_support_is_direct":"FORMAT_SUPPORTED_DIRECTLY" in provider and "FormatSupport.UNSUPPORTED" in provider,
  "no_implicit_src_in_exclusive":"f.sampleRate == active.sampleRateHz" in provider,
  "no_encoded_audio_in_exclusive":"f.sampleMimeType == MimeTypes.AUDIO_RAW" in provider,
  "no_default_offload_in_exclusive":"!cfg.enableOffload" in provider,
  "no_tunneling":"!cfg.enableTunneling" in provider,
  "no_playback_speed_transform":"!cfg.enablePlaybackParameters" in provider,
  "independent_playout_clock_required":"verifiedPlayoutPositionUs" in provider,
  "native_usb_port_must_be_prepared":"port.prepared(active.deviceKey, active.queueEpoch)" in provider,
  "exclusive_uses_existing_bridge":"Wave2UsbDecodedPcmBridge(port" in provider,
  "no_audio_track_fanout":"AudioTrack(" not in provider,
  "existing_audio_track_observer_preserved":"registerCreatedAudioTrack(track, config)" in player,
  "renderer_unchanged":"MediaCodecAudioRenderer(" in player,
  "recovery_identifies_clip_boundaries":"clippingStartMs" in identity and "clippingEndMs" in identity,
  "recovery_requires_same_track_identity":"recoveryIdentity?.remainsTheSame(captureRecoveryIdentity()) == true" in player,
  "recovery_requires_intent_generation":"MichiPlaybackIntentFence.permits(" in player,
  "user_play_requires_local_intent":"!intent.localAllowed || intent.pending" in audio,
  "user_play_revocation_checked_after_dispatch":"after != owner" in audio,
  "src_polyphase_bounded_history":"capacity = 4096" in src and "Array(phaseCount)" in src,
  "src_anti_alias_lowpass":"min(1.0, outputRateHz.toDouble() / inputRateHz)" in src,
  "src_no_auto_enable":"Wave2OptionalPcmSrcAudioProcessor" not in service,
  "src_marks_active_pcm_float":"C.ENCODING_PCM_FLOAT" in adapter,
  "src_preserves_chunk_state":"private var framesReceived" in src and "private var framesProduced" in src,
  "src_eos_exact_frame_count":"framesReceived * outputRateHz.toLong()" in src,
  "src_no_automatic_int_depth_conversion":"throw AudioProcessor.UnhandledAudioFormatException" in adapter,
  "src_discontinuity_reset":"override fun onFlush()" in adapter,
  "src_end_of_stream_tail":"override fun onQueueEndOfStream()" in adapter,
  "r15_provider_test": "verify_mega_wave_usb_output_provider_jvm.sh" in preflight,
  "r15_src_engine_test": "verify_mega_wave_pcm_src_jvm.sh" in preflight,
  "r15_src_media3_test": "verify_mega_wave_pcm_src_media3_jvm.sh" in preflight,
  "r15_usb_recovery_test": "verify_mega_wave_usb_recovery_identity_jvm.sh" in preflight,
  "r14_contracts_retained":"verify_mega_wave_r14_contracts.py" in preflight,
  "signal_truth_evidence_retained":"verify_signal_truth_evidence_jvm.sh" in preflight,
}
for name,success in checks.items():print(f"{'PASS' if success else 'FAIL'} R15_{name}")
assert all(checks.values()),f"R15_STATIC={sum(checks.values())}/{len(checks)} FAIL"
print(f"R15_STATIC={len(checks)}/{len(checks)} PASS")
