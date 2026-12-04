package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOutput
import java.nio.ByteBuffer
import java.nio.ByteOrder

private object Count {var n=0;fun check(ok:Boolean,label:String){if(!ok)error("R14_MEDIA3_OUTPUT:$label");n++}}
private class FakeUsbPort:Wave2UsbPcmPacketPort {
    var prepared=true;var closeCalls=0;var blocked=false;var completed=0L;var accepted=0;var clean=true
    var staged:Long?=null
    var receipt:Wave2UsbHostClockReceipt?=null
    var sealCalls=0;var sealOk=true
    override fun clockReceipt()=receipt
    override fun beginDrain():Boolean { sealCalls++; return sealOk }
    var onSubmit:(()->Unit)?=null
    var onComplete:(()->Unit)?=null
    override fun discardedStagingBytes()=if(closeCalls==1)staged else null
    override fun prepared(deviceKey:String,queueEpoch:Long)=prepared && deviceKey=="d" && queueEpoch==1L
    override fun submitExact(bytes:ByteArray,length:Int,deviceKey:String,queueEpoch:Long,
        format:Wave2UsbPcmInputContract):Wave2UsbExclusiveEngine.PacketAcceptance {
        if(blocked)return Wave2UsbExclusiveEngine.PacketAcceptance(false,0,null)
        onSubmit?.invoke()
        accepted+=length
        return Wave2UsbExclusiveEngine.PacketAcceptance(true,length,accepted.toLong())
    }
    override fun completedPcmBytes():Long? { onComplete?.invoke(); return completed }
    override fun cleanupConfirmed()=clean && closeCalls==1
    override fun close(){closeCalls++;prepared=false}
}
private class FakeListener:AudioOutput.Listener {
    var released=0
    override fun onPositionAdvancing(playoutStartSystemTimeMs:Long) {}
    override fun onOffloadDataRequest() {}
    override fun onOffloadPresentationEnded() {}
    override fun onUnderrun() {}
    override fun onReleased() {released++}
}
private val format=Wave2UsbPcmInputContract(48000,2,Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED,0)
private fun direct(n:Int)=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder()).also{b->repeat(n){b.put(it.toByte())};b.flip()}
private fun output(p:FakeUsbPort, clock:()->Long?):Wave2UsbMedia3AudioOutput = Wave2UsbMedia3AudioOutput(
    Wave2UsbDecodedPcmBridge(p,"d",1L,format),48000,6,clock)
fun main(){
    run {
        val d=FakeUsbPort();val out=output(d){0};out.play()
        val b=direct(12);d.blocked=true
        Count.check(!out.writePcmFromPrecisionSink(b)&&b.position()==0,"drain PCM backpressure preserves position")
        d.blocked=false
        Count.check(out.writePcmFromPrecisionSink(b)&&b.position()==12,"drain PCM retry consumes exact bytes")
        val next=direct(6)
        Count.check(out.writePcmFromPrecisionSink(next)&&next.position()==6&&d.accepted==18,"next PCM drain independent; no duplicate frames")
        out.release()
    }
    run {
        val d=FakeUsbPort(); val bridge=Wave2UsbDecodedPcmBridge(d,"d",1L,format)
        Count.check(bridge.write(direct(24),1,0).bytesAccepted==24,"terminal ledger accepted four frames")
        d.completed=6; Count.check(bridge.completedFrames()==1L,"terminal ledger host confirmation")
        d.staged=6; bridge.flush(); val r=bridge.terminalPcmReceipt()!!
        Count.check(r.acceptedFrames==4L && r.completedFramesLowerBound==1L &&
            r.discardedStagingFrames==1L && r.unconfirmedFrames==2L,"terminal ledger partition")
        d.completed=24; bridge.close()
        Count.check(bridge.terminalPcmReceipt()==r && d.closeCalls==1,"terminal receipt immutable; no post-close credit")
    }
    run {
        val d=FakeUsbPort(); val bridge=Wave2UsbDecodedPcmBridge(d,"d",1L,format)
        bridge.write(direct(12),1,0); d.staged=18; d.clean=false; bridge.flush()
        val r=bridge.terminalPcmReceipt()!!
        Count.check(r.discardedStagingFrames==0L && r.unconfirmedFrames==2L && !r.portCleanupConfirmed,
            "invalid staging count cannot create discard credit")
    }
    val missing=FakeUsbPort();val noClock=output(missing){null}
    Count.check(noClock.getPositionUs()==C.TIME_UNSET,"no invented playout time")
    noClock.play()
    Count.check(noClock.isStalled() && missing.closeCalls==1,"no playout provider prevents playback")
    Count.check(runCatching{noClock.write(direct(6),1,0)}.exceptionOrNull() is AudioOutput.WriteException,
        "no write after unverified playout")
    val p=FakeUsbPort();var position:Long?=0L;val out=output(p){position}
    val l=FakeListener();out.addListener(l)
    Count.check(out.getSampleRate()==48000 && out.getBufferSizeInFrames()==1024L,"Media3 PCM metadata")
    Count.check(out.getAudioSessionId()==C.AUDIO_SESSION_ID_UNSET,"no forged Android audio session")
    Count.check(!out.isOffloadedPlayback() && out.getPlaybackParameters()==PlaybackParameters.DEFAULT,
        "no offload or speed transformation")
    Count.check(out.getPositionUs()==0L,"observed playout clock forwarded")
    Count.check(!out.isStalled(),"not playing yet")
    Count.check(!out.write(direct(6),1,0),"paused cannot drain ISO")
    Count.check(p.accepted==0,"paused no PCM accepted")
    out.play()
    p.blocked=true;val input=direct(12)
    Count.check(!out.write(input,1,500L) && input.position()==0,"Media3 false on USB backpressure")
    p.blocked=false
    Count.check(out.write(input,1,500L) && input.position()==12,"Media3 true only full buffer consumed")
    Count.check(p.accepted==12,"one buffer accepted once")
    p.completed=12; position=41L
    Count.check(out.getPositionUs()==41L,"independent clock within admitted PCM")
    out.release()
    Count.check(p.closeCalls==1 && l.released==1,"release drops native lease and informs Media3 listener")
    out.release();Count.check(l.released==1,"release idempotent")

    fun fatal(tag:String, mutation:(Wave2UsbMedia3AudioOutput)->Unit) {
        val device=FakeUsbPort();val o=output(device){0L};o.play();mutation(o)
        Count.check(device.closeCalls==1,"$tag must revoke exclusive lease")
        Count.check(runCatching{o.write(direct(6),1,0)}.exceptionOrNull() is AudioOutput.WriteException,
            "$tag cannot fall back to Android AudioTrack")
    }
    fatal("volume") {it.setVolume(.5f)}
    fatal("playback speed") {it.setPlaybackParameters(PlaybackParameters(1.5f,1f))}
    fatal("offload delay") {it.setOffloadDelayPadding(2,0)}
    fatal("audio effect") {it.attachAuxEffect(1)}
    fatal("aux send") {it.setAuxEffectSendLevel(.1f)}
    fatal("preferred route") {it.setPreferredDevice(android.media.AudioDeviceInfo())}
    fatal("flush") {it.flush()}
    fatal("pause") {it.pause()}
    run {
        val d=FakeUsbPort(); var t=0L; val o=output(d){t};val l=FakeListener();o.addListener(l)
        o.play();o.write(direct(12),1,0);o.stop()
        Count.check(d.closeCalls==0,"stop drains rather than cancel")
        Count.check(o.getPositionUs()==0L,"pending output retains clock")
        Count.check(runCatching{o.write(direct(6),1,0)}.isFailure,"no new writes while draining")
        d.completed=12;t=41
        Count.check(o.getPositionUs()==41L,"final independent timestamp after drain")
        Count.check(o.getPositionUs()==41L,"drained position stable")
        o.release();Count.check(l.released==1&&d.closeCalls==1,"drained output releases once")
    }
    run { val d=FakeUsbPort();d.clean=false; val o=output(d){0L};val l=FakeListener();o.addListener(l)
        o.release();Count.check(l.released==0,"uncertain close not advertised") }
    run { val d=FakeUsbPort();var t=0L;val o=output(d){t};o.play();o.write(direct(12),1,0);t=20
        Count.check(o.getPositionUs()==C.TIME_UNSET,"accepted but uncompleted PCM cannot advance clock") }
    fatal("no audio clock after resume") {it.pause();it.play()}
    val impossible=FakeUsbPort(); var badTime=0L; val bounded=output(impossible){badTime}
    bounded.play(); bounded.write(direct(12),1,0); badTime=42L
    Count.check(bounded.getPositionUs()==C.TIME_UNSET,"clock cannot outrun two admitted frames")
    Count.check(impossible.closeCalls==1,"clock violation closes lease")
    badTime=0L
    Count.check(bounded.getPositionUs()==C.TIME_UNSET,"clock violation sticky")
    val nonZero=FakeUsbPort(); val wrongOrigin=output(nonZero){1L}; wrongOrigin.play()
    Count.check(nonZero.closeCalls==1,"nonzero initial stream clock rejected")
    val reg=FakeUsbPort(); val bridge=Wave2UsbDecodedPcmBridge(reg,"d",1L,format)
    bridge.write(direct(12),1,0); reg.completed=12
    Count.check(bridge.completedFrames()==2L,"completion valid")
    reg.completed=6
    Count.check(bridge.completedFrames()==null && reg.closeCalls==1,"regressive completion closes")
    run {
        val d=FakeUsbPort();val o=output(d){0L}
        o.pause();o.pause()
        Count.check(d.closeCalls==0&&!o.isStalled(),"initial Media3 pause does not destroy an empty prepared lease")
        val data=direct(12);Count.check(!o.write(data,1,0)&&data.position()==0,"initial paused state does not admit PCM")
        o.play();Count.check(o.write(data,1,0),"fresh authorized Play can write")
        o.pause();Count.check(d.closeCalls==1,"post-Play pause remains terminal")
        o.play();Count.check(runCatching{o.write(direct(6),1,0)}.isFailure,"no implicit resume after real pause")
    }
    run {
        val d=FakeUsbPort();val o=output(d){0L};d.prepared=false
        o.pause();Count.check(d.closeCalls==1,"initial pause cannot preserve revoked lease")
    }
    run {
        val d=FakeUsbPort(); lateinit var o:Wave2UsbMedia3AudioOutput
        o=output(d){o.flush();0L}
        o.play()
        Count.check(o.isStalled() && d.closeCalls==1,"clock callback revoke cannot resurrect Play")
        Count.check(o.getPositionUs()==C.TIME_UNSET && runCatching{o.write(direct(6),1,0)}.isFailure,
            "clock callback revoke denies PCM and position")
    }
    run {
        val d=FakeUsbPort();val bridge=Wave2UsbDecodedPcmBridge(d,"d",1L,format)
        val receipts=mutableListOf<Wave2UsbTerminalPcmReceipt>(); val listener=FakeListener()
        val o=Wave2UsbMedia3AudioOutput(bridge,48000,6,{0L},onTerminalPcmReceipt={receipts.add(it)})
        o.addListener(listener);o.play()
        d.onSubmit={o.release();Count.check(d.closeCalls==0&&listener.released==0&&receipts.isEmpty(),"no early release or receipt inside submit")}
        val b=direct(12)
        Count.check(runCatching{o.write(b,1,0)}.isFailure&&b.position()==0,"revoked write not acknowledged")
        Count.check(d.closeCalls==1&&listener.released==1&&receipts.size==1&&receipts.single().unacknowledgedWritePossible,"deferred release and terminal receipt once")
        o.release();Count.check(listener.released==1&&receipts.size==1,"no repeated release receipt")
    }
    run {
        val d=FakeUsbPort();var t:Long?=0;val o=output(d){t};o.play();o.write(direct(12),1,0);o.stop();d.completed=12;t=41
        Count.check(o.getPositionUs()==41L,"EOS clock verified")
        t=null;Count.check(o.getPositionUs()==C.TIME_UNSET&&d.closeCalls==1,"EOS cached clock cannot survive authority loss")
    }
    run {
        val d=FakeUsbPort();lateinit var o:Wave2UsbMedia3AudioOutput
        o=Wave2UsbMedia3AudioOutput(Wave2UsbDecodedPcmBridge(d,"d",1L,format),48000,6,{null},operationalClockAuthority={o.play();true})
        o.play();Count.check(d.closeCalls==1&&o.getPositionUs()==C.TIME_UNSET,"recursive operational authority terminates clock")
    }
    run {
        val d=FakeUsbPort();var live=true
        val o=Wave2UsbMedia3AudioOutput(Wave2UsbDecodedPcmBridge(d,"d",1L,format),48000,6,{0L},independentClockAuthority={live})
        o.play();d.onComplete={live=false}
        val b=direct(12)
        Count.check(runCatching{o.write(b,1,0)}.isFailure&&b.position()==0&&d.accepted==0,"independent authority expires during transport harvest")
        Count.check(d.closeCalls==1&&o.getPositionUs()==C.TIME_UNSET,"expired clock closes lease without cached time")
    }
    run {
        val d=FakeUsbPort();var live=true
        val o=Wave2UsbMedia3AudioOutput(Wave2UsbDecodedPcmBridge(d,"d",1L,format),48000,6,{live=false;0L},independentClockAuthority={live})
        o.play();Count.check(d.closeCalls==1,"revocation during signed sample prevents Play")
    }
    // Actual Media3 1.9 Util.durationUsToSampleCount uses RoundingMode.UP.
    // Test both the native integer clock and ordinary USB host estimate against
    // that inverse, not against a made-up floor-based inverse.
    for (rate in listOf(8000,44100,48000,88200,96000,192000,384000)) {
        for (f in listOf(0L,1L,2L,3L,17L,49L,rate.toLong()-1,rate.toLong(),rate.toLong()+1)) {
            val pos=Wave2UsbOperationalClock.framePositionUs(f,rate)!!
            Count.check((pos*rate+999_999L)/1_000_000L==f,"Media3 ceil inverse exact $rate $f")
            val clock=Wave2UsbOperationalClock(rate,4)
            val bytes=f*4
            val receipt=Wave2UsbHostClockReceipt(bytes,bytes,if(f>0)1L else 0L,0,20_000_001L)
            Count.check(clock.read(receipt,bytes)==pos,"operational terminal exact $rate $f")
        }
    }
    Count.check(Wave2UsbOperationalClock.framePositionUs(Long.MAX_VALUE,8000)==null,"clock overflow rejected")
    // Signed integer clock: exact Media3 inverse conversion and two independent prefixes.
    for (rate in listOf(8000,44100,48000,88200,96000,192000,384000)) {
        val d=FakeUsbPort();val base=1_000_000_000L;var measured=0L
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,base)
        val b=Wave2UsbDecodedPcmBridge(d,"d",1L,format.copy(sampleRateHz=rate))
        val o=Wave2UsbMedia3AudioOutput(b,rate,6,{error("signed path cannot use rounded time")},
            independentClockAuthority={true},verifiedPlayoutFrames={measured})
        o.play();Count.check(o.write(direct(18),1,0),"signed accepted $rate")
        for (f in 1L..3L) {
            measured=f;d.receipt=Wave2UsbHostClockReceipt(18,6*f,base+f,if(f==3L)0 else 1,base+f)
            val pos=o.getPositionUs()
            Count.check((pos*rate+999_999L)/1_000_000L==f,"signed exact inverse $rate $f")
            Count.check(pos==f*1_000_000L/rate,"signed floor $rate $f")
        }
        o.release();Count.check(b.terminalPcmReceipt()?.completedFramesLowerBound==3L,"signed host ledger $rate")
    }
    for (case in 0..6) {
        val d=FakeUsbPort();val base=1_000_000_000L;var measured:Long?=0L;var live=true
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,base)
        val b=Wave2UsbDecodedPcmBridge(d,"d",1L,format)
        val publications=mutableListOf<Long>()
        val o=Wave2UsbMedia3AudioOutput(b,48000,6,{null},independentClockAuthority={live},verifiedPlayoutFrames={measured},
            onCorroboratedPlayout={publications.add(it)})
        o.play();o.write(direct(24),1,0)
        measured=1;d.receipt=Wave2UsbHostClockReceipt(24,6,base+1,1,base+1)
        Count.check(o.getPositionUs()==20L,"signed first corroborated sample")
        measured=3;d.receipt=Wave2UsbHostClockReceipt(24,12,base+2,1,base+2)
        Count.check(o.getPositionUs()==20L&&d.closeCalls==0,"late reap holds last measured prefix")
        Count.check(publications.last()==1L&&3L !in publications,"late measurement not exposed as corroborated")
        when(case){
            0->{d.receipt=Wave2UsbHostClockReceipt(24,18,base+3,1,base+3);Count.check(o.getPositionUs()==62L&&publications.last()==3L,"catchup publishes exact measured count");o.release()}
            1->{measured=5;Count.check(o.getPositionUs()==C.TIME_UNSET,"physical count exceeds submitted")}
            2->{measured=2;Count.check(o.getPositionUs()==C.TIME_UNSET,"unpublished measurement regression rejected")}
            3->{measured=null;Count.check(o.getPositionUs()==C.TIME_UNSET,"missing signed frames cannot use legacy clock")}
            4->{live=false;Count.check(o.getPositionUs()==C.TIME_UNSET,"authority loss during hold")}
            5->{d.receipt=Wave2UsbHostClockReceipt(24,12,base+2,1,base+500_000_002);Count.check(o.getPositionUs()==C.TIME_UNSET,"late harvest timeout terminal")}
            6->{d.receipt=Wave2UsbHostClockReceipt(12,12,base+2,0,base+3);Count.check(o.getPositionUs()==C.TIME_UNSET,"regressive submitted receipt terminal")}
        }
        Count.check(d.closeCalls==1&&o.getPositionUs()==C.TIME_UNSET,"signed closure sticky $case")
    }
    // Known complete native CUE window: submit the last partial interval even
    // when Media3 has not signalled EOS. Never synthesize completion or EOS.
    for (naturalEnd in listOf(false,true)) {
        val d=FakeUsbPort();val t=1_000_000_000L; var frames:Long?=3L
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        val bridge=Wave2UsbDecodedPcmBridge(d,"d",1L,format)
        val o=Wave2UsbMedia3AudioOutput(bridge,48000,6,{null},operationalClockAuthority={true},exactSourceFrames={frames})
        o.play()
        Count.check(o.write(direct(12),1,0)&&d.sealCalls==0,"nonfinal buffer not sealed")
        d.receipt=Wave2UsbHostClockReceipt(12,0,0,1,t+1)
        d.blocked=true;val tail=direct(6)
        Count.check(!o.write(tail,1,0)&&tail.position()==0&&d.sealCalls==0,"final backpressure not sealed")
        d.blocked=false
        Count.check(o.write(tail,1,0)&&tail.position()==6&&d.sealCalls==1,"known exact tail sealed once before EOS")
        d.receipt=Wave2UsbHostClockReceipt(18,12,t+2,1,t+2)
        Count.check(o.getPositionUs()==0L,"no position credit for unreaped frames")
        d.receipt=Wave2UsbHostClockReceipt(18,18,t+3,0,t+20_000_003)
        Count.check(o.getPositionUs()==62L,"actual completions converge without EOS")
        if(naturalEnd){o.markNaturalEndFromPrecisionSink();o.stop();o.stop();Count.check(d.sealCalls==1,"natural stop does not seal twice")}
        o.release()
        Count.check(bridge.terminalPcmReceipt()?.drainAccepted==naturalEnd,"early seal is not natural EOS receipt")
        Count.check(bridge.terminalPcmReceipt()?.exactDrainedFrames == (if(naturalEnd) 3L else null),"exact receipt requires natural EOS")
        Count.check(bridge.terminalPcmReceipt()?.acceptedFrames==3L&&d.closeCalls==1,"exact terminal frame receipt")
    }
    for(case in 0..7){
        val d=FakeUsbPort();val t=1_000_000_000L;var frames:Long?=3L
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        val bridge=Wave2UsbDecodedPcmBridge(d,"d",1L,format)
        val o=Wave2UsbMedia3AudioOutput(bridge,48000,6,{null},operationalClockAuthority={true},exactSourceFrames={frames})
        o.play()
        when(case){
            0->{frames=null;val b=direct(6);Count.check(runCatching{o.write(b,1,0)}.isFailure&&b.position()==0&&d.accepted==0,"missing exact proof fails before transport")}
            1->{val b=direct(24);Count.check(runCatching{o.write(b,1,0)}.isFailure&&b.position()==0&&d.accepted==0,"oversized buffer rejected before prefix")}
            2->{o.write(direct(6),1,0);frames=4;val b=direct(6);Count.check(runCatching{o.write(b,1,0)}.isFailure&&b.position()==0&&d.accepted==6,"changed budget rejected")}
            3->{o.write(direct(6),1,0);o.stop();Count.check(d.sealCalls==0,"incomplete EOS cannot seal")}
            4->{o.write(direct(18),1,0);val b=direct(6);Count.check(runCatching{o.write(b,1,0)}.isFailure&&b.position()==0&&d.accepted==18,"no input beyond exact boundary")}
            5->{d.sealOk=false;Count.check(runCatching{o.write(direct(18),1,0)}.isFailure,"seal failure terminal")}
            6->{o.write(direct(18),1,0);frames=null;Count.check(o.getPositionUs()==C.TIME_UNSET,"sealed window proof loss revokes clock")}
            7->{o.write(direct(18),1,0);o.stop();d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t+1);Count.check(!o.isStalled(),"drain watchdog starts without progress");d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t+500_000_001);Count.check(o.isStalled(),"draining stalled tail detected without new writes")}
        }
        Count.check(d.closeCalls==1&&o.getPositionUs()==C.TIME_UNSET,"exact failure sticky $case")
        if(case!=7) Count.check(bridge.terminalPcmReceipt()?.drainAccepted==false,"failed exact path not EOS $case")
    }
    // Loss of the renderer occurrence before EOS must not create a complete exact receipt.
    for (mode in 0..2) {
        val d=FakeUsbPort();val t=1_000_000_000L;var frames:Long?=3L;var live=true
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        val b=Wave2UsbDecodedPcmBridge(d,"d",1L,format)
        val o=Wave2UsbMedia3AudioOutput(b,48000,6,{null},operationalClockAuthority={true},
            pcmWriteAuthority={live},exactSourceFrames={frames})
        o.play();Count.check(o.write(direct(18),1,0),"exact write before boundary $mode")
        if(mode==0) live=false
        if(mode==1) frames=null
        if(mode==2) d.prepared=false
        o.markNaturalEndFromPrecisionSink();o.stop();o.release()
        Count.check(b.terminalPcmReceipt()?.exactDrainedFrames==null,"revoked exact proof cannot certify EOS $mode")
        Count.check(b.terminalPcmReceipt()?.drainAccepted==false&&d.closeCalls==1,"revoked drain closes once $mode")
    }
    // A configuration drain is not natural EOS; a later EOS cannot relabel it.
    for (exact in listOf(false,true)) {
        val d=FakeUsbPort();val t=1_000_000_000L
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        val b=Wave2UsbDecodedPcmBridge(d,"d",1L,format)
        val o=Wave2UsbMedia3AudioOutput(b,48000,6,{null},operationalClockAuthority={true},
            exactSourceFrames=if(exact) ({3L}) else null)
        o.play();Count.check(o.write(direct(18),1,0),"config drain write $exact")
        o.stop();Count.check(d.sealCalls==1,"config drain seals $exact")
        o.markNaturalEndFromPrecisionSink();o.stop();o.release()
        Count.check(b.terminalPcmReceipt()?.drainAccepted==false,"config drain cannot become EOS $exact")
        Count.check(b.terminalPcmReceipt()?.exactDrainedFrames==null,"config drain no exact receipt $exact")
    }
    // Integer pending-data predicate: no rounded-time inference, no false EOS on failure.
    for (rate in listOf(8000,44100,48000,88200,96000,192000,384000)) {
        val d=FakeUsbPort();val t=1_000_000_000L
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        val b=Wave2UsbDecodedPcmBridge(d,"d",1L,format.copy(sampleRateHz=rate))
        val o=Wave2UsbMedia3AudioOutput(b,rate,6,{null},operationalClockAuthority={true})
        Count.check(o.usesHostOperationalClock()&&!o.hasOperationalPendingFrames(0),"empty ledger $rate")
        o.play();Count.check(o.write(direct(18),1,0),"accepted $rate")
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t+1)
        Count.check(o.hasOperationalPendingFrames(3),"staged frames pending $rate")
        d.receipt=Wave2UsbHostClockReceipt(18,12,t+2,1,t+2)
        Count.check(o.hasOperationalPendingFrames(3),"in-flight frames pending $rate")
        d.receipt=Wave2UsbHostClockReceipt(18,18,t+3,0,t+3)
        Count.check(o.hasOperationalPendingFrames(3),"FIFO allowance pending $rate")
        d.receipt=Wave2UsbHostClockReceipt(18,18,t+3,0,t+20_000_003)
        Count.check(!o.hasOperationalPendingFrames(3),"confirmed complete prefix $rate")
        Count.check(o.hasOperationalPendingFrames(4)&&d.closeCalls==1,"sink/bridge disagreement fails closed $rate")
        Count.check(o.hasOperationalPendingFrames(3)&&o.getPositionUs()==C.TIME_UNSET,"terminal failure not EOS $rate")
    }
    // Actual output seal from proven renderer exhaustion (no exact budget).
    // Real EOS is deliberately separate; wrong ledger, authority or partial
    // write must not permit a short packet to be interpreted as a full track.
    for (mode in 0..7) {
        val d=FakeUsbPort();val t=1_000_000_000L;var live=true
        d.receipt=Wave2UsbHostClockReceipt(0,0,0,0,t)
        val bridge=Wave2UsbDecodedPcmBridge(d,"d",1L,format)
        val out=Wave2UsbMedia3AudioOutput(bridge,48000,6,{null},operationalClockAuthority={true},pcmWriteAuthority={live})
        if(mode!=5)out.play()
        if(mode!=5)Count.check(out.write(direct(18),1,0),"raw accepted $mode")
        if(mode==2)live=false
        if(mode==3)d.sealOk=false
        if(mode==4){d.blocked=true;Count.check(!out.write(direct(6),1,0),"raw partial write pending")}
        if(mode==6)d.prepared=false
        val success=out.sealExhaustedRawSource(if(mode==1)4L else if(mode==5)0L else 3L)
        Count.check(success==(mode==0||mode==7),"seal proof $mode")
        if(success){
            Count.check(d.sealCalls==1&&out.sealExhaustedRawSource(3)&&d.sealCalls==1,"idempotent raw seal")
            d.receipt=Wave2UsbHostClockReceipt(18,18,t+1,0,t+20_000_001)
            Count.check(!out.hasOperationalPendingFrames(3),"raw exhaustion completes without EOS")
            if(mode==0){val extra=direct(6);Count.check(runCatching{out.write(extra,1,0)}.isFailure&&extra.position()==0&&d.accepted==18,"no PCM beyond proven source boundary")}
            else {out.markNaturalEndFromPrecisionSink();out.stop()}
        }
        out.release();Count.check(d.closeCalls==1,"raw terminal cleanup once $mode")
        Count.check(bridge.terminalPcmReceipt()?.drainAccepted==(mode==7),"only actual EOS certifies drain $mode")
    }
    Count.check(Count.n>=39,">=39 assertions")
    println("MEGA_WAVE_R14_MEDIA3_OUTPUT_STUB_JVM=${Count.n}/${Count.n} PASS")
}
