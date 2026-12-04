#!/usr/bin/env python3
"""R14 source invariants: Media3 AudioOutput seam, exact PCM, USBFS backpressure.
Pure offline checks; never a substitute for real Media3 binary/NDK/Android runtime.
"""
from pathlib import Path
r=Path(__file__).resolve().parents[1]
base='player/src/main/java/org/michimusic/player/wave2/'
cpp='player/src/main/cpp/'
def read(p): return (r/p).read_text(encoding='utf-8')
b=read(base+'Wave2UsbDecodedPcmBridge.kt')
o=read(base+'Wave2UsbMedia3AudioOutput.kt')
e=read(base+'Wave2UsbExclusiveEngine.kt')
f=read(base+'Wave2Uac2FeedbackPacer.kt')
p=read(base+'Wave2AndroidUsbIsoTransportPort.kt')
native=read(cpp+'wave2_usbfs_ring.cpp')
header=read(cpp+'wave2_usbfs_ring.h')
jni=read(cpp+'wave2_usbfs_jni.cpp')
run=read('scripts/verify_signal_truth_candidate.sh')
service=read('player/src/main/java/org/michimusic/player/MichiPlaybackService.kt')
controller=read('player/src/main/java/org/michimusic/player/PlayerController.kt')
checks={
    'r14_has_direct_buffer_boundary':'class Wave2UsbDecodedPcmBridge' in b and 'buffer.isDirect' in b,
    'native_byte_order_exact':'ByteOrder.nativeOrder()' in b,
    'one_pcm_unit_per_call':'encodedAccessUnitCount != 1' in b,
    'no_pcm_misaligned':'buffer.remaining() % frameBytes != 0' in b,
    'bounded_packet_copy':'ByteArray(3_072)' in b,
    'pcm_not_mutated_before_accept':'val duplicate = buffer.duplicate()' in b and 'buffer.position(buffer.position() + used)' in b,
    'same_buffer_after_partial':'existing !== buffer' in b,
    'timestamp_reuse_invariant':'expectedTimeUs != presentationTimeUs' in b,
    'limit_cannot_mutate':'expectedLimit != buffer.limit()' in b,
    'no_duplicate_sample_fatal':'used % frameBytes != 0' in b,
    'no_fake_recovery_after_flush':'fun flush() = revoke()' in b,
    'bridge_authorized_engine':'engine.submitExactDecodedPcm' in b,
    'native_progress_not_bitperfect':'not a DAC playback timestamp' in jni and 'NOT DAC acoustic' in header,
    'completion_only_out':'completedPcmBytes_ += ' in native,
    'feedback_in_cannot_progress_out':'fb.urb()->status == 0' in native and 'completedPcmBytes_ += ' in native,
    'jni_completed_exposed':'nativeCompletedPcmBytes' in jni,
    'host_completion_port':'completedPcmBytes(handle: Long)' in p,
    'no_completed_on_detach':'!host.hasPermission(key) || !host.attached(key)' in p,
    'native_status_three_way':'nativeSubmitStatus' in jni and 'return ring->active() ? 0 : -1' in jni,
    'native_status_kotlin':'Wave2UsbIsoSubmitResult.BACKPRESSURE' in p,
    'no_teardown_on_backpressure':'0 -> Wave2UsbIsoSubmitResult.BACKPRESSURE' in p,
    'pacer_fixed_transaction':'fun propose(' in e and 'fun commit(packet: Packet)' in e,
    'pacer_feedback_transaction':'fun propose(' in f and 'fun commit(packet: Packet)' in f,
    'engine_only_commits_after_iso_accept':'iso.submitWithResult(' in e and 'val committed =' in e,
    'engine_no_commit_backpressure':'Wave2UsbIsoSubmitResult.BACKPRESSURE -> no()' in e,
    'engine_fatal_closes':'reject(iso.terminalFaultDetail() ?: "native ISO transport rejected packet")' in e,
    'revoke_on_permission_loss':'USB authority lost while native transport accepted packet' in e,
    'wallclock_monotonic':'System::nanoTime' in f and 'staleAfterNanos' in f,
    'feedback_clock_no_decrease':'ageNanos < 0L' in f,
    'packet_staleness_still_enforced':'packetNumber - feedbackAtPacket >= stalePacketBudget' in f,
    'media3_api_1_9':'androidx.media3.exoplayer.audio.AudioOutput' in o and 'override fun write(' in o,
    'media3_audio_output_no_android_track':'AudioTrack(' not in o and 'DefaultAudioSink(' not in o,
    'media3_no_play_without_verified_clock':'if (readBoundedClock() == null) return' in o,
    'media3_clock_unset_without_evidence':'C.TIME_UNSET' in o,
    'media3_paused_does_not_submit':'if (!playing) return false' in o,
    'media3_write_backpressure':'Status.BACKPRESSURE -> false' in o,
    'media3_no_system_volume_dsp':'if (volume != 1f) invalidate()' in o,
    'media3_no_speed_tamper':'playbackParams != PlaybackParameters.DEFAULT' in o,
    'media3_no_audio_effect':'if (effectId != 0) invalidate()' in o,
    'media3_no_route_takeover':'if (preferredDevice != null) invalidate()' in o,
    'media3_output_not_wired_without_clock':'Wave2UsbMedia3AudioOutput' not in controller and 'Wave2UsbMedia3AudioOutput' not in service,
    'real_audio_track_receipts_preserved':'registerCreatedAudioTrack(track, config)' in controller,
    'unchanged_single_renderer':'MediaCodecAudioRenderer(' in controller,
    'new_output_test':'RunUsbOutput.kt' in read('scripts/verify_mega_wave_usb_audio_output_jvm.sh'),
    'new_media3_surface_test':'RunMedia3Output.kt' in read('scripts/verify_mega_wave_usb_media3_output_jvm.sh'),
    'new_engine_backpressure_test':'RunBackpressure.kt' in read('scripts/verify_mega_wave_usb_backpressure_jvm.sh'),
    'old_usbfs_native_suite_preserved':'for MODE in linux compat' in read('scripts/verify_mega_wave_usbfs_native.sh'),
    'candidate_runs_r14':'verify_mega_wave_r14_contracts.py' in run,
    'candidate_runs_backpressure':'verify_mega_wave_usb_backpressure_jvm.sh' in run,
    'candidate_runs_media3_stubs':'verify_mega_wave_usb_media3_output_jvm.sh' in run,
    'exclusive_not_claimed':'bitPerfectVerified = true' not in e,
}
for k,v in checks.items(): print(('PASS' if v else 'FAIL')+' R14_'+k)
if not all(checks.values()): raise SystemExit(f'MEGA_WAVE_R14_STATIC={sum(checks.values())}/{len(checks)} FAIL')
print(f'MEGA_WAVE_R14_STATIC={len(checks)}/{len(checks)} PASS')
