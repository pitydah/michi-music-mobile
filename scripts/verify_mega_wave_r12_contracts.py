#!/usr/bin/env python3
"""R12 native USBFS source compatibility/ownership gate, no Android/physical USB claims."""
from pathlib import Path
r=Path(__file__).resolve().parents[1]
def t(p): return (r/p).read_text(encoding='utf-8')
cpp='player/src/main/cpp/'
java='player/src/main/java/org/michimusic/player/wave2/'
ring=t(cpp+'wave2_usbfs_ring.cpp')
header=t(cpp+'wave2_usbfs_ring.h')
uapi=t(cpp+'wave2_usbfs_uapi.h')
jni=t(cpp+'wave2_usbfs_jni.cpp')
port=t(java+'Wave2AndroidUsbIsoTransportPort.kt')
engine=t(java+'Wave2UsbExclusiveEngine.kt')
host=t(java+'Wave2AndroidUsbExclusiveHostPort.kt')
script=t('scripts/verify_signal_truth_candidate.sh')
checks={
 'native_cmake_library': 'add_library(michi_wave2_usbfs SHARED' in t(cpp+'CMakeLists.txt'),
 'player_gradle_native_link': 'externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }' in t('player/build.gradle.kts'),
 'shared_library_optional_load': 'System.loadLibrary("michi_wave2_usbfs")' in port and 'runCatching' in port,
 'kernel_uapi_fallback': '__has_include(<linux/usbdevice_fs.h>)' in uapi,
 'usbfs_submit': 'USBDEVFS_SUBMITURB' in ring,
 'usbfs_reap': 'USBDEVFS_REAPURBNDELAY' in ring,
 'usbfs_cancel': 'USBDEVFS_DISCARDURB' in ring,
 'usbfs_speed': 'USBDEVFS_GET_SPEED' in ring,
 'no_bulk_as_iso': 'USBDEVFS_BULK' not in ring and 'bulkTransfer' not in ring+port,
 'fd_owned_via_duplicate': 'sys_.duplicate(usbFd)' in ring,
 'java_fd_not_closed_directly': 'sys_.closeFd(fd_)' in ring and 'sys_.closeFd(usbFd)' not in ring,
 'native_buffers_preallocated': 'std::array<uint8_t, kMaxPacket>' in header,
 'one_iso_packet_per_urb': 'number_of_packets = 1' in ring,
 'checked_completion': 'actual_length == found->packet()->length' in ring,
 'fail_closed_completion_error': 'found->urb()->status == 0' in ring and 'found->packet()->status == 0' in ring,
 'abandoned_urb_never_freed': 'gPoisonedUsbfs.store(true)' in ring and 'allocation_.release()' in ring,
 'shutdown_drain': '(pending_ != 0 || feedback.pending) && attempt<128' in ring,
 'never_extra_usb_path': 'authorizedFileDescriptor()' in port and 'manager.openDevice' not in port,
 'not_forcing_kernel_detach': 'claimInterface(found, false)' in host,
 'host_releases_original_owner': 'conn.releaseInterface(intf)' in host,
 'speed_read_after_claim': engine.index('val claimed = if (uac1 != null) host.claimUac1ForRequest(') < engine.index('iso.observedServiceIntervalMicros('),
 'explicit_feedback_bound_to_native': 'override val supportsExplicitFeedback: Boolean get() = native.libraryLoaded' in port and 'nativeArmFeedback' in port,
 'default_kept_unavailable': 'private val iso: Wave2UsbIsoTransportPort = Wave2UsbIsoUnavailable' in engine,
 'not_bitperfect_claimed': 'bitPerfectVerified: Boolean = false' in engine,
 'cannot_open_without_authority': '!host.hasPermission(deviceKey) || !host.attached(deviceKey)' in port,
 'epoch_guard_per_submit': 'state.queueEpoch != queueEpoch' in engine,
 'native_copies_java_bytes': 'GetByteArrayRegion' in jni,
 'jni_bounds_checked': 'length > total - offset' in jni,
 'jni_closed_handle': 'delete asRing(handle)' in jni,
 'native_cpp_fake_tests': 'test_usbfs_ring.cpp' in t('scripts/verify_mega_wave_usbfs_native.sh'),
 'native_compat_build': 'WAVE2_FORCE_USBFS_UAPI' in t('scripts/verify_mega_wave_usbfs_native.sh'),
 'native_kotlin_fake_tests': 'RunUsbFsAdapter.kt' in t('scripts/verify_mega_wave_usbfs_port_jvm.sh'),
 'cumulative_verifier_includes_native': 'verify_mega_wave_usbfs_native.sh' in script and 'verify_mega_wave_usbfs_port_jvm.sh' in script,
 'no_activated_product_audio_sink': 'Wave2UsbFsNative' not in t('player/src/main/java/org/michimusic/player/AudioController.kt'),
 'no_pcm_output_evidence': 'bitPerfectVerified = true' not in engine+port,
}
for key,value in checks.items(): print(('PASS' if value else 'FAIL')+' R12_'+key)
if not all(checks.values()):
    raise SystemExit('MEGA_WAVE_R12_STATIC='+str(sum(checks.values()))+'/'+str(len(checks))+'_FAIL')
print('MEGA_WAVE_R12_STATIC='+str(len(checks))+'/'+str(len(checks))+'_PASS')
