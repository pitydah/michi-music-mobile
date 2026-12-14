package org.michimusic.player.wave2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

/** R27.6: isolated contract regressions only; NOT Android HAL/USB physical E2E. */
class Wave2R276SanitizedSafetyTest {
    @Test fun leAudioMasksRejectFalse32BitMultibitAndApi34Only96k() {
        assertEquals(32, Wave2LeAudioMaskDecoder.decodeBitsPerSample(0x08))
        assertNull(Wave2LeAudioMaskDecoder.decodeBitsPerSample(0x04))
        assertNull(Wave2LeAudioMaskDecoder.decodeBitsPerSample(0x03))
        assertNull(Wave2LeAudioMaskDecoder.decodeSampleRateHz(0xC0, 36))
        assertNull(Wave2LeAudioMaskDecoder.decodeSampleRateHz(0x200, 34))
        assertEquals(96_000, Wave2LeAudioMaskDecoder.decodeSampleRateHz(0x200, 35))
    }
    @Test fun wirelessRouteChangeRevokesStaleAndNeverClaimsLossless() {
        val c = Wave2WirelessDiagnosticsCoordinator()
        c.onRouteChanged(WirelessTransportKind.BLUETOOTH_LE_AUDIO_HEADSET, 11L, 1)
        c.onLeAudioBroadcastReceived(BtLeAudioPublicSample(11L, "LC3", 0x80, 0x08, 10000, 110, 2))
        assertEquals(WirelessDiagnosticsState.NEGOTIATION_EVENT_RECEIVED, c.snapshot(35, true).state)
        assertFalse(c.snapshot(35, true).canClaimLosslessBadge)
        c.onRouteChanged(WirelessTransportKind.BLUETOOTH_LE_AUDIO_HEADSET, 12L, 1)
        assertEquals(WirelessDiagnosticsState.UNAVAILABLE_NO_EVENT_NON_STICKY, c.snapshot(35, true).state)
    }
    @Test fun wirelessPermissionDeniedDoesNotBlockAudioAndMultiRouteIsUnknown() {
        val c = Wave2WirelessDiagnosticsCoordinator()
        c.onRouteChanged(WirelessTransportKind.BLUETOOTH_LE_AUDIO_SPEAKER, 12L, 1)
        val denied=c.snapshot(35,false)
        assertEquals(WirelessDiagnosticsState.PERMISSION_NOT_GRANTED,denied.state)
        assertFalse(denied.playbackBlockedByPermission)
        c.onRouteChanged(WirelessTransportKind.BLUETOOTH_LE_AUDIO_SPEAKER, 12L, 2)
        assertEquals(WirelessDiagnosticsState.MULTI_ROUTE_ACTIVE_API36,c.snapshot(36,true).state)
    }
    @Test fun usbExpectedTeardownCancellationDoesNotPoisonButStreamingDoes() {
        val c = Wave2UsbIsoErrorAndHealthPolicy()
        val z = c.onUrbReaped(UsbIsoUrbReapReport(-2,8,8,-2,0,1000,true))
        assertEquals(UsbIsoReapAction.CONTINUE_TEARDOWN_CANCEL_EXPECTED,z.action)
        assertFalse(z.provesPhysicalDacPlayout)
        assertEquals(UsbIsoReapAction.CONTINUE_CLEAN,c.onUrbReaped(UsbIsoUrbReapReport(0,8,0,0,512,1001)).action)
        val fatal=c.onUrbReaped(UsbIsoUrbReapReport(-104,8,8,-104,0,1002,false))
        assertEquals(UsbIsoReapAction.FATAL_DETACH_CLOSE_AND_SAFE_PAUSE,fatal.action)
        assertTrue(fatal.mustPauseWithoutAutoplay)
    }
    @Test fun usbTeardownCannotSuppressIndependentBusDisconnect() {
        val c=Wave2UsbIsoErrorAndHealthPolicy()
        val fatal=c.onUrbReaped(UsbIsoUrbReapReport(-2,8,8,-19,0,1000,true))
        assertEquals(UsbIsoReapAction.FATAL_DETACH_CLOSE_AND_SAFE_PAUSE,fatal.action)
    }
    @Test fun usbPartialUrbErrorCountAndStaleMonotonicClockFailClosed() {
        val c=Wave2UsbIsoErrorAndHealthPolicy(maxConsecutiveErrorUrbs=3,maxErrorsInWindow=9)
        val partial=c.onUrbReaped(UsbIsoUrbReapReport(0,8,1,-71,896,1200))
        assertEquals(UsbIsoReapAction.CONTINUE_TRANSIENT_ISO_DROP_LOGGED,partial.action)
        val backwards=c.onUrbReaped(UsbIsoUrbReapReport(0,8,0,0,512,1100))
        assertEquals(UsbIsoReapAction.FATAL_DETACH_CLOSE_AND_SAFE_PAUSE,backwards.action)
    }
    @Test fun usbSyncAdvertisesOnlyTheNativeRationalPacer() {
        val a=Wave2UsbSyncModePolicy.classify(UsbIsoEndpointDescriptorInfo(0x01,0x09,0)) // ISO adaptive
        assertEquals(UsbIsoSyncMode.ADAPTIVE_HOST_PACED,a.mode)
        assertTrue(a.supportedByCurrentNativeRing)
        assertFalse(a.requiresExplicitFeedbackUrb)
        val s=Wave2UsbSyncModePolicy.classify(UsbIsoEndpointDescriptorInfo(0x01,0x0D,0)) // ISO sync
        assertEquals(UsbIsoSyncMode.SYNCHRONOUS_SOF_PACED,s.mode)
        assertTrue(s.supportedByCurrentNativeRing)
        // A non-isochronous or IN playback endpoint is never host-paced by this ring.
        assertFalse(Wave2UsbSyncModePolicy.classify(
            UsbIsoEndpointDescriptorInfo(0x01,0x0D,0).copy(bmAttributes=0x0D and 0xFC)).supportedByCurrentNativeRing)
        assertFalse(Wave2UsbSyncModePolicy.classify(
            UsbIsoEndpointDescriptorInfo(0x81,0x09,0)).supportedByCurrentNativeRing)
    }
    @Test fun usbCadence44100HasNoDriftIn8000Microframes() {
        val a=Wave2UsbNominalCadenceAccumulator(44_100,8000)
        var sum=0
        repeat(8000){ sum += a.nextIntervalFrames() }
        assertEquals(44_100,sum)
    }
    @Test fun usbExclusiveFlagDisabledAndSessionLeaseIsSingleFlight() {
        val reg=ProcessUsbReclamationRegistry()
        val req=UsbArbitrationRequest("usb:1234:5678",false,true,false,true,false,true,2,setOf(2),false,true)
        assertEquals(UsbArbitrationVerdict.DENY_TIER1_NO_GO_DISABLED,Wave2UsbExclusiveArbitrationPolicy.evaluateTier1Takeover(req,reg).verdict)
        val lab=req.copy(usbExclusiveFeatureFlagEnabled=true)
        val l=Wave2UsbExclusiveArbitrationPolicy.evaluateTier1Takeover(lab,reg).lease!!
        assertEquals(UsbArbitrationVerdict.DENY_DEVICE_ALREADY_CLAIMED_BY_OTHER_GENERATION,Wave2UsbExclusiveArbitrationPolicy.evaluateTier1Takeover(lab,reg).verdict)
        assertTrue(reg.releaseIfOwned(l))
        val next=Wave2UsbExclusiveArbitrationPolicy.evaluateTier1Takeover(lab,reg).lease!!
        assertFalse(reg.releaseIfOwned(l))
        assertTrue(reg.isCurrentOwner(next))
    }

    private class Port(var listenerAccepted:Boolean=true):Tier2PlatformMixerPort {
        val p=Tier2MixerProfileSpec(96_000,21,12,true)
        var preferred:Tier2MixerProfileSpec?=null
        var listened:((Int,Tier2MixerProfileSpec?)->Unit)?=null
        var clearCalls=0
        override fun getSupportedMixerProfiles(deviceId:Int)=listOf(p)
        override fun setPreferredMixerProfile(deviceId:Int,profile:Tier2MixerProfileSpec):Boolean {preferred=profile;return true}
        override fun getPreferredMixerProfile(deviceId:Int)=preferred
        override fun clearPreferredMixerProfile(deviceId:Int):Boolean {preferred=null;clearCalls++;return true}
        override fun registerPreferredMixerListener(onChanged:(Int,Tier2MixerProfileSpec?)->Unit):Boolean {if(listenerAccepted) listened=onChanged;return listenerAccepted}
        override fun unregisterPreferredMixerListener(){listened=null}
    }
    private fun negotiate(b:Wave2Tier2MixerRuntimeBridge,dev:Int=11,multi:Boolean=false)=b.negotiate(34,dev,true,multi,true,false,96_000,listOf(21),12,true)
    @Test fun tier2ReadbackDoesNotCertifyPhysicalDac() {
        val p=Port();val b=Wave2Tier2MixerRuntimeBridge(p)
        val v=negotiate(b)
        assertEquals(Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED,v.state)
        assertTrue(v.halPreferenceOnlyNotPhysicalDac)
        p.listened!!.invoke(11,null)
        assertEquals(Tier2BridgeState.REVOKED_BY_SYSTEM_LISTENER,b.currentSnapshot().state)
        b.close();assertTrue(p.preferred==null)
    }
    @Test fun tier2WithoutRevocationListenerFailsClosed() {
        val p=Port(listenerAccepted=false);val b=Wave2Tier2MixerRuntimeBridge(p)
        assertEquals(Tier2BridgeState.INACTIVE_HAL_UNKNOWN,negotiate(b).state)
        assertNull(p.preferred)
    }
    @Test fun tier2SwitchDeviceClearsPreviousHalAndMultirouteRevokes() {
        val p=Port();val b=Wave2Tier2MixerRuntimeBridge(p)
        negotiate(b)
        negotiate(b,dev=12)
        assertTrue(p.clearCalls>=1)
        val v=negotiate(b,dev=12,multi=true)
        assertEquals(Tier2BridgeState.BLOCKED_INELIGIBLE,v.state)
        assertNull(p.preferred)
    }
}
