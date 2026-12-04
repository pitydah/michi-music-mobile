#!/usr/bin/env python3
"""R11 USB Exclusive fail-closed code and UI integration source checks.
This is *not* Android SDK build, JNI linkage, USB hardware, or bit-perfect evidence.
"""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
def read(path): return (ROOT / path).read_text(encoding='utf-8')
usb = 'player/src/main/java/org/michimusic/player/wave2/'
topology=read(usb+'Wave2Uac2Topology.kt')
clock=read(usb+'Wave2Uac2ClockControl.kt')
engine=read(usb+'Wave2UsbExclusiveEngine.kt')
host=read(usb+'Wave2AndroidUsbExclusiveHostPort.kt')
scan=read(usb+'Wave2UsbAuthorizedUac2Scan.kt')
ui=read('app/src/main/java/org/michimusic/mobile/ui/components/wave2/Wave2SignalTruthBackendSection.kt')
script=read('scripts/verify_mega_wave_usb_exclusive_jvm.sh')
assertions={
    'raw_descriptors_bounded': 'MAX_BYTES = 65_536' in topology and 'MAX_DESCRIPTORS = 2_048' in topology,
    'uac2_control_version_required': 'if ((bcd shr 8) != 2)' in topology,
    'uac2_pcm_format_explicit': 'a.pcm = formatType == 1 && (formatMask and 1) == 1' in topology,
    'uac2_clock_terminal_chain': 'terminalClocks[a.terminal]' in topology and 'clockSources[clockId]' in topology,
    'uac2_no_cross_config_clock': 'if (seenConfiguration)' in topology,
    'uac2_out_endpoint_not_bulk': '(attr and 3) == 1' in topology and '(addr and 0x80) == 0' in topology,
    'uac2_topology_never_output_proof': 'val isTransportReady: Boolean get() = false' in topology,
    'clock_read_ranges_bounded': 'MAX_RANGES = 32' in clock and 'count changed' in clock,
    'clock_control_request_types': 'BM_GET = 0xA1' in clock and 'BM_SET = 0x21' in clock,
    'clock_requires_explicit_read_write': 'if (controls != 3)' in clock,
    'clock_readback_after_set': 'if (readCurrentRate(port, clock.id, controlInterface) != requestedHz)' in clock,
    'clock_rollback_on_mismatch': 'clock readback mismatch; rollback attempted' in clock,
    'iso_integer_pacing': '1_000_000L' in engine and 'sampleRateHz.toLong() * intervalMicros' in engine,
    'iso_payload_cap': 'PCM demand exceeds advertised ISO payload budget' in engine,
    'native_iso_default_inactive': 'override val nativeIsoAvailable = false' in engine,
    'native_iso_gate_before_claim': engine.index('if (!iso.nativeIsoAvailable)') < engine.index('val claimed = if (uac1 != null) host.claimUac1ForRequest('),
    'native_interval_validation': 'iso.observedServiceIntervalMicros(' in engine and 'native bus interval disagrees' in engine,
    'no_async_without_feedback': 'asynchronous endpoint lacks supported feedback clock' in engine,
    'explicit_user_and_local_authority': '!request.localPlaybackAuthority || !request.userConsented' in engine,
    'all_failures_close_lease': 'private fun reject(reason:' in engine and 'shutdown()' in engine,
    'queue_epoch_per_packet': 'state.queueEpoch != queueEpoch' in engine and 'state.deviceKey != deviceKey' in engine,
    'hotplug_revocation': 'if (state.deviceKey == deviceKey) reject("device detached")' in engine,
    'host_never_force_claim': 'conn.claimInterface(found, false)' in host and 'conn.claimInterface(found, true)' not in host,
    'host_confirms_iso_endpoint': 'ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC' in host,
    'permission_checked_before_open': 'if (!hasPermission(device.deviceName) || !attached(device.deviceName)) return null' in host,
    'native_usb_not_faked_by_java_bulk': 'bulkTransfer(' not in engine+host and 'UsbRequest(' not in engine+host,
    'host_releases_on_failure': 'if (!success) release()' in host and 'conn.releaseInterface(intf)' in host,
    'diagnostic_does_not_request_permission': 'manager.requestPermission(' not in scan and 'hasPermission(device)' in scan,
    'diagnostic_ui_explicit_button': 'wave2_uac2_authorized_diagnostic' in ui and 'onClick = { exclusiveProbeRevision++ }' in ui,
    'diagnostic_not_automatic': 'if (localOwner && PlayerDependencies.outputAuthority.value == owner && exclusiveProbeRevision > 0)' in ui,
    'diagnostic_runs_off_main': 'withContext(Dispatchers.IO)' in ui,
    'ui_never_claims_bitperfect': 'Sin motor isócrono' in ui,
    'offline_fixtures_distinguished': 'AndroidUsbHostStubs.kt' in script and 'AndroidContextStub.kt' in script,
    'no_production_android_stub_files': not (ROOT/'player/src/main/java/android').exists(),
    'driver_remains_absent': 'Wave2UsbIsoUnavailable' in engine,
}
for k,v in assertions.items(): print(('PASS' if v else 'FAIL')+' R11_'+k)
if not all(assertions.values()): raise SystemExit(f'MEGA_WAVE_R11_STATIC={sum(assertions.values())}/{len(assertions)}_FAIL')
print(f'MEGA_WAVE_R11_STATIC={len(assertions)}/{len(assertions)}_PASS')
