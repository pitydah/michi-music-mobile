#!/usr/bin/env python3
"""R13 source invariants for USBFS explicit feedback and exact decoded PCM.
No Android SDK, actual DAC, Media3 sink or acoustic certification is claimed.
"""
from pathlib import Path
r=Path(__file__).resolve().parents[1]
def txt(p): return (r / p).read_text(encoding='utf-8')
cpp='player/src/main/cpp/'
kt='player/src/main/java/org/michimusic/player/wave2/'
ring=txt(cpp+'wave2_usbfs_ring.cpp')
head=txt(cpp+'wave2_usbfs_ring.h')
jni=txt(cpp+'wave2_usbfs_jni.cpp')
port=txt(kt+'Wave2AndroidUsbIsoTransportPort.kt')
engine=txt(kt+'Wave2UsbExclusiveEngine.kt')
feedback=txt(kt+'Wave2Uac2FeedbackPacer.kt')
topo=txt(kt+'Wave2Uac2Topology.kt')
host=txt(kt+'Wave2AndroidUsbExclusiveHostPort.kt')
runner=txt('scripts/verify_signal_truth_candidate.sh')
checks={
 'shared_iso_reap_owner': 'A single USBFS reap owner' in ring and 'USBDEVFS_REAPURBNDELAY' in ring,
 'feedback_single_slot': 'FeedbackSlot' in head and 'bool pending = false' in head,
 'feedback_iso_type': 'fb.urb()->type = USBDEVFS_URB_TYPE_ISO' in ring,
 'feedback_input_ep_only': 'endpointIn < 0x81 || endpointIn > 0x8f' in ring,
 'feedback_word_width': '(wordBytes != 3 && wordBytes != 4)' in ring,
 'feedback_raw_from_kernel': 'fb.packet()->actual_length == feedbackBytes_' in ring,
 'feedback_status_verified': 'fb.urb()->status == 0' in ring and 'fb.packet()->status == 0' in ring,
 'feedback_rearmed_after_reap': 'if (!queueFeedback()) return false' in ring,
 'feedback_latest_sequence': 'feedbackSequence_' in ring and 'feedbackSnapshot()' in ring,
 'shared_cancel_both': 'USBDEVFS_DISCARDURB, feedback.urb()' in ring and 'USBDEVFS_DISCARDURB, slot.urb()' in ring,
 'leak_prevention_on_unreaped': '(pending_ != 0 || feedback.pending)' in ring and 'gPoisonedUsbfs.store(true)' in ring,
 'feedback_jni_boundaries': 'nativeArmFeedback' in jni and 'nativeFeedbackSnapshot' in jni,
 'usb_native_optional': 'System.loadLibrary("michi_wave2_usbfs")' in port and 'runCatching' in port,
 'native_fd_from_authorized_host': 'host.authorizedFileDescriptor()' in port,
 'usb_speed_real': 'native.observedSpeed(fd)' in port,
 'feedback_speed_3_or_4': 'val expected = if (currentSpeed == 2) 3' in port,
 'feedback_preceded_by_authority': '!host.hasPermission(key) || !host.attached(key)' in port,
 'claimed_android_feedback_in': 'ep.direction == UsbConstants.USB_DIR_IN' in host and 'ep.maxPacketSize == wordBytes' in host,
 'topology_feedback_validated': 'invalid explicit feedback endpoint' in topo and 'a.feedbackBytes = raw and 0x07ff' in topo,
 'no_guess_feedback_clock': 'Feedback older than 32ms' in feedback and 'lastSequence > 0L' in feedback,
 'feedback_fs_10_14_hs_16_16': 'if (wordBytes == 3) 14 else 16' in feedback,
 'feedback_bounds': 'expected * 98L / 100L' in feedback and 'expected * 102L / 100L' in feedback,
 'feedback_seq_monotonic': 'seq <= lastSequence' in feedback,
 'stale_feedback_blocks_pcm': 'packetNumber - feedbackAtPacket >= stalePacketBudget' in feedback,
 'no_fake_resampler': 'No SRC, invented silence, frame duplication' in feedback,
 'asynchronous_native_armed': 'iso.configureExplicitFeedback(feedback, candidate.wordBytes)' in engine,
 'async_blocks_until_feedback': 'iso.latestFeedbackWord()?.let(async::observe)' in engine,
 'pcm_exact_encoding': 'source.encoding.validBits == request.validBits' in feedback,
 'pcm_speed_no_morph': 'source.playbackSpeedNumerator == 1' in feedback and 'source.playbackSpeedDenominator == 1' in feedback,
 'pcm_no_hidden_dsp': 'source.processorCount == 0' in feedback,
 'pcm_no_float': 'source.encoding != Wave2UsbPcmInputContract.Encoding.FLOAT_32_LE' in feedback,
 'pcm_exact_submit': 'fun submitExactDecodedPcm(' in engine and 'Wave2UsbPcmDirectGate.matches(observed, request)' in engine,
 'pcm_aligned': 'offset % frameBytes != 0' in engine and 'remainingBytes % frameBytes != 0' in engine,
 'pcm_permission_recheck_after_submit': 'USB authority lost while native transport accepted packet' in engine,
 'native_cpp_both_abi': 'for MODE in linux compat' in txt('scripts/verify_mega_wave_usbfs_native.sh'),
 'jvm_feedback_tests': 'RunUsbFeedback.kt' in txt('scripts/verify_mega_wave_usb_feedback_jvm.sh'),
 'main_candidate_runs_r13_checks': 'verify_mega_wave_r13_contracts.py' in runner and 'verify_mega_wave_usb_feedback_jvm.sh' in runner,
 'no_media3_sink_claim': 'Wave2UsbFsNative' not in txt('player/src/main/java/org/michimusic/player/AudioController.kt'),
 'bit_perfect_false': 'bitPerfectVerified: Boolean = false' in engine and 'bitPerfectVerified = true' not in engine,
}
for k,v in checks.items(): print(('PASS' if v else 'FAIL')+' R13_'+k)
if not all(checks.values()): raise SystemExit(f'MEGA_WAVE_R13_STATIC={sum(checks.values())}/{len(checks)} FAIL')
print(f'MEGA_WAVE_R13_STATIC={len(checks)}/{len(checks)} PASS')
