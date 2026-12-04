package org.michimusic.player.wave2
import android.media.*
import java.util.concurrent.Executor
fun main(){
 var count=0
 fun ok(name:String,result:Boolean){check(result){name};count++;println("PASS $name")}
 val registry=ProcessUsbReclamationRegistry();val m=AudioManager();val p=AndroidTier2PlatformMixerPort(m,Executor{it.run()},registry)
 val spec=Tier2MixerProfileSpec(96000,21,12,true)
 val tier1=UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY
 fun usb()=registry.tryAcquire("usb:other",tier1)
 val busy=usb()!!;ok("Tier1 excludes HAL",!p.setPreferredMixerProfile(9,spec)&&m.sets==0);registry.releaseIfOwned(busy)
 ok("nonmatching channel rejected",!p.setPreferredMixerProfile(9,spec.copy(channelMask=4)))
 ok("supported exact profile",p.getSupportedMixerProfiles(9)==listOf(spec))
 ok("ordinary diagnostic uses no HAL write or lease",p.inspect(9,"usb:a")?.supported==listOf(spec)&&m.sets==0&&m.clears==0)
 ok("diagnostic rejects mismatched address",p.inspect(9,"usb:wrong")==null)
 m.duplicateProfiles=true
 ok("duplicate profile inventory cannot be a diagnostic receipt",p.inspect(9,"usb:a")==null)
 ok("duplicate advertised profile cannot be activated",!p.setPreferredMixerProfile(9,spec)&&m.sets==0)
 m.duplicateProfiles=false
 ok("invalid channel layout denied",!p.setPreferredMixerProfile(9,spec.copy(channelMask=1))&&m.sets==0)
 ok("invalid rate denied",!p.setPreferredMixerProfile(9,spec.copy(sampleRateHz=384001))&&m.sets==0)
 val originalDevice=m.devices[0]
 m.changeIdentityOnSupported=true
 ok("profile enumeration rejects changed identity",runCatching{p.getSupportedMixerProfiles(9)}.isFailure)
 m.devices=arrayOf(originalDevice);m.changeIdentityOnRead=true
 ok("preferred readback rejects changed identity",runCatching{p.getPreferredMixerProfile(9)}.isFailure)
 m.devices=arrayOf(originalDevice)
 m.rejectSet=true
 ok("clean false with absent own profile releases without clear",!p.setPreferredMixerProfile(9,spec)&&m.clears==0)
 val cleanFalseLease=usb();ok("clean false permits new owner",cleanFalseLease!=null);registry.releaseIfOwned(cleanFalseLease!!)
 m.rejectForeign=true;ok("clean false with foreign DEFAULT never clears it",!p.setPreferredMixerProfile(9,spec)&&m.current?.mixerBehavior==0&&m.clears==0)
 val foreignLease=usb();ok("foreign readback is not our cleanup obligation",foreignLease!=null);registry.releaseIfOwned(foreignLease!!);m.current=null;m.rejectForeign=false
 m.rejectInstalls=true;ok("false that installed our profile retains lease",!p.setPreferredMixerProfile(9,spec)&&usb()==null);ok("our installed profile can be cleared",p.clearPreferredMixerProfile(9));m.rejectInstalls=false
 m.readFailsAfterReject=true;ok("failed readback retains lease",!p.setPreferredMixerProfile(9,spec)&&usb()==null)
 m.throwRead=false;m.readFailsAfterReject=false;ok("later verified readback clears uncertain state",p.clearPreferredMixerProfile(9));m.rejectSet=false
 val bridge=Wave2Tier2MixerRuntimeBridge(p)
 ok("missing hardware safety denies HAL mutation",bridge.negotiate(34,9,true,false,true,false,96000,listOf(21),12,false).confirmedProfile==null&&m.current==null)
 fun negotiate()=bridge.negotiate(34,9,true,false,true,false,96000,listOf(21),12,true)
 ok("bridge negotiates through actual port",negotiate().state==Tier2BridgeState.ACTIVE_HAL_PREFERENCE_CONFIRMED)
 ok("HAL excludes USBFS",usb()==null)
 val old=m.listener!!;old.changed(AudioAttributes(1),m.devices[0],null)
 ok("stale callback re-reads actual profile",bridge.currentSnapshot().confirmedProfile==spec)
 m.clearOk=false;bridge.close();ok("failed clear retains lease",usb()==null&&bridge.currentSnapshot().cleanupPendingDeviceIds==setOf(9))
 m.clearOk=true;m.clearLeavesProfile=true;bridge.close();ok("clear true but readback nonnull retains lease",usb()==null)
 m.clearLeavesProfile=false;bridge.close();ok("verified cleanup",bridge.currentSnapshot().cleanupPendingDeviceIds.isEmpty())
 val after=usb();ok("USBFS permitted after verified cleanup",after!=null);registry.releaseIfOwned(after!!)
 m.throwSet=true;ok("partially throwing write rolls back",negotiate().confirmedProfile==null&&m.current==null);m.throwSet=false
 ok("renegotiate",negotiate().confirmedProfile==spec)
 val dev=m.devices[0];m.devices=emptyArray();bridge.onUsbDetached(9)
 ok("missing device not clear",bridge.currentSnapshot().cleanupPendingDeviceIds==setOf(9)&&usb()==null)
 m.devices=arrayOf(AudioDeviceInfo(9,11,"usb:new"));bridge.close();ok("different address cannot clear old lease",usb()==null)
 m.devices=arrayOf(dev);bridge.close();ok("original identity cleanup",bridge.currentSnapshot().cleanupPendingDeviceIds.isEmpty())
 ok("new negotiation after close",negotiate().confirmedProfile==spec)
 old.changed(AudioAttributes(1),dev,null);ok("old listener ignored",bridge.currentSnapshot().confirmedProfile==spec)
 bridge.close()
 val runtime=Wave2Tier2OwnerRuntime(bridge)
 val ctx=Wave2Tier2OwnerRuntime.Context(1,"service",2,3,9,"usb:a")
 var live:Wave2Tier2OwnerRuntime.Context?=ctx
 var stopped=true
 val req=Wave2Tier2OwnerRuntime.Request(ctx,34,spec,true,true,true,true,true)
 fun prepare(r:Wave2Tier2OwnerRuntime.Request=req)=runtime.prepare(r,{live},{stopped})
 ok("no consent never installs",!prepare(req.copy(explicitUserConsent=false))&&m.current==null)
 ok("no verified hardware volume never installs",!prepare(req.copy(hardwareVolumeVerified=false))&&m.current==null)
 ok("API36 unverified multiroute rejected",!prepare(req.copy(sdkInt=36)))
 ok("running renderer rejected",!prepare(req.copy(rendererStopped=false)))
 ok("indexed profile rejected",!prepare(req.copy(profile=spec.copy(channelIndexMask=3))))
 val standard=registry.tryAcquire("default",UsbAudioOutputTier.TIER_3A_ANDROID_DEFAULT)!!
 m.current=AudioMixerAttributes(AudioFormat(48000,21,12),0);val prior=m.current;val clears=m.clears
 ok("DEFAULT ownership blocks owner preparation",!prepare())
 ok("denied acquire never clears or quarantines foreign DEFAULT",m.current===prior&&m.clears==clears&&runtime.snapshot().cleanupPendingDeviceIds.isEmpty())
 m.current=null;registry.releaseIfOwned(standard)
 ok("cancel during DEFAULT retirement prevents HAL write",run {
     val writes=m.sets
     !runtime.prepare(req,{live},{stopped},beforeNegotiate={runtime.invalidateExclusiveForFocusLoss();true})&&m.sets==writes
 })
 m.duringSet={runtime.invalidateExclusiveForFocusLoss()}
 ok("focus loss during HAL set cannot commit old preparation",!prepare()&&m.current==null)
 m.duringSet={runtime.invalidateExclusiveForDevice(9)}
 ok("target device revoke during HAL set cannot commit",!prepare()&&m.current==null)
 m.duringSet={check(!runtime.invalidateExclusiveForDevice(8))}
 ok("unrelated device revoke does not cancel preparation",prepare());runtime.revoke();m.duringSet=null
 ok("missing HAL callback still revokes on worker readback",prepare());m.current=null;runtime.reconcile(ctx)
 ok("readback loss clears admission",!runtime.admissionCurrent(ctx)&&runtime.snapshot().confirmedProfile==null)
 ok("owner stopped and explicitly authorized: HAL negotiation",prepare()&&runtime.snapshot().confirmedProfile==spec)
 ok("duplicate preparation rejected",!prepare())
 live=ctx.copy(ownerRevision=2);runtime.reconcile(live)
 ok("owner revision change clears HAL and frees lease",m.current==null&&runtime.snapshot().cleanupPendingDeviceIds.isEmpty())
 live=ctx;ok("new explicit prepare",prepare());m.clearOk=false;runtime.revoke();ok("owner revoke quarantine",usb()==null)
 m.clearOk=true;runtime.reconcile(null);ok("owner cleanup retry",runtime.snapshot().cleanupPendingDeviceIds.isEmpty())
 ok("explicit prepare after cleanup",prepare());runtime.onOutputFailure(9,96000)
 ok("output error preserves rate exclusion",bridge.isRateExcludedInTier2(9,96000)&&m.current==null)
 ok("excluded rate cannot retry",!prepare());bridge.close()
 ok("new owner after detach reset",prepare());m.current=AudioMixerAttributes(AudioFormat(48000,21,12),1);runtime.revoke()
 ok("foreign exact-profile difference never cleared",m.current!=null&&usb()==null)
 m.current=null;runtime.reconcile(null)
 ok("verified absence releases quarantine",runtime.snapshot().cleanupPendingDeviceIds.isEmpty())
 // Single renderer admission, generation-scoped and revoked before worker cleanup.
 bridge.close();live=ctx
 val work=mutableListOf<()->Unit>()
 fun guard(g:Long)=runtime.captureRendererGuard(g,{live==it},{work.add(it)})!!
 ok("ordinary output does not acquire a Tier2 guard",runtime.captureRendererGuard(1,{true},{it()})==null)
 ok("renderer admission preparation",prepare())
 val g=guard(2)
 ok("unverified format cannot write",!g.isCurrent())
 ok("exact initialized native profile",g.acceptFormat(true,96000,21,12,0)&&g.isCurrent())
 ok("actual playback route exact identity",g.acceptPlaybackRoute(9,"usb:a",true))
 val duplicate=guard(3)
 ok("duplicate renderer denied without revoking current",!duplicate.acceptFormat(true,96000,21,12,0)&&g.isCurrent())
 live=ctx.copy(mediaEpoch=99)
 ok("owner/occurrence change fences PCM before cleanup",!g.isCurrent())
 g.fail();ok("failed output revokes synchronously and schedules cleanup",!g.isCurrent()&&work.size==1&&m.current!=null)
 ok("new preparation blocked during cleanup",!prepare())
 work.removeAt(0).invoke();ok("lost owner retains HAL until release",m.current!=null&&usb()==null)
 ok("revoked snapshot hides HAL evidence",runtime.snapshot().confirmedProfile==null&&runtime.snapshot().cleanupPendingDeviceIds==setOf(9))
 runtime.reconcile(null);ok("reconciliation cannot clear live renderer",m.current!=null)
 g.release();work.removeAt(0).invoke();ok("release clears HAL without excluding healthy rate",m.current==null&&!bridge.isRateExcludedInTier2(9,96000))
 bridge.close();live=ctx;ok("prepare after fresh device session",prepare())
 val mismatch=guard(4);ok("mismatched encoding refused",!mismatch.acceptFormat(true,96000,2,12,0)&&work.size==1)
 work.removeAt(0).invoke();ok("mismatch retains lease before release",m.current!=null);mismatch.release();work.removeAt(0).invoke();ok("format mismatch excludes failed rate",bridge.isRateExcludedInTier2(9,96000));bridge.close();ok("prepare after mismatch cleanup",prepare())
 val r=guard(5);ok("release verified renderer",r.acceptFormat(true,96000,21,12,0));r.release()
 ok("release blocks successor until cleanup",!guard(6).isCurrent()&&work.size==1)
 runtime.revoke();ok("explicit owner can prepare again after verified cleanup",prepare())
 work.removeAt(0).invoke();ok("late release cannot clear newer admission",m.current!=null)
 runtime.revoke()
 ok("prepare for explicit owner revoke",prepare())
 val x=guard(7);ok("owner revoke renderer prepared",x.acceptFormat(true,96000,21,12,0))
 runtime.revoke();ok("owner revoke fences but never clears live renderer",!x.isCurrent()&&m.current!=null&&usb()==null)
 ok("replacement denied during quarantine",!prepare())
 x.release();drainWork@ while(work.isNotEmpty())work.removeAt(0).invoke()
 ok("release after external revoke clears lease",m.current==null&&runtime.snapshot().cleanupPendingDeviceIds.isEmpty())
 ok("idle invalidation can recover on reconcile",run{runtime.invalidateRendererAdmission();runtime.reconcile(ctx);prepare()})
 val y=runtime.captureRendererGuard(8,{true},{error("executor rejected")})!!
 ok("executor reject test admission",y.acceptFormat(true,96000,21,12,0))
 y.fail();ok("executor rejection cannot permit output",!y.isCurrent()&&m.current!=null)
 y.release();runtime.reconcile(ctx);ok("owner reconcile retries cleanup after executor rejection",m.current==null)
 bridge.close();ok("new route guard",prepare());val wrong=guard(9)
 ok("actual route identity mismatch revokes guard",wrong.acceptFormat(true,96000,21,12,0)&&!wrong.acceptPlaybackRoute(9,"usb:other",true)&&!wrong.isCurrent())
 wrong.release();while(work.isNotEmpty())work.removeAt(0).invoke()
 println("R27.16 HAL port + bridge + shared registry $count/$count PASS (stubs)")
}
