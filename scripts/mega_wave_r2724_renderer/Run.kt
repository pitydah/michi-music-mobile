package org.michimusic.player.wave2
import android.content.Context
import android.media.*
import androidx.media3.exoplayer.audio.*
import androidx.media3.common.PlaybackParameters
import java.nio.ByteBuffer
import java.util.concurrent.Executor
fun main(){
 var n=0;fun ok(v:Boolean,label:String){check(v){label};n++;println("PASS $label")}
 val m=AudioManager();val reg=ProcessUsbReclamationRegistry();val bridge=Wave2Tier2MixerRuntimeBridge(AndroidTier2PlatformMixerPort(m,Executor{it.run()},reg));val runtime=Wave2Tier2OwnerRuntime(bridge)
 val ctx=Wave2Tier2OwnerRuntime.Context(1,"s",2,3,9,"usb:a");var live=true
 val request=Wave2Tier2OwnerRuntime.Request(ctx,34,Tier2MixerProfileSpec(96000,21,12,true),true,true,true,true,true)
 val work=mutableListOf<()->Unit>();fun drain(){while(work.isNotEmpty())work.removeAt(0)()}
 val platform=AudioTrackAudioOutputProvider();val provider=Wave2SwitchingAudioOutputProvider(Context(),null,null,platform,captureTier2Guard={runtime.captureRendererGuard(it,{live},{work.add(it)})});val cfg=AudioOutputProvider.OutputConfig()
 fun newOutput()=provider.getAudioOutput(cfg)
 fun prepare(){bridge.close();live=true;platform.output=AudioTrackAudioOutput(AudioTrack());check(runtime.prepare(request,{ctx},{true}))}
 // Native integer compatibility policy shared by UI, controller and precision sink.
 for(rate in listOf(8000,44100,48000,192000,384000)) for(enc in listOf(2,21,22)) for(ch in listOf(1,2)) {
   val p=Tier2MixerProfileSpec(rate,enc,Wave2Tier2PcmContract.channelMask(ch),true)
   ok(Wave2Tier2PcmContract.sourceMatches("audio/raw",enc,rate,ch,p,true),"precision exact $rate/$enc/$ch")
   ok(Wave2Tier2PcmContract.sourceMatches("audio/raw",enc,rate,ch,p,false)==(enc==2),"stock PCM16 only")
   ok(!Wave2Tier2PcmContract.sourceMatches("audio/flac",enc,rate,ch,p,true),"encoded source not native proof")
   ok(!Wave2Tier2PcmContract.sourceMatches("audio/raw",enc,rate,ch,p.copy(sampleRateHz=rate+1),true),"rate mismatch")
   ok(!Wave2Tier2PcmContract.sourceMatches("audio/raw",enc,rate,ch,p.copy(channelIndexMask=3),true),"index mask denied")
   ok(Wave2Tier2PcmContract.nativePipeline(enc,rate,ch,null)&&Wave2Tier2PcmContract.nativePipeline(enc,rate,ch,IntArray(ch){it}),"identity channels")
   ok(!Wave2Tier2PcmContract.nativePipeline(enc,rate,ch,intArrayOf(1,0)),"nonidentity channels rejected")
 }
 for(enc in listOf(-1,3,4,0x10000000,0x50000000,0x60000000)) ok(!Wave2Tier2PcmContract.nativePipeline(enc,96000,2,null),"non-native encoding denied")
 ok(!Wave2Tier2PcmContract.nativePipeline(22,48000,6,null),"multichannel denied")
 ok(!Wave2Tier2PcmContract.nativePipeline(2,384001,2,null),"outside rate bound")
 ok(!provider.tier2NativePcmRequired(),"ordinary sink contract unchanged")
 val restricted=Wave2SwitchingAudioOutputProvider(Context(),null,null,AudioTrackAudioOutputProvider(),requiresTier2Admission={error("gate read")})
 ok(restricted.tier2NativePcmRequired(),"failed gate read remains restrictive")
 val normal=newOutput();normal.play();normal.write(ByteBuffer.allocate(4),1,0);normal.release();ok(platform.output.plays==1&&platform.output.writes==1,"ordinary Android unchanged")
 for(bad in listOf(AudioOutputProvider.OutputConfig(sampleRate=48000),AudioOutputProvider.OutputConfig(encoding=2),AudioOutputProvider.OutputConfig(channelMask=4),AudioOutputProvider.OutputConfig(isOffload=true),AudioOutputProvider.OutputConfig(isTunneling=true),AudioOutputProvider.OutputConfig(usePlaybackParameters=true))) {
   prepare();val count=platform.attempts
   ok(runCatching{provider.getAudioOutput(bad)}.exceptionOrNull() is AudioOutputProvider.InitializationException && platform.attempts==count,"mismatched config rejected before native constructor")
   drain();ok(m.current==null,"no native allocation permits exact HAL cleanup")
 }
 prepare();val guarded=newOutput();guarded.play();ok(guarded.write(ByteBuffer.allocate(4),1,0),"exact Tier2 track plays and writes")
 val before=platform.attempts;ok(runCatching{newOutput()}.exceptionOrNull() is AudioOutputProvider.InitializationException&&platform.attempts==before,"second output blocked before platform creation")
 live=false;val b=ByteBuffer.allocate(4);ok(runCatching{guarded.write(b,1,0)}.isFailure&&b.position()==0,"revoked owner does not pass PCM")
 ok(platform.output.pauses==1&&platform.output.flushes==1,"revocation attempts pause and flush before cleanup");ok(m.current!=null&&work.size==1,"revocation defers HAL to owner worker");drain();ok(m.current!=null,"worker cannot clear HAL before native release")
 guarded.release();drain();ok(m.current==null,"release then worker cleans HAL");prepare();platform.output=AudioTrackAudioOutput(AudioTrack(48000));ok(runCatching{newOutput()}.exceptionOrNull() is AudioOutputProvider.InitializationException&&platform.output.releases==1&&platform.output.plays==0,"wrong native sample rate closes before play");drain()
 prepare();val w=newOutput();platform.output.throwWrite=true;ok(runCatching{w.write(ByteBuffer.allocate(4),1,0)}.isFailure&&work.size==1,"write failure schedules rate exclusion");drain();ok(m.current!=null,"write error keeps HAL until release");w.release();drain();ok(bridge.isRateExcludedInTier2(9,96000),"write error excludes only Tier2 rate")
 prepare();val race=newOutput();platform.output.onWrite={live=false};ok(runCatching{race.write(ByteBuffer.allocate(4),1,0)}.isFailure&&work.size==1,"handoff during write detected");drain();race.release();drain()
 for (route in listOf(null,AudioDeviceInfo(9,11,"usb:wrong"),AudioDeviceInfo(9,2,"usb:a"))) {
   prepare();platform.output.audioTrack.routedDevice=route
   val rejected=newOutput();rejected.play();val pcm=ByteBuffer.allocate(4)
   ok(runCatching{rejected.write(pcm,1,0)}.isFailure&&pcm.position()==0&&platform.output.pauses==1&&platform.output.flushes==1,
      "post-play route missing, different identity or non-USB stops further PCM")
   rejected.release();drain();ok(m.current==null,"rejected route releases HAL only after native receipt")
 }
 prepare();val r=newOutput();r.release();ok(work.size==1&&runCatching{newOutput()}.isFailure,"release blocks replacement until cleanup");drain();ok(m.current==null,"release clears preference")
 prepare();val delayed=newOutput();platform.output.deferRelease=true
 delayed.release();drain();ok(m.current!=null,"async release return is NOT native receipt")
 ok(runCatching{delayed.write(ByteBuffer.allocate(4),1,0)}.isFailure,"pending release cannot write")
 ok(runCatching{newOutput()}.isFailure,"pending release cannot create successor")
 platform.output.finishRelease();drain();ok(m.current==null,"async callback plus native uninitialized permits cleanup")
 val releases=platform.output.releases;delayed.release();platform.output.finishRelease();drain();ok(platform.output.releases==releases,"release and duplicate callbacks idempotent")
 prepare();val stale=newOutput();runtime.revoke();ok(m.current!=null,"explicit owner revoke cannot release HAL")
 stale.release();drain();ok(m.current==null,"stale delegate release allows cleanup")
 prepare();val uncertain=newOutput();platform.output.releaseLeavesInitialized=true;uncertain.release();drain()
 ok(m.current!=null&&runtime.snapshot().confirmedProfile==null,"finally callback with initialized native track quarantines")
 ok(runCatching{newOutput()}.isFailure,"failed async native release blocks replacement")
 platform.output.releaseLeavesInitialized=false;platform.output.finishRelease();drain();ok(m.current==null,"only later valid native evidence permits cleanup")
 prepare();val badRelease=newOutput();platform.output.throwRelease=true
 ok(runCatching{badRelease.release()}.isFailure,"native release exception propagated");drain()
 ok(m.current!=null&&runtime.snapshot().confirmedProfile==null,"release exception quarantines ownership")
 val count=platform.output.releases;badRelease.release();ok(platform.output.releases==count,"unknown release is not retried")
 platform.output.throwRelease=false;platform.output.finishRelease();drain();ok(m.current==null,"native receipt independently clears quarantine")
 ok(!runtime.invalidateExclusiveForFocusLoss(),"focus on idle runtime does not block Android")
 prepare();val focus=newOutput();ok(runtime.invalidateExclusiveForFocusLoss(),"focus revokes armed admission immediately")
 ok(runCatching{focus.write(ByteBuffer.allocate(4),1,0)}.isFailure,"no PCM after focus revocation")
 focus.release();drain();ok(m.current==null,"focus release cleanup")
 prepare();val startRace=newOutput();platform.output.onPlay={live=false}
 startRace.play();ok(platform.output.pauses==1&&runCatching{startRace.write(ByteBuffer.allocate(4),1,0)}.exceptionOrNull() is AudioOutput.WriteException,"handoff inside play blocks renderer")
 startRace.release();drain()
 fun rejectedControl(label:String,change:(AudioOutput)->Unit){
    prepare();val o=newOutput();change(o)
    ok(platform.output.modifications==0&&runCatching{o.write(ByteBuffer.allocate(4),1,0)}.exceptionOrNull() is AudioOutput.WriteException,"$label rejected before delegate")
    o.release();drain();ok(m.current==null,"$label cleanup after release")
 }
 rejectedControl("nonunity volume"){it.setVolume(.5f)}
 rejectedControl("speed"){it.setPlaybackParameters(PlaybackParameters(1.2f,1f))}
 rejectedControl("aux effect"){it.attachAuxEffect(1)}
 rejectedControl("aux send"){it.setAuxEffectSendLevel(.5f)}
 rejectedControl("offload trim"){it.setOffloadDelayPadding(1,0)}
 prepare();val unity=newOutput();unity.setVolume(1f);unity.setPlaybackParameters(PlaybackParameters.DEFAULT)
 ok(platform.output.modifications==2,"unity controls preserved");unity.release();drain()
 prepare();platform.throwCreate=true;ok(runCatching{newOutput()}.exceptionOrNull() is AudioOutputProvider.InitializationException&&work.size==1,"platform initialization exception revokes admission");platform.throwCreate=false;drain()
 ok(m.current!=null&&runtime.snapshot().confirmedProfile==null,"unknown constructor outcome quarantined")
 runtime.revoke();ok(m.current!=null&&runCatching{newOutput()}.isFailure,"no fabricated cleanup after failed constructor")
 // A manual clear is scoped to a DAC and revokes before asynchronous cleanup.
 val m2=AudioManager();val bridge2=Wave2Tier2MixerRuntimeBridge(AndroidTier2PlatformMixerPort(m2,Executor{it.run()},ProcessUsbReclamationRegistry()));val rt2=Wave2Tier2OwnerRuntime(bridge2)
 check(rt2.prepare(request,{ctx},{true}));ok(!rt2.invalidateExclusiveForDevice(10),"other DAC clear leaves admission intact")
 val g2=rt2.captureRendererGuard(777,{true},{it()})!!;ok(g2.canInitialize(),"matching renderer still admitted")
 ok(rt2.invalidateExclusiveForDevice(9)&&!g2.canInitialize(),"matching manual clear immediately revokes renderer")
 // Separate renderer instances: selection is pinned, revocation is never a fallback.
 var usbAllowed=true
 val fc=AudioOutputProvider.FormatConfig()
 fun pair():Triple<Wave2SwitchingAudioOutputProvider,AudioTrackAudioOutputProvider,AudioTrackAudioOutputProvider>{
   val android=AudioTrackAudioOutputProvider();val usb=AudioTrackAudioOutputProvider()
   return Triple(Wave2SwitchingAudioOutputProvider(Context(),null,null,android,usb,{usbAllowed}),android,usb)
 }
 run { val (p,a,u)=pair();p.getFormatSupport(fc);usbAllowed=false
   ok(runCatching{p.getOutputConfig(fc)}.isFailure&&a.attempts==0&&u.attempts==0,"USB support negotiation revocation never falls back") }
 usbAllowed=true
 run { val (p,a,u)=pair();val c=p.getOutputConfig(fc);usbAllowed=false
   ok(runCatching{p.getAudioOutput(c)}.isFailure&&a.attempts==0&&u.attempts==0,"USB config revocation never creates Android") }
 usbAllowed=true
 run { val (p,a,u)=pair();val c=p.getOutputConfig(fc);val o=p.getAudioOutput(c)
   ok(u.attempts==1&&a.attempts==0,"USB exact config dispatched to USB consumer")
   ok(runCatching{p.getAudioOutput(c)}.isFailure,"USB duplicate creation rejected")
   u.output.onWrite={usbAllowed=false};ok(runCatching{o.write(ByteBuffer.allocate(4),1,0)}.isFailure&&u.output.releases==1,"USB mid-write revocation releases once")
   p.release();ok(u.output.releases==1&&a.attempts==0,"USB teardown idempotent without fallback") }
 usbAllowed=false
 run { val (p,a,u)=pair();val c=p.getOutputConfig(fc);usbAllowed=true
   ok(runCatching{p.getAudioOutput(c)}.isFailure&&a.attempts==0&&u.attempts==0,"Android negotiation cannot become USB") }
 usbAllowed=true
 run { val (p,a,u)=pair();p.getOutputConfig(fc)
   ok(runCatching{p.getAudioOutput(AudioOutputProvider.OutputConfig())}.isFailure&&a.attempts==0&&u.attempts==0,"foreign USB config rejected") }
 // Android negotiation and live native output must also be fenced, not just USB.
 usbAllowed=false
 run { val (p,a,u)=pair();a.onSupport={usbAllowed=true}
   ok(p.getFormatSupport(fc)===AudioOutputProvider.FormatSupport.UNSUPPORTED,"Android support cannot survive USB authority change") }
 usbAllowed=false
 run { val (p,a,u)=pair();a.onConfig={usbAllowed=true}
   ok(runCatching{p.getOutputConfig(fc)}.isFailure&&a.attempts==0&&u.attempts==0,"Android config rejects race") }
 usbAllowed=false
 run { val (p,a,u)=pair();val c=p.getOutputConfig(fc);a.onCreate={usbAllowed=true}
   ok(runCatching{p.getAudioOutput(c)}.isFailure&&a.output.releases==1&&u.attempts==0,"Android constructor race releases native output") }
 usbAllowed=false
 run { val (p,a,u)=pair();val o=p.getAudioOutput(p.getOutputConfig(fc));usbAllowed=true
   val b=ByteBuffer.allocate(4);o.play()
   ok(a.output.plays==0&&runCatching{o.write(b,1,0)}.isFailure&&b.position()==0,"Android live revocation blocks PCM before delegate")
   o.release() }
 usbAllowed=false
 run { val (p,a,u)=pair();val o=p.getAudioOutput(p.getOutputConfig(fc));a.output.onWrite={usbAllowed=true}
   ok(runCatching{o.write(ByteBuffer.allocate(4),1,0)}.isFailure&&a.output.writes==1&&a.output.pauses==1&&a.output.flushes==1,"Android mid-write race reports failure and stops")
   o.release() }
 usbAllowed=false
 run {val a=AudioTrackAudioOutputProvider();var requireTier2=false
   val p=Wave2SwitchingAudioOutputProvider(Context(),null,null,a,requiresTier2Admission={requireTier2})
   val o=p.getAudioOutput(cfg);requireTier2=true;val b=ByteBuffer.allocate(4)
   ok(runCatching{o.write(b,1,0)}.isFailure&&b.position()==0&&a.output.writes==0,"ordinary output cannot write under new Tier2 requirement")
   requireTier2=false
   ok(runCatching{o.write(b,1,0)}.isFailure&&b.position()==0&&a.output.writes==0,"faulted ordinary output cannot revive after gate clears")
   ok(a.output.pauses==1&&a.output.flushes==1,"terminal failure stops delegate only once")
   o.release()}
 usbAllowed=false
 // A renderer stop is not enough: an ordinary AudioTrack must release natively.
 run {
   val a=AudioTrackAudioOutputProvider();val p=Wave2SwitchingAudioOutputProvider(Context(),null,null,a)
   val o=p.getAudioOutput(cfg);a.output.deferRelease=true;o.release()
   ok(p.freezeStoppedAndroidOutput()==null,"ordinary pending release prevents exclusive transition")
   a.output.finishRelease();val t=p.freezeStoppedAndroidOutput()!!
   ok(p.stoppedReservationCurrent(t),"exact native release opens stopped reservation")
   val attempts=a.attempts
   ok(runCatching{p.getAudioOutput(cfg)}.isFailure&&a.attempts==attempts,"reservation blocks new Android allocation")
   ok(p.resumeAndroidAllocation(t)&&!p.stoppedReservationCurrent(t),"reservation single use")
   a.output=AudioTrackAudioOutput(AudioTrack());val next=p.getAudioOutput(cfg);next.release()
   ok(p.freezeStoppedAndroidOutput()!=null,"next generation independently retired")
 }
 run {
   val a=AudioTrackAudioOutputProvider();val p=Wave2SwitchingAudioOutputProvider(Context(),null,null,a)
   a.throwCreate=true;ok(runCatching{p.getAudioOutput(cfg)}.isFailure,"unknown constructor failure")
   ok(p.freezeStoppedAndroidOutput()==null,"unknown constructor quarantines ordinary output")
 }
 run {
   var observation=Wave2LabVolumeSafetyObservation(ctx.deviceAddress,1000,true,true,-30.0,-40.0)
   fun entry()=Wave2Tier2LabEntry(request.profile,ctx,Wave2LabVolumeSafetyProbe{observation}).also{check(it.consume())}
   val lab=entry()
   ok(!lab.consume(),"lab consent one shot")
   ok(lab.refreshVolume(2000)&&lab.cachedSafetyCurrent(2000),"fresh independent safe observation")
   ok(!lab.cachedSafetyCurrent(4001)&&!lab.refreshVolume(2000),"stale safety evidence terminally revoked")
   observation=observation.copy(deviceAddress="other")
   ok(!entry().refreshVolume(2000),"wrong DAC evidence rejected")
   observation=observation.copy(deviceAddress=ctx.deviceAddress,observedVolumeDb=-10.0)
   ok(!entry().refreshVolume(2000),"volume above calibrated safety limit rejected")
   observation=observation.copy(observedVolumeDb=-40.0,singlePhysicalUsbRouteVerifiedByLab=false)
   ok(!entry().refreshVolume(2000),"no single physical route proof")
 }
 run {
   val m3=AudioManager();val b3=Wave2Tier2MixerRuntimeBridge(AndroidTier2PlatformMixerPort(m3,Executor{it.run()},ProcessUsbReclamationRegistry()));val r3=Wave2Tier2OwnerRuntime(b3)
   var safety=true;ok(r3.prepare(request,{ctx},{true},{safety}),"cached physical safety admitted")
   val g=r3.captureRendererGuard(1000,{true},{it()})!!;ok(g.acceptFormat(true,96000,21,12,0),"safety valid at renderer creation")
   safety=false;ok(!g.isCurrent(),"expired safety revokes PCM writes")
   g.fail();g.release();ok(m3.current==null,"cleanup after safety revocation")
 }
 run {
   val pcm=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,0)
   var obs=Wave2LabVolumeSafetyObservation(ctx.deviceAddress,1000,true,true,-30.0,-40.0,"/dev/bus/usb/001/002")
   var clock:Long?=0L
   fun usb(source:Wave2UsbPcmInputContract=pcm)=Wave2UsbLabEntry(ctx,"/dev/bus/usb/001/002",source,1000,Wave2LabVolumeSafetyProbe{obs},{clock})
   val e=usb();ok(e.consume()&&!e.consume(),"USB lab consent one shot")
   ok(e.refreshVolume(1500)&&e.current(1500)&&e.clock(1500)==0L,"exact key and independent safety")
   clock=null;ok(e.clock(1500)==null,"no synthetic playout clock")
   ok(!e.current(4001)&&!e.refreshVolume(1500),"expired USB evidence terminal")
   obs=obs.copy(usbDeviceKey="other");val wrong=usb();ok(wrong.consume()&&!wrong.refreshVolume(1500),"mixer address cannot substitute for USB identity")
   ok(!usb(pcm.copy(encoding=Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE)).consume(),"stock sink refuses native PCM32 USB claim")
   ok(!usb(pcm.copy(processorCount=1)).consume(),"USB lab rejects modifying DSP")

   for (encoding in listOf(Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,
       Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE)) {
       ok(usb(pcm.copy(encoding=encoding)).consume(precision=true),"precision admits native $encoding")
   }
   val packed=pcm.copy(encoding=Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED)
   fun wire(subslot:Int)=Wave2UsbLabEntry(ctx,"/dev/bus/usb/001/002",packed,1000,Wave2LabVolumeSafetyProbe{obs},wireSubslotBytes=subslot)
   val aligned=wire(4);ok(aligned.consume(true)&&aligned.wireSpec.validBits==24&&aligned.wireSpec.subslotBytes==4,"explicit 24-in-32 wire spec")
   ok(!wire(2).consume(true),"cannot truncate packed24")
   ok(aligned.matchesRawSource("audio/raw",21,48000,2,0,0),"packed24 decoder matches declared wire")
   ok(!aligned.matchesRawSource("audio/raw",22,48000,2,0,0),"32-bit decoder cannot be truncated to 24")
   ok(!aligned.matchesRawSource("audio/flac",21,48000,2,0,0),"compressed input is not raw evidence")
   ok(!aligned.matchesRawSource("audio/raw",21,48000,2,1,0),"nonzero trim refused")
   ok(!usb(pcm.copy(encoding=Wave2UsbPcmInputContract.Encoding.FLOAT_32_LE)).consume(true),"no float exclusive")

 }
 run {
   var now=1000L; var observed=1000L; var readHook:()->Unit={}
   val proof=Wave2LabVolumeEvidence(ctx.deviceAddress,null,Wave2LabVolumeSafetyProbe {
       readHook(); Wave2LabVolumeSafetyObservation(ctx.deviceAddress,observed,true,true,-30.0,-40.0)
   })
   ok(proof.refresh{now}&&proof.current(now),"initial physical proof")
   now=2500;observed=2500;ok(proof.refresh{now}&&proof.current(4500),"fresh probe renews live lease")
   now=5000;observed=6000;readHook={now=6000};ok(!proof.refresh{now},"IO completion after previous expiry cannot renew")
   ok(!proof.current(6000)&&!proof.refresh{now},"terminal expiry cannot resurrect")
 }
 run {
   var now=1000L; var observed=1000L; var hook:()->Unit={}
   val proof=Wave2LabVolumeEvidence(ctx.deviceAddress,null,Wave2LabVolumeSafetyProbe {
       hook(); Wave2LabVolumeSafetyObservation(ctx.deviceAddress,observed,true,true,-30.0,-40.0)
   })
   ok(proof.refresh{now},"initial evidence")
   now=1500;observed=999;ok(!proof.refresh{now},"regressing instrument timestamp revoked")
 }
 run {
   var now=1000L; var hook:()->Unit={}
   val proof=Wave2LabVolumeEvidence(ctx.deviceAddress,null,Wave2LabVolumeSafetyProbe {
       hook(); Wave2LabVolumeSafetyObservation(ctx.deviceAddress,now,true,true,-30.0,-40.0)
   })
   ok(proof.refresh{now},"initial race evidence")
   now=1500;hook={proof.revoke()};ok(!proof.refresh{now}&&!proof.current(now),"late worker cannot restore revoked proof")
 }
 run {
   val a=AudioTrackAudioOutputProvider(); var requireTier2=false
   val p=Wave2SwitchingAudioOutputProvider(Context(),null,null,a,requiresTier2Admission={requireTier2})
   val ordinary=p.getAudioOutput(cfg);ordinary.release();requireTier2=true
   val before=a.attempts
   ok(runCatching{p.getAudioOutput(cfg)}.isFailure&&a.attempts==before,"missing Tier2 guard cannot allocate ordinary track")
 }
 run {
   val m3=AudioManager(); val b3=Wave2Tier2MixerRuntimeBridge(AndroidTier2PlatformMixerPort(m3,Executor{it.run()},ProcessUsbReclamationRegistry())); val r3=Wave2Tier2OwnerRuntime(b3)
   var safe=true;ok(r3.prepare(request,{ctx},{true},{safe})&&r3.admissionCurrent(ctx),"owner admission readback")
   ok(!r3.admissionCurrent(ctx.copy(mediaEpoch=99)),"wrong occurrence cannot use admission")
   safe=false;ok(!r3.admissionCurrent(ctx),"expired safety drops admission snapshot")
   r3.revoke();ok(!r3.admissionCurrent(ctx),"cleared HAL cannot claim admission")
 }
 println("TIER2_PROVIDER $n/$n PASS")
}
