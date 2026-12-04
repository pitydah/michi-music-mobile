package org.michimusic.player
import android.media.*
import org.michimusic.core.models.*
import org.michimusic.mobile.playback.*
import org.michimusic.player.wave2.*
private var passed=0
private val fixtures=mutableListOf<UsbDacManager>()
private fun checkCase(name:String,body:()->Unit) { PlayerDependencies.outputAuthority.value=PlayerDependencies.OutputAuthority(); android.os.Build.VERSION.SDK_INT=34;try { body();passed++;println("PASS $name") } finally {
    for (m in fixtures) {
        val a=m.audioManager!!;a.devices=arrayOf(AudioDeviceInfo(9,11));a.wrongReadback=null;a.throwRead=false;a.retainOnClear=false;a.clearOk=true;a.afterSet=null;a.current=null
        check(m.clearOwnedDefaultMixerPreference())
    };fixtures.clear()
} }
private fun fixture()=UsbDacManager(AudioManager()).also { PlayerDependencies.usbDacManager=it;fixtures.add(it) }
fun main(){
    checkCase("global diagnostic reservation excludes ordinary mixer writes") {
        val m=fixture();val f=Wave2ProcessHalQualificationFence.shared;val t=requireNotNull(f.freeze())
        try { check(m.requestMixerRateWithReadback(96000)==null && m.audioManager!!.writes==0) }
        finally { check(f.thaw(t)) }
    }
    checkCase("R27.86 successor coordinates exact old HAL cleanup without admission") {
        val old=fixture(); val a=old.audioManager!!
        old.testSelect(a.devices.single()); PlayerDependencies.playbackEvidenceOccurrence.value=SignalTruthPlaybackOccurrence("service",2,"queue","track","source")
        val ctx=Wave2Tier2OwnerRuntime.Context(1,"service",2,1,9,"usb:a")
        val profile=Tier2MixerProfileSpec(96000,21,12,true)
        a.supported=listOf(a.profile.copy(mixerBehavior=1)); a.clearOk=false
        val fence=Wave2NativeOutputReleaseFence(Wave2ProcessHalQualificationFence.shared)
        val t=requireNotNull(fence.freezeForHalQualification()); val h=requireNotNull(fence.cleanupHandle(t))
        val wrong=requireNotNull(fence.cleanupHandle(t))
        check(old.qualifyTier2ForStoppedOwner(ctx,profile,h){true}==Tier2HalQualification.CLEANUP_UNCERTAIN)
        check(!ProcessUsbReclamationRegistry.shared.isQuiescent()); check(a.current!=null)
        fence.dispose(); val successor=UsbDacManager(a).also { PlayerDependencies.usbDacManager=it; fixtures.add(it) }
        synchronized(old) {
            old.testRelease(); val writes=a.writes; a.clearOk=true
            check(!successor.retryStoppedTier2QualificationCleanup(h){true})
            check(!old.retryStoppedTier2QualificationCleanup(wrong){true})
            check(!old.retryStoppedTier2QualificationCleanup(h){false})
            check(a.writes==writes && a.current!=null)
            check(successor.requestMixerRateWithReadback(96000)==null)
            check(old.retryStoppedTier2QualificationCleanup(h){true})
            check(a.current==null && ProcessUsbReclamationRegistry.shared.isQuiescent())
            check(a.writes==writes+1 && !old.isTier2LabAdmissionCurrent(ctx))
            check(!old.retryStoppedTier2QualificationCleanup(h){true})
        }
        check(h.thawAfterVerifiedCleanup()); check(!h.isCurrent()); check(!Wave2ProcessHalQualificationFence.shared.isReserved())
    }
    checkCase("normal mixer exact set and readback") { val m=fixture(); val t=m.requestMixerRateWithReadback(96000)!!;check(t.profile?.sampleRate==96000&&m.isMixerReadbackCurrent(t)&&m.mixerPreferences.rate==96000) }
    checkCase("wrong encoding readback rejected and not persisted") { val m=fixture();m.audioManager!!.wrongReadback=AudioMixerAttributes(AudioFormat(96000,2,12),0);check(m.requestMixerRateWithReadback(96000)==null&&m.mixerPreferences.rate==null) }
    checkCase("bitperfect never selected") { val m=fixture();m.audioManager!!.supported=listOf(m.audioManager.profile.copy(mixerBehavior=1));check(m.requestMixerRateWithReadback(96000)==null&&m.audioManager.writes==0) }
    checkCase("wrong channel index mask rejected") { val m=fixture();m.audioManager!!.wrongReadback=AudioMixerAttributes(AudioFormat(96000,21,12,3),0);check(m.requestMixerRateWithReadback(96000)==null) }
    checkCase("clear requires exact null and present DAC") { val m=fixture();val first=m.requestMixerRateWithReadback(96000)!!;val clear=m.requestMixerRateWithReadback(null)!!;check(clear.profile==null&&m.isMixerReadbackCurrent(clear)&&!m.isMixerReadbackCurrent(first)&&m.mixerPreferences.rate==null) }
    checkCase("clear leaves profile: reject without erasing preference") { val m=fixture();m.requestMixerRateWithReadback(96000)!!;m.audioManager!!.retainOnClear=true;check(m.requestMixerRateWithReadback(null)==null&&m.mixerPreferences.rate==96000) }
    checkCase("lost DAC after clear is not proof") { val m=fixture();m.audioManager!!.afterSet={m.audioManager.devices=emptyArray()};check(m.requestMixerRateWithReadback(null)==null) }
    checkCase("new owner during set rejects old receipt") { val m=fixture();m.audioManager!!.afterSet={PlayerDependencies.outputAuthority.value=PlayerDependencies.OutputAuthority("remote",false,2)};check(m.requestMixerRateWithReadback(96000)==null&&m.mixerPreferences.rate==null) }
    checkCase("queued command cannot write for replacement owner") { val m=fixture();val ctx=UsbMixerReadbackFence.Context(0,1,9);check(m.requestMixerRateWithReadback(96000,ctx)==null&&m.audioManager!!.writes==0) }
    checkCase("device generation changes revoke even if id reused") { val m=fixture();val t=m.requestMixerRateWithReadback(96000)!!;m.manualStallRouteGeneration++;check(!m.isMixerReadbackCurrent(t));m.manualStallRouteGeneration--;check(!m.isMixerReadbackCurrent(t)) }
    checkCase("external preference change permanently revokes") { val m=fixture();val t=m.requestMixerRateWithReadback(96000)!!;m.audioManager!!.current=null;check(!m.isMixerReadbackCurrent(t));m.audioManager.current=m.audioManager.profile;check(!m.isMixerReadbackCurrent(t)) }
    checkCase("read exception is not an observed clear") { val m=fixture();m.audioManager!!.throwRead=true;check(m.requestMixerRateWithReadback(null)==null) }
    checkCase("API 33 and remote cannot issue mixer write") { val m=fixture();android.os.Build.VERSION.SDK_INT=33;check(m.requestMixerRateWithReadback(96000)==null);android.os.Build.VERSION.SDK_INT=34;PlayerDependencies.outputAuthority.value=PlayerDependencies.OutputAuthority("remote",false,2);check(m.requestMixerRateWithReadback(96000)==null&&m.audioManager!!.writes==0) }
    checkCase("Tier1 or Tier2 lease prevents standard mixer write") { val m=fixture();val reg=ProcessUsbReclamationRegistry.shared;for(tier in listOf(UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY,UsbAudioOutputTier.TIER_2_ANDROID14_HAL_BIT_PERFECT)){val l=reg.tryAcquire("x",tier)!!;check(m.requestMixerRateWithReadback(96000)==null);check(reg.releaseIfOwned(l))};check(m.audioManager!!.writes==0) }
    checkCase("replaced manager cannot write or read") { val m=fixture();val t=m.requestMixerRateWithReadback(96000)!!;fixture();check(!m.isMixerReadbackCurrent(t));check(m.requestMixerRateWithReadback(96000)==null) }
    checkCase("new write and copied receipt cannot revive revoked evidence") { val f=UsbMixerReadbackFence();val c=UsbMixerReadbackFence.Context(1,1,9);val r=f.beginWrite();val t=f.commit(r,c,c,null,null,true)!!;check(!f.isCurrent(t.copy(),c));f.revoke(r);check(f.commit(r,c,c,null,null,true)==null);check(!f.isCurrent(t,c)) }
    checkCase("persistent DEFAULT preference blocks both exclusive transports until clear") {
        val m=fixture();val reg=ProcessUsbReclamationRegistry.shared
        check(m.requestMixerRateWithReadback(96000)!=null)
        check(reg.tryAcquire("tier2",UsbAudioOutputTier.TIER_2_ANDROID14_HAL_BIT_PERFECT)==null)
        check(reg.tryAcquire("tier1",UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)==null)
        check(m.clearOwnedDefaultMixerPreference());val l=reg.tryAcquire("tier1",UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)!!;check(reg.releaseIfOwned(l))
    }
    checkCase("USB takeover clears only exact stopped owner and preserves registry fencing") {
        val m=fixture();val a=m.audioManager!!;val registry=ProcessUsbReclamationRegistry.shared
        check(m.requestMixerRateWithReadback(96000)!=null)
        val context=Wave2Tier2OwnerRuntime.Context(1,"service",2,1,9,"usb:a")
        val before=a.writes
        check(!m.clearOwnedDefaultMixerForExclusive(context){false})
        check(!m.clearOwnedDefaultMixerForExclusive(context.copy(deviceAddress="usb:other")){true})
        check(!m.clearOwnedDefaultMixerForExclusive(context.copy(ownerRevision=2)){true})
        check(!m.clearOwnedDefaultMixerForExclusive(context.copy(routeGeneration=2)){true})
        check(a.writes==before && a.current!=null)
        a.retainOnClear=true;check(!m.clearOwnedDefaultMixerForExclusive(context){true})
        check(registry.tryAcquire("tier1",UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)==null)
        a.retainOnClear=false;check(m.clearOwnedDefaultMixerForExclusive(context){true})
        check(a.current==null);val lease=registry.tryAcquire("tier1",UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)!!
        check(registry.releaseIfOwned(lease))
    }
    checkCase("failed cleanup retains registry and does not clear foreign profile") {
        val m=fixture();val a=m.audioManager!!;check(m.requestMixerRateWithReadback(96000)!=null)
        a.retainOnClear=true;check(!m.clearOwnedDefaultMixerPreference());val writes=a.writes
        a.current=a.profile.copy(mixerBehavior=1);check(!m.clearOwnedDefaultMixerPreference()&&a.writes==writes)
        check(ProcessUsbReclamationRegistry.shared.tryAcquire("usb",UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)==null)
    }
    checkCase("same device id with different address cannot release claim") {
        val m=fixture();val a=m.audioManager!!;check(m.requestMixerRateWithReadback(96000)!=null)
        a.devices=arrayOf(AudioDeviceInfo(9,11,address="usb:replacement"));val writes=a.writes
        check(!m.clearOwnedDefaultMixerPreference()&&a.writes==writes)
    }
    checkCase("owner handoff clears exact own preference") {
        val m=fixture();val a=m.audioManager!!;check(m.requestMixerRateWithReadback(96000)!=null)
        PlayerDependencies.outputAuthority.value=PlayerDependencies.OutputAuthority("remote",false,2);m.reconcileOwnedMixerPreference();check(a.current==null)
    }
    checkCase("late Tier2 callback cannot displace current owner when flag toggles") {
        val reg=ProcessUsbReclamationRegistry();val l=reg.tryAcquire("usb",UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)!!
        check(Wave2UsbExclusiveArbitrationPolicy.onLateTier2EventDuringUsbSession(false,l)==l.tier)
    }
    checkCase("manager installs existing Tier2 adapter with exact owner context") {
        val m=fixture();val a=m.audioManager!!;a.supported=listOf(a.profile.copy(mixerBehavior=1))
        m.testSelect(a.devices.single());PlayerDependencies.playbackEvidenceOccurrence.value=SignalTruthPlaybackOccurrence("service",2,"queue","track","source")
        val ctx=Wave2Tier2OwnerRuntime.Context(1,"service",2,1,9,"usb:a")
        val request=Wave2Tier2OwnerRuntime.Request(ctx,34,Tier2MixerProfileSpec(96000,21,12,true),true,true,true,true,true)
        check(!m.prepareTier2ForStoppedOwner(request.copy(context=ctx.copy(ownerRevision=0))){true})
        check(m.prepareTier2ForStoppedOwner(request, safetyCurrent={true}){true});check(a.current?.mixerBehavior==1)
        check(m.requestMixerRateWithReadback(96000)==null)
        val guard=m.captureTier2RendererGuard(1)!!
        check(guard.acceptFormat(true,96000,21,12,0)&&guard.isCurrent())
        PlayerDependencies.playbackEvidenceOccurrence.value=SignalTruthPlaybackOccurrence("service",3,"next","other","source")
        check(!guard.isCurrent())
        m.reconcileOwnedMixerPreference();check(a.current!=null)
        guard.release();m.reconcileOwnedMixerPreference();check(a.current==null)
    }
    checkCase("Tier2 retires only its own DEFAULT preference after stopped authorization") {
        val m=fixture();val a=m.audioManager!!;m.testSelect(a.devices.single())
        PlayerDependencies.playbackEvidenceOccurrence.value=SignalTruthPlaybackOccurrence("service",2,"queue","track","source")
        check(m.requestMixerRateWithReadback(96000)!=null)
        val before=a.current
        a.supported=listOf(a.profile.copy(mixerBehavior=1))
        val c=Wave2Tier2OwnerRuntime.Context(1,"service",2,1,9,"usb:a")
        val r=Wave2Tier2OwnerRuntime.Request(c,34,Tier2MixerProfileSpec(96000,21,12,true),true,true,true,true,true)
        check(!m.prepareTier2ForStoppedOwner(r,safetyCurrent={false}){true} && a.current==before)
        check(!m.prepareTier2ForStoppedOwner(r,safetyCurrent={true}){false} && a.current==before)
        check(m.prepareTier2ForStoppedOwner(r,safetyCurrent={true}){true} && a.current?.mixerBehavior==1)
        check(m.renewTier2HalEvidence(c));a.current=null
        check(!m.renewTier2HalEvidence(c))
        check(!m.isTier2LabAdmissionCurrent(c))
    }
    checkCase("manager selection and release invoke owner cleanup") {
        val m=fixture();val a=m.audioManager!!;m.testSelect(a.devices.single());check(m.requestMixerRateWithReadback(96000)!=null)
        m.testSelect(null);m.reconcileOwnedMixerPreference();check(a.current==null)
        m.testSelect(a.devices.single());check(m.requestMixerRateWithReadback(96000)!=null)
        m.testRelease();m.reconcileOwnedMixerPreference();check(a.current==null&&m.requestMixerRateWithReadback(96000)==null)
    }
    val occ=SignalTruthPlaybackOccurrence("s",2,"q","track","src")
    val epoch=SignalTruthEpoch("s",2,2,11,3,"local_phone",2,SignalTruthRuntimeEvidenceGate.sourceOwnerId("src"),"q")
    val receipt=SignalTruthReceipt(epoch,SignalTruthEvidenceStage.ANDROID_AUDIO_TRACK,EvidenceAuthority.AUDIOTRACK_EVENT,EvidenceState.OBSERVED,1000,6000,"test track")
    val obs=AudioSignalObservation(outputConfig=SignalFormat(sampleRate=96000),trackGeneration=2,audioTrackGeneration=11,routeGeneration=3,trackIdentity="track",trackSourceId="src",mediaEpoch=2,evidenceEpoch=epoch,evidenceReceipts=listOf(receipt))
    val ctx=ControlFeedbackContext(true,1,"s",2,1);val kind=SignalTruthEditorKind.USB_MIXER_OR_TIER2
    checkCase("HAL alone is not a new AudioTrack") { val c=SignalTruthEditorsReadbackCoordinator();c.recordCommittedWrite(kind,ctx,1,11,96000);check(c.projectForEditor(kind,ctx,UsbMixerTrackEvidence.project(obs,occ,1100,true)).state==SignalTruthControlFeedbackState.CONFIGURED_LOCAL) }
    checkCase("fresh new AudioTrack at matching rate confirms software only") { val c=SignalTruthEditorsReadbackCoordinator();c.recordCommittedWrite(kind,ctx,1,10,96000);check(c.projectForEditor(kind,ctx,UsbMixerTrackEvidence.project(obs,occ,1100,true)).state==SignalTruthControlFeedbackState.APPLIED_HAL_REQUESTED_NOT_PHYSICAL_DAC) }
    checkCase("stale, wrong occurrence and wrong rate remain pending") { val c=SignalTruthEditorsReadbackCoordinator();c.recordCommittedWrite(kind,ctx,1,10,96000);for(ev in listOf(UsbMixerTrackEvidence.project(obs,occ,6001,true),UsbMixerTrackEvidence.project(obs,occ.copy(mediaEpoch=3),1100,true),UsbMixerTrackEvidence.project(obs.copy(outputConfig=SignalFormat(sampleRate=48000)),occ,1100,true))){check(c.projectForEditor(kind,ctx,ev).state==SignalTruthControlFeedbackState.CONFIGURED_LOCAL)} }
    println("R27.22 mixer: $passed/$passed PASS")
}
