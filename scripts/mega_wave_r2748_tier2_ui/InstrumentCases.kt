package org.michimusic.player
import android.os.SystemClock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import org.michimusic.player.wave2.*
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** Host-only ephemeral keys; no trust keys or acoustic calibrations shipped. */
fun instrumentCases() = runBlocking {
    var checks = 0
    fun verify(v: Boolean) { check(v) { "instrument case ${checks + 1}" }; checks++ }
    fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1")); generateKeyPair()
    }
    val key = keyPair(); val wrongKey = keyPair()
    val c = Wave2Tier2OwnerRuntime.Context(1,"instrument",3,4,7,"dac")
    var time = 1000L
    fun sign(challenge: Wave2CalibratedVolumeProbe.Challenge, db: Double = -45.0,
        attenuation: Boolean = true, route: Boolean = true, signer: KeyPair = key): Wave2CalibratedVolumeProbe.Response {
        val r = Wave2CalibratedVolumeProbe.Response(db, attenuation, route, byteArrayOf())
        return r.copy(signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(signer.private); update(Wave2CalibratedVolumeProbe.signedBytes(challenge,r)); sign()
        })
    }
    fun probe(exchange: (Wave2CalibratedVolumeProbe.Challenge)->Wave2CalibratedVolumeProbe.Response?) =
        Wave2CalibratedVolumeProbe(c,key.public,"calibration-host-fixture",-30.0,{time},exchange)
    val valid = probe { sign(it) }
    verify(valid.belongsTo(c)); verify(!valid.belongsTo(c.copy(routeGeneration=5)))
    verify(valid.read()?.matches("dac",time)==true)
    verify(valid.read()?.calibratedSafeLimitDb == -30.0)
    valid.revoke(); verify(valid.read()==null); verify(!valid.belongsTo(c))
    verify(probe { sign(it,signer=wrongKey) }.read()==null)
    verify(probe { sign(it).copy(observedDb=-46.0) }.read()==null)
    verify(probe { sign(it,db=-29.99) }.read()==null)
    verify(probe { sign(it,db=Double.NaN) }.read()==null)
    verify(probe { sign(it,attenuation=false) }.read()==null)
    verify(probe { sign(it,route=false) }.read()==null)
    verify(probe { sign(it.copy(context=it.context.copy(mediaEpoch=100))) }.read()==null)
    verify(probe { sign(it.copy(context=it.context.copy(deviceId=9))) }.read()==null)
    verify(probe { sign(it.copy(calibrationId="other")) }.read()==null)
    verify(probe { sign(it.copy(safeLimitDb=-10.0)) }.read()==null)
    verify(probe { it.nonce.fill(0); sign(it) }.read()==null)
    verify(probe { sign(it).copy(signature=ByteArray(129)) }.read()==null)
    verify(probe { sign(it).copy(signature=ByteArray(12)) }.read()==null)
    verify(probe { null }.read()==null)
    verify(probe { error("transport closed") }.read()==null)
    var previous: Wave2CalibratedVolumeProbe.Response? = null
    val replay = probe { previous ?: sign(it).also { r -> previous=r } }
    verify(replay.read()!=null); verify(replay.read()==null)
    time=1000; verify(probe { time+=1001; sign(it) }.read()==null)
    time=1000; verify(probe { time+=1000; sign(it) }.read()?.observedElapsedMs==1000L)
    time=1000; verify(probe { time--; sign(it) }.read()==null)
    time=-1; verify(probe { error("must not call") }.read()==null); time=1000
    lateinit var revoked: Wave2CalibratedVolumeProbe
    revoked=probe { revoked.revoke(); sign(it) }; verify(revoked.read()==null)
    for (limit in listOf(1.0, Double.NaN, Double.POSITIVE_INFINITY)) verify(runCatching {
        Wave2CalibratedVolumeProbe(c,key.public,"cal",limit,{time}, { sign(it) })
    }.isFailure)
    var sample = Wave2LabVolumeSafetyObservation("dac",1000,true,true,-30.0,-45.0)
    fun evidence() = Wave2LabVolumeEvidence("dac",null,Wave2LabVolumeSafetyProbe{sample})
    val e=evidence(); verify(e.refresh{time}); time=1100
    sample=sample.copy(observedElapsedMs=time,calibratedSafeLimitDb=-20.0)
    verify(!e.refresh{time}); verify(!e.current(time))
    time=1000;sample=sample.copy(observedElapsedMs=time,calibratedSafeLimitDb=-30.0)
    val e2=evidence(); verify(e2.refresh{time}); sample=sample.copy(observedVolumeDb=-46.0)
    verify(!e2.refresh{time});verify(!e2.current(time))
    val e3=evidence();verify(e3.refresh{time});verify(e3.refresh{time});time=1100
    sample=sample.copy(observedElapsedMs=time,calibratedSafeLimitDb=-35.0);verify(e3.refresh{time})
    SystemClock.now=10000
    val player=PlayerController().also { it.consent=c; Wave2ExclusiveLabAccess.bind("instrument",it) }
    verify(!Wave2ExclusiveLabAccess.installTier2UiInstrument("wrong",key.public,"cal",-30.0){sign(it)})
    verify(Wave2ExclusiveLabAccess.installTier2UiInstrument("instrument",key.public,"cal",-30.0){sign(it)})
    val offer=Wave2Tier2UiControls.inspect().offers.single()
    player.consent=c.copy(routeGeneration=5)
    verify(Wave2Tier2UiControls.inspect().offers.isEmpty());verify(!Wave2Tier2UiControls.confirm(offer))
    Wave2ExclusiveLabAccess.unbind("instrument"); verify(offer.probe.read()==null)
    player.consent=c; Wave2ExclusiveLabAccess.bind("instrument",player)
    verify(Wave2ExclusiveLabAccess.installTier2UiInstrument("instrument",key.public,"cal",-30.0){sign(it)})
    val fresh=Wave2Tier2UiControls.inspect().offers.single()
    verify(Wave2Tier2UiControls.confirm(fresh));verify(Wave2Tier2UiControls.status()==Wave2Tier2UiControls.Status.HAL_CONFIRMED)
    Wave2ExclusiveLabAccess.unbind("instrument");verify(fresh.probe.read()==null)
    verify(Wave2Tier2UiControls.status()==Wave2Tier2UiControls.Status.UNAVAILABLE)
    println("TIER2_SIGNED_INSTRUMENT=$checks/$checks PASS (host keys, simulated instrument)")
}

fun usbProductionCases() = runBlocking {
    var n=0
    fun verify(v:Boolean) { check(v) { "USB production admission case ${n+1}" }; n++ }
    val key=KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }
    fun sign(c:Wave2CalibratedVolumeProbe.Challenge):Wave2CalibratedVolumeProbe.Response {
        val r=Wave2CalibratedVolumeProbe.Response(-45.0,true,true,byteArrayOf())
        return r.copy(signature=Signature.getInstance("SHA256withECDSA").run {
            initSign(key.private); update(Wave2CalibratedVolumeProbe.signedBytes(c,r)); sign()
        })
    }
    // Exercise the real production replacement policy even though release is NO-GO.
    val ctx=Wave2Tier2OwnerRuntime.Context(1,"replacement",3,4,7,"dac")
    val pcm=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,0)
    val otherPcm=pcm.copy(sampleRateHz=96000,encoding=Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED)
    fun admission(c:Wave2Tier2OwnerRuntime.Context=ctx, source:Wave2UsbPcmInputContract=pcm,
        key:String="usb:exact", hash:String="a".repeat(64), slot:Int=2, interval:Int=1000,
        vendor:Int=1, product:Int=2, id:Int=3, cadence:Wave2UsbExclusiveProfilePolicy.Cadence=Wave2UsbExclusiveProfilePolicy.Cadence.EXPLICIT) =
        Wave2UsbRegisterAdmission(c,source,key,hash,slot,interval,vendor,product,id,cadence)
    val prior=admission();prior.revoke()
    verify(admission().canReplace(prior,false));verify(!prior.canReplace(prior,false))
    val different=admission(source=otherPcm,slot=4,interval=125,cadence=Wave2UsbExclusiveProfilePolicy.Cadence.SYNCHRONOUS)
    verify(different.canReplace(prior,true));verify(!different.canReplace(prior,false))
    for (candidate in listOf(admission(c=ctx.copy(ownerRevision=2)),admission(c=ctx.copy(serviceSessionId="other")),
        admission(c=ctx.copy(routeGeneration=5)),admission(c=ctx.copy(deviceId=8)),admission(c=ctx.copy(deviceAddress="other")),
        admission(key="other"),admission(hash="b".repeat(64)),admission(vendor=4),admission(product=4),admission(id=4))) {
        verify(!candidate.canReplace(prior,true));verify(!candidate.canReplace(prior,false))
    }
    val implicit=admission(cadence=Wave2UsbExclusiveProfilePolicy.Cadence.IMPLICIT)
    verify(!implicit.canReplace(prior,true));verify(!admission().canReplace(implicit,true))
    verify(admission(cadence=Wave2UsbExclusiveProfilePolicy.Cadence.IMPLICIT).canReplace(implicit,false))
    verify(admission(c=ctx.copy(mediaEpoch=8)).canReplace(prior,true))
    val revokedCandidate=admission();revokedCandidate.revoke();verify(!revokedCandidate.canReplace(prior,true))
    val u=Wave2UsbExclusiveUiControls
    fun player(session:String)=PlayerController().also { it.consent=it.consent.copy(serviceSessionId=session);Wave2ExclusiveLabAccess.bind(session,it) }
    fun install(session:String, exchange:(Wave2CalibratedVolumeProbe.Challenge)->Wave2CalibratedVolumeProbe.Response? = ::sign) =
        Wave2ExclusiveLabAccess.installUsbUiInstrument(session,"usb:exact",1000,4,key.public,"cal",-30.0,-35.0,exchange)
    BuildConfig.DEBUG=false
    val release=player("release")
    verify(!install("release"));verify(u.inspect().offer==null);verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.DISTRIBUTION_BLOCKED);verify(release.preparations==0)
    BuildConfig.DEBUG=true;BuildConfig.WAVE2_EXCLUSIVE_LAB=false
    verify(u.inspect().offer==null);verify(!install("release"));BuildConfig.WAVE2_EXCLUSIVE_LAB=true
    val a=player("a");verify(u.inspect().offer==null);verify(!install("wrong"))
    verify(!Wave2ExclusiveLabAccess.installUsbUiInstrument("a","usb:exact",1000,4,key.public,"cal",-30.0,1.0,::sign))
    verify(!Wave2ExclusiveLabAccess.installUsbUiInstrument("a","usb:exact",1000,4,key.public,"cal",-30.0,Double.NaN,::sign))
    verify(install("a"));verify(!install("a"))
    val old=u.inspect().offer!!;verify(old.validBits==24 && old.wireBits==32 && old.ceilingDb==-35.0)
    val probe=requireNotNull(old.provision.probe);verify(probe.belongsToUsb(old.consent,"usb:exact"));verify(!probe.belongsToUsb(old.consent,"usb:wrong"))
    verify(probe.read()?.matches("dac",SystemClock.now,"usb:exact")==true)
    verify(probe.read()?.matches("dac",SystemClock.now,"usb:wrong")==false)
    val bad=Wave2CalibratedVolumeProbe(old.consent,key.public,"cal",-30.0,{SystemClock.now}, { sign(it.copy(usbDeviceKey="usb:wrong")) },"usb:exact")
    verify(bad.read()==null)
    val v1=Wave2CalibratedVolumeProbe(old.consent,key.public,"cal",-30.0,{SystemClock.now}, { sign(it.copy(usbDeviceKey=null)) },"usb:exact")
    verify(v1.read()==null)
    SystemClock.now+=30_001;verify(!u.confirm(old));verify(a.preparations==0)
    val changed=u.inspect().offer!!;a.usbSource=a.usbSource.copy(sampleRateHz=96000)
    verify(!u.confirm(changed));verify(a.preparations==0)
    fun selection(signature: String) = requireNotNull(Wave2UsbCompressedSelection.observed(signature,signature,24,
        a.usbSource.sampleRateHz,2,a.usbSource.sampleRateHz,2,21,64,SystemClock.now,SystemClock.now))
    a.compressedSelection=selection("a".repeat(64))
    val staleCompressed=u.inspect().offer!!
    verify(staleCompressed.compressedSelection===a.compressedSelection)
    a.compressedSelection=selection("b".repeat(64)) // same PCM, different source configuration
    verify(!u.confirm(staleCompressed));verify(a.preparations==0)
    val fresh=u.inspect().offer!!;verify(u.confirm(fresh));verify(a.preparations==1)
    verify(a.usbEntry?.compressedSelection===fresh.compressedSelection)
    verify(a.usbEntry?.startupAttenuationCeilingDb==-35.0);verify(a.usbEntry?.allowImplicitFeedbackCapture==false)
    verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.PREPARED);verify(!u.confirm(fresh))
    u.revoke(old);verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.PREPARED)
    verify(!u.recoverAndroid(fresh)) // still live
    val e=a.usbEntry!!
    e.observeTransport(288,288,288,0,1000L,SystemClock.now,"EXPLICIT")
    verify(u.snapshot().transport?.completedFrames==48L)
    verify(u.snapshot().transport?.wireBits==32 && u.snapshot().transport?.provesPhysicalDacPlayout==false)
    e.observeTransport(288,288,282,1,999L,SystemClock.now,"EXPLICIT")
    verify(u.snapshot().transport?.completedFrames==48L) // no regression
    e.observeTransport(288,300,300,0,2000L,SystemClock.now,"EXPLICIT")
    verify(u.snapshot().transport?.submittedFrames==48L) // impossible receipt ignored
    SystemClock.now+=1501;verify(u.snapshot().transport==null) // freshness, not same as volume expiry
    e.observeTransport(288,288,288,0,1000L,SystemClock.now,"EXPLICIT")
    verify(u.snapshot().transport!=null)
    u.revoke(fresh);verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.REVOKED);verify(a.cancellations==1)
    verify(u.snapshot().transport==null);verify(!u.recoverAndroid(old))
    a.recoveryAccepted=false;verify(!u.recoverAndroid(fresh));verify(a.recoveries==0)
    a.recoveryAccepted=true;verify(u.recoverAndroid(fresh));verify(a.recoveries==1)
    verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.IDLE)
    verify(!u.recoverAndroid(fresh));verify(u.inspect().offer==null) // retired provision
    val b=player("b");verify(!u.confirm(fresh));verify(install("b"));verify(!probe.belongsToUsb(old.consent,"usb:exact"))
    val gate=kotlinx.coroutines.CompletableDeferred<Unit>();val started=kotlinx.coroutines.CompletableDeferred<Unit>()
    b.beforePrepare={started.complete(Unit);gate.await()}
    val pending=u.inspect().offer!!
    val job=async { u.confirm(pending, true) }
    started.await();verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.PREPARING);verify(b.usbEntry?.allowImplicitFeedbackCapture==true)
    u.revoke(pending);gate.complete(Unit);verify(!job.await());verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.REVOKED)
    Wave2ExclusiveLabAccess.unbind("b");verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.LAB_UNAVAILABLE)
    val c=player("c");verify(install("c") { sign(it.copy(usbDeviceKey="other")) });verify(!u.confirm(u.inspect().offer!!));verify(c.preparations==0)
    Wave2ExclusiveLabAccess.unbind("c")
    val d=player("offline")
    val nonce=Wave2ExclusiveLabAccess.usbCharacterizationChallenge("offline")!!
    val src=d.usbSource
    val payload=Wave2UsbCharacterizationGrant.Payload(d.consent,"usb:exact","a".repeat(64),"fixture",nonce,
        src.sampleRateHz,src.channelCount,src.encoding.media3Encoding,4,1000,-35*256,SystemClock.now,SystemClock.now+60000,true,true)
    fun signature(p:Wave2UsbCharacterizationGrant.Payload)=Signature.getInstance("SHA256withECDSA").run {
        initSign(key.private);update(Wave2UsbCharacterizationGrant.bytes(p));sign()
    }
    val signed=signature(payload)
    fun grant(p:Wave2UsbCharacterizationGrant.Payload=payload,sig:ByteArray=signed)=
        Wave2UsbCharacterizationGrant.verify(p,sig,key.public,SystemClock.now)
    verify(grant()!=null);verify(grant(payload.copy(ceilingQ88=-10*256))==null)
    val noLimiter=payload.copy(independentFixedLimiterAttested=false)
    verify(grant(noLimiter,signature(noLimiter))==null)
    val listening=payload.copy(nonListeningFixtureAttested=false)
    verify(grant(listening,signature(listening))==null)
    val long=payload.copy(expiresElapsedMs=payload.issuedElapsedMs+1800001)
    verify(grant(long,signature(long))==null)
    val g=grant()!!
    val entry=Wave2UsbLabEntry(d.consent,"usb:exact",src,1000,null,wireSubslotBytes=4,startupAttenuationCeilingDb=-35.0,characterization=g)
    verify(entry.consume(true));verify(entry.refreshVolume(SystemClock.now));verify(entry.preparationCurrent(SystemClock.now));verify(!entry.current(SystemClock.now))
    val second=Wave2UsbLabEntry(d.consent,"usb:exact",src,1000,null,wireSubslotBytes=4,startupAttenuationCeilingDb=-35.0,characterization=g)
    verify(!second.consume(true));verify(!second.current(SystemClock.now))
    var raw=-10000
    verify(entry.bindRegisterMonitor(-35.0,{SystemClock.now}){raw});verify(entry.current(SystemClock.now))
    entry.observeTransport(288,288,288,0,1000L,SystemClock.now,"EXPLICIT")
    verify(entry.transportSnapshot(SystemClock.now)?.volumeAuthority=="OFFLINE_FIXTURE_PLUS_UAC_REGISTER")
    verify(entry.transportSnapshot(SystemClock.now)?.registerRawQ88==raw)
    raw=-100;SystemClock.now+=500;verify(!entry.refreshVolume(SystemClock.now));verify(!entry.current(SystemClock.now))
    val wrongNonce=payload.copy(bindingNonce=java.util.UUID.randomUUID().toString())
    verify(!Wave2ExclusiveLabAccess.installUsbUiCharacterization("offline",wrongNonce,signature(wrongNonce),key.public))
    verify(Wave2ExclusiveLabAccess.installUsbUiCharacterization("offline",payload,signed,key.public))
    val offer=u.inspect().offer!!;verify(offer.offlineCharacterization);verify(u.confirm(offer));verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.PREPARED)
    u.revoke(offer);verify(u.recoverAndroid(offer));verify(!Wave2ExclusiveLabAccess.installUsbUiCharacterization("offline",payload,signed,key.public))
    SystemClock.now=payload.expiresElapsedMs;verify(grant()==null)
    Wave2ExclusiveLabAccess.unbind("offline")
    println("USB_PRODUCTION_UI=$n/$n PASS (debug-only activation, fake controller/instrument)")
}

/** Independent playout source uses ephemeral host keys. No physical measurement. */
fun usbIndependentPlayoutCases() = runBlocking {
    var n = 0
    fun verify(v: Boolean) { check(v) { "USB independent playout case ${n+1}" }; n++ }
    fun keys() = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }
    val key = keys(); val badKey = keys()
    val ctx = Wave2Tier2OwnerRuntime.Context(9,"native-qualification",3,4,7,"dac")
    val sig = "native:flac:24:"+"a".repeat(64)
    val src = Wave2UsbPcmInputContract(96000,2,Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE,0)
    val selected = requireNotNull(Wave2UsbCompressedSelection.observedNative(sig,sig,24,96000,2,96000,2,22,64,1000,1000))
    fun signed(c: Wave2UsbIndependentPlayout.Challenge, frames: Long, signer: KeyPair = key): Wave2UsbIndependentPlayout.Response {
        val response = Wave2UsbIndependentPlayout.Response(frames,byteArrayOf())
        return response.copy(signature=Signature.getInstance("SHA256withECDSA").run {
            initSign(signer.private); update(Wave2UsbIndependentPlayout.signedBytes(c,response)); sign()
        })
    }
    var now=1000L; var frames=0L; var exchanges=0
    fun clock(exchange: (Wave2UsbIndependentPlayout.Challenge)->Wave2UsbIndependentPlayout.Response? = {
        exchanges++; signed(it,frames)
    }) = Wave2UsbIndependentPlayout(ctx,"usb:exact",src,sig,3,1000,key.public,exchange)
    val good=clock()
    val reviewedHash = "80a6b29ae3b3cabc60affe010a8d3b7241b5616c647e02edd10ad3e0034946a6"
    verify(good.scopeSha256()==reviewedHash)
    verify(clock().scopeSha256()==reviewedHash) // distinct random UUID, identical reviewed prefix
    verify(good.matches(ctx,"usb:exact",src,sig,3,1000))
    verify(!good.matches(ctx.copy(mediaEpoch=4),"usb:exact",src,sig,3,1000))
    verify(!good.matches(ctx,"usb:other",src,sig,3,1000))
    verify(!good.matches(ctx,"usb:exact",src,sig,4,1000))
    verify(!good.matches(ctx,"usb:exact",src,sig,3,125))
    verify(!good.matches(ctx,"usb:exact",src,sig.replace("a".repeat(64),"b".repeat(64)),3,1000))
    verify(!good.matches(ctx,"usb:exact",src.copy(sampleRateHz=48000),sig,3,1000))
    verify(good.positionUs(now)==null); verify(good.frames(now)==null); verify(good.claim());verify(!good.claim())
    verify(good.scopeSha256()==null)
    verify(good.refresh{now});verify(good.positionUs(now)==0L);verify(good.frames(now)==0L)
    repeat(10) { verify(good.positionUs(now)==0L) }
    verify(exchanges==1)
    now+=500;frames=9600;verify(good.refresh{now});verify(good.positionUs(now)==100000L);verify(good.frames(now)==9600L)
    now+=500;verify(good.refresh{now});verify(good.positionUs(now)==100000L)
    frames=9599;now+=100;verify(!good.refresh{now});verify(good.positionUs(now)==null);verify(good.frames(now)==null)
    frames=0;verify(!good.refresh{now})
    val noClaim=clock();verify(!noClaim.refresh{now});verify(!noClaim.claim())
    for (bad in listOf<(Wave2UsbIndependentPlayout.Challenge)->Wave2UsbIndependentPlayout.Response?>(
        { signed(it,1) }, { signed(it,-1) }, { signed(it,0,badKey) },
        { signed(it.copy(rate=48000),0) }, { signed(it.copy(deviceKey="other"),0) },
        { signed(it.copy(sourceSignature="bad"),0) }, { signed(it.copy(sequence=it.sequence+1),0) },
        { signed(it.copy(sessionId="another"),0) }, { signed(it.copy(subslot=4),0) },
        { it.nonce.fill(0); signed(it,0) }, { signed(it,0).copy(playedFrames=1) },
        { signed(it,0).copy(signature=ByteArray(129)) }, { null }, { error("no instrument") }
    )) { val c=clock(bad);verify(c.claim());verify(!c.refresh{now});verify(c.positionUs(now)==null);verify(!c.refresh{now}) }
    var prior:Wave2UsbIndependentPlayout.Response?=null
    val replay=clock { prior ?: signed(it,0).also{r->prior=r} }
    verify(replay.claim());verify(replay.refresh{now});now++;verify(!replay.refresh{now})
    val other=clock{prior};verify(other.claim());verify(!other.refresh{now})
    val expired=clock();verify(expired.claim());verify(expired.refresh{now});now+=1501
    verify(expired.positionUs(now)==null);verify(!expired.refresh{now})
    var lag=0L
    val expiresDuringRefresh=clock{now+=lag;signed(it,0)}
    verify(expiresDuringRefresh.claim());verify(expiresDuringRefresh.refresh{now});now+=1400;lag=101
    verify(!expiresDuringRefresh.refresh{now});verify(expiresDuringRefresh.positionUs(now)==null)
    val slow=clock{now+=251;signed(it,0)};verify(slow.claim());verify(!slow.refresh{now})
    val rollback=clock{now--;signed(it,0)};verify(rollback.claim());verify(!rollback.refresh{now})
    val overflow=clock{signed(it,frames)};verify(overflow.claim());verify(overflow.refresh{now});frames=Long.MAX_VALUE;now++
    verify(!overflow.refresh{now});frames=0
    lateinit var revoked:Wave2UsbIndependentPlayout
    revoked=clock{revoked.revoke();signed(it,0)};verify(revoked.claim());verify(!revoked.refresh{now})
    lateinit var recursive:Wave2UsbIndependentPlayout
    recursive=clock{recursive.refresh{now};signed(it,0)};verify(recursive.claim());verify(!recursive.refresh{now})
    val entered=java.util.concurrent.CountDownLatch(1); val finish=java.util.concurrent.CountDownLatch(1)
    val result=java.util.concurrent.atomic.AtomicBoolean(true)
    val racing=clock{entered.countDown();check(finish.await(5,java.util.concurrent.TimeUnit.SECONDS));signed(it,0)}
    verify(racing.claim());val worker=Thread{result.set(racing.refresh{now})};worker.start()
    try { verify(entered.await(5,java.util.concurrent.TimeUnit.SECONDS));racing.revoke();verify(racing.positionUs(now)==null) }
    finally{finish.countDown();worker.join(5000)}
    verify(!worker.isAlive && !result.get() && racing.positionUs(now)==null)
    fun volume(c:Wave2CalibratedVolumeProbe.Challenge):Wave2CalibratedVolumeProbe.Response {
        val r=Wave2CalibratedVolumeProbe.Response(-45.0,true,true,byteArrayOf())
        return r.copy(signature=Signature.getInstance("SHA256withECDSA").run {
            initSign(key.private);update(Wave2CalibratedVolumeProbe.signedBytes(c,r));sign()
        })
    }
    SystemClock.now=1000L
    val player=PlayerController().also{it.consent=ctx;it.usbSource=src;it.compressedSelection=selected;Wave2ExclusiveLabAccess.bind(ctx.serviceSessionId,it)}
    fun install()=Wave2ExclusiveLabAccess.installNativeUsbQualificationInstrument(ctx.serviceSessionId,"usb:exact",1000,3,key.public,
        "host-cal",-30.0,-35.0,::volume,key.public){signed(it,frames)}
    val flags=listOf(false,true)
    for (debug in flags) for (native in flags) for (qual in flags) for (lab in flags) {
        BuildConfig.DEBUG=debug;BuildConfig.WAVE2_NATIVE_LOSSLESS=native;BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION=qual;BuildConfig.WAVE2_EXCLUSIVE_LAB=lab
        verify(Wave2ExclusiveLabAccess.nativeUsbQualificationEnabled()==(debug&&native&&qual&&!lab))
        verify(Wave2ExclusiveLabAccess.enabled()==(debug&&lab&&!native&&!qual))
    }
    BuildConfig.DEBUG=true;BuildConfig.WAVE2_NATIVE_LOSSLESS=true;BuildConfig.WAVE2_EXCLUSIVE_LAB=false
    BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION=false
    verify(!install());verify(Wave2UsbExclusiveUiControls.inspect().offer==null)
    BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION=true
    verify(Wave2ExclusiveLabAccess.usbEnabled());verify(!Wave2ExclusiveLabAccess.tier2Enabled());verify(!Wave2UsbProductionReleaseGate.approved())
    verify(!Wave2ExclusiveLabAccess.installUsbUiInstrument(ctx.serviceSessionId,"usb:exact",1000,3,key.public,"cal",-30.0,-35.0,::volume))
    val legacy=Wave2UsbLabEntry(ctx,"usb:exact",src,1000,Wave2LabVolumeSafetyProbe{null},wireSubslotBytes=3,compressedSelection=selected)
    verify(!Wave2ExclusiveLabAccess.usbAdmissionEnabled(legacy));verify(!legacy.consume(true))
    verify(Wave2ExclusiveLabAccess.nativeUsbPlayoutScopeSha256(ctx.serviceSessionId)==null)
    verify(install());verify(!install())
    verify(Wave2ExclusiveLabAccess.nativeUsbPlayoutScopeSha256(ctx.serviceSessionId)==reviewedHash)
    verify(Wave2ExclusiveLabAccess.nativeUsbPlayoutScopeSha256("wrong")==null)
    player.consent=ctx.copy(routeGeneration=5)
    verify(Wave2ExclusiveLabAccess.nativeUsbPlayoutScopeSha256(ctx.serviceSessionId)==null)
    player.consent=ctx
    BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION=false
    verify(Wave2ExclusiveLabAccess.nativeUsbPlayoutScopeSha256(ctx.serviceSessionId)==null)
    BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION=true
    val offer=requireNotNull(Wave2UsbExclusiveUiControls.inspect().offer)
    verify(!offer.production);verify(offer.validBits==24&&offer.wireBits==24)
    verify(Wave2UsbExclusiveUiControls.confirm(offer));val entry=requireNotNull(player.usbEntry)
    verify(entry.nativeQualification && !entry.production && !entry.usesOperationalClock)
    verify(Wave2ExclusiveLabAccess.nativeUsbPlayoutScopeSha256(ctx.serviceSessionId)==null)
    verify(entry.clock(SystemClock.now)==0L);verify(!entry.consume(true));verify(Wave2UsbExclusiveUiControls.snapshot().independentPlayoutUs==null)
    entry.observeCorroboratedPlayout(0,SystemClock.now)
    verify(Wave2UsbExclusiveUiControls.snapshot().independentPlayoutUs==0L)
    SystemClock.now+=500;frames=9600;verify(entry.refreshVolume{SystemClock.now});verify(entry.clock(SystemClock.now)==100000L)
    verify(Wave2UsbExclusiveUiControls.snapshot().independentPlayoutUs==0L) // signed only, not host-correlated
    entry.observeCorroboratedPlayout(9601,SystemClock.now);verify(Wave2UsbExclusiveUiControls.snapshot().independentPlayoutUs==0L)
    entry.observeCorroboratedPlayout(9600,SystemClock.now);verify(Wave2UsbExclusiveUiControls.snapshot().independentPlayoutUs==100000L)
    entry.observeCorroboratedPlayout(9599,SystemClock.now);verify(Wave2UsbExclusiveUiControls.snapshot().independentPlayoutUs==100000L)
    Wave2ExclusiveLabAccess.unbind(ctx.serviceSessionId);verify(entry.clock(SystemClock.now)==null);verify(!entry.current(SystemClock.now))
    BuildConfig.WAVE2_NATIVE_LOSSLESS=false;BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION=false;BuildConfig.WAVE2_EXCLUSIVE_LAB=true
    println("USB_INDEPENDENT_PLAYOUT=$n/$n PASS (host keys and controller stub, no DAC measurement)")
}


fun usbOrdinaryAdmissionCases() = runBlocking {
    var n=0
    fun verify(v:Boolean) { check(v) { "USB ordinary opt-in case ${n+1}" }; n++ }
    val flags=listOf(false,true)
    for (debug in flags) for (opt in flags) for (lab in flags) for (qual in flags) for (tier2 in flags) {
        BuildConfig.DEBUG=debug; BuildConfig.WAVE2_USB_ORDINARY_OPT_IN=opt
        BuildConfig.WAVE2_EXCLUSIVE_LAB=lab; BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION=qual
        BuildConfig.WAVE2_TIER2_PROVISION=if(tier2) "fixture" else ""
        val allowed=debug&&opt&&!lab&&!qual&&!tier2
        verify(Wave2ExclusiveLabAccess.ordinaryUsbEnabled()==allowed)
        verify(Wave2UsbExclusiveUiControls.canRequestHostPermission()==allowed)
        verify(!Wave2UsbProductionReleaseGate.approved())
    }
    BuildConfig.DEBUG=true; BuildConfig.WAVE2_USB_ORDINARY_OPT_IN=true
    BuildConfig.WAVE2_EXCLUSIVE_LAB=false; BuildConfig.WAVE2_NATIVE_USB_QUALIFICATION=false
    BuildConfig.WAVE2_TIER2_PROVISION=""
    val u=Wave2UsbExclusiveUiControls
    val androidContext=android.content.Context()
    val player=PlayerController().also { it.consent=it.consent.copy(serviceSessionId="ordinary"); Wave2ExclusiveLabAccess.bind("ordinary",it) }
    SystemClock.now=1000L
    val discovery=Wave2UsbProductionAdmission
    verify(!Wave2ExclusiveLabAccess.tier2Enabled())
    val ctx=player.consent; val source=player.usbSource
    fun register(runtime: () -> Boolean = Wave2ExclusiveLabAccess::ordinaryUsbEnabled,
        hash: String = "a".repeat(64)) = Wave2UsbRegisterAdmission(ctx,source,"usb:exact",hash,3,1000,1,2,3,
            Wave2UsbExclusiveProfilePolicy.Cadence.EXPLICIT,runtime)
    val grant=register(); val token=Any()
    verify(grant.matches(ctx,source,"usb:exact",3,1000,-40.0))
    verify(!grant.matches(ctx.copy(mediaEpoch=2),source,"usb:exact",3,1000,-40.0))
    verify(!grant.matches(ctx,source.copy(sampleRateHz=96000),"usb:exact",3,1000,-40.0))
    verify(!grant.matches(ctx,source,"wrong",3,1000,-40.0))
    verify(!grant.matches(ctx,source,"usb:exact",4,1000,-40.0))
    verify(!grant.matches(ctx,source,"usb:exact",3,125,-40.0))
    verify(!grant.matches(ctx,source,"usb:exact",3,1000,-20.0))
    verify(!register(hash="bad").matches(ctx,source,"usb:exact",3,1000,-40.0))
    verify(!register({false}).claim(token)); verify(!register({error("gate")}).claim(token))
    verify(grant.claim(token));verify(grant.current(token));verify(!grant.claim(Any()))
    verify(!grant.current(Any()));grant.revoke();verify(!grant.current(token));verify(!grant.claim(token))
    val closedDefault=Wave2UsbRegisterAdmission(ctx,source,"usb:exact","a".repeat(64),3,1000,1,2,3,
        Wave2UsbExclusiveProfilePolicy.Cadence.EXPLICIT)
    verify(!closedDefault.claim(token))
    verify(u.inspect(androidContext).offer==null)
    player.sourceAvailable=false
    verify(u.requestHostPermission(androidContext))
    verify(player.preparations==0 && player.usbEntry==null)
    verify(u.inspect(androidContext).offer==null)
    player.sourceAvailable=true
    val offer=requireNotNull(u.inspect(androidContext).offer)
    verify(offer.production && !offer.offlineCharacterization)
    verify(offer.provision.probe==null && offer.provision.signedPlayout==null)
    verify(u.confirm(offer))
    val entry=requireNotNull(player.usbEntry)
    verify(entry.production && entry.usesOperationalClock && !entry.nativeQualification)
    verify(entry.current(SystemClock.now))
    verify(entry.independentPlayoutSnapshot(SystemClock.now)==null)
    verify(entry.transportSnapshot(SystemClock.now)==null)
    verify(!u.confirm(offer))
    verify(u.snapshot().status==Wave2UsbExclusiveUiControls.Status.PREPARED)
    BuildConfig.DEBUG=false
    verify(!entry.current(SystemClock.now)); verify(!Wave2ExclusiveLabAccess.usbAdmissionEnabled(entry))
    Wave2ExclusiveLabAccess.unbind("ordinary")
    BuildConfig.DEBUG=true
    BuildConfig.WAVE2_NATIVE_LOSSLESS=true
    verify(Wave2ExclusiveLabAccess.ordinaryUsbEnabled()); verify(!Wave2ExclusiveLabAccess.nativeUsbQualificationEnabled())
    BuildConfig.WAVE2_NATIVE_LOSSLESS=false
    val p2=PlayerController().also { it.consent=it.consent.copy(serviceSessionId="permission-race"); Wave2ExclusiveLabAccess.bind("permission-race",it) }
    discovery.permitted=false
    discovery.requestHook={p2.consent=p2.consent.copy(routeGeneration=99)}
    verify(!u.requestHostPermission(androidContext)); verify(!discovery.permitted); verify(p2.preparations==0)
    discovery.requestHook=null
    verify(u.requestHostPermission(androidContext)); val offered=requireNotNull(u.inspect(androidContext).offer)
    BuildConfig.WAVE2_USB_ORDINARY_OPT_IN=false
    verify(!u.confirm(offered));verify(p2.preparations==0)
    Wave2ExclusiveLabAccess.unbind("permission-race")
    discovery.permitted=false
    BuildConfig.WAVE2_EXCLUSIVE_LAB=true
    println("USB_ORDINARY_OPT_IN=$n/$n PASS (controller/Android discovery stubs, no physical qualification)")
}
