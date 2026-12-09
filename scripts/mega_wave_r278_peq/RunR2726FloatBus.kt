package org.michimusic.player
import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.michimusic.player.wave2.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin

fun main() {
    var n=0
    fun test(name:String,block:()->Unit){block();n++;println("PASS $name")}
    fun bytes(b:ByteBuffer)=ByteArray(b.remaining()).also{b.get(it)}
    val formats=listOf(C.ENCODING_PCM_16BIT,C.ENCODING_PCM_24BIT,C.ENCODING_PCM_32BIT,C.ENCODING_PCM_FLOAT)
    fun width(enc:Int)=when(enc){formats[0]->2;formats[1]->3;else->4}
    fun pcm(enc:Int):ByteArray {
        val b=ByteBuffer.allocate(8192*width(enc)).order(ByteOrder.LITTLE_ENDIAN)
        repeat(8192){i->val v=(sin(i*.028)*.74).toFloat();when(enc){formats[0]->b.putShort((v*32768).toInt().toShort());formats[1]->{val a=(v*8388608).toInt();b.put(a.toByte());b.put((a shr 8).toByte());b.put((a shr 16).toByte())};formats[2]->b.putInt((v*2147483648.0).toInt() or 0x35);else->b.putFloat(v)}}
        return b.array()
    }
    class Fixture(enc:Int,dither:Boolean=false,enabled:Boolean=true){
        val peq=HeadphonePeqAudioProcessor();val cross=Wave2CrossfeedAudioProcessor()
        var token:Wave2LocalFloatDspAudioProcessor.Authority?=Wave2LocalFloatDspAudioProcessor.Authority(1,"service",2,3,4,5,6,dither)
        var clock=0L;var captures=0;var revokeAt=Int.MAX_VALUE;var resets=0
        val bus=Wave2LocalFloatDspAudioProcessor(peq,cross,{if(++captures==revokeAt)token=null;token},{peq.lastBufferProcessed||cross.lastBufferProcessed},{resets++;peq.resetForLocalBusBypass();cross.resetForLocalBusBypass()},123456L,{clock})
        init{peq.setProfile(listOf(PeqBand(1300f,-6f,1f)),enabled,{token!=null},profileWriteRevision=6L);cross.setEnabled(enabled,.30){token!=null};val f=AudioProcessor.AudioFormat(48000,2,enc);check(bus.configure(f)==f);bus.flush();bus.setObservationActive(true);captures=0}
        fun push(data:ByteArray):ByteArray{val b=ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);bus.queueInput(b);check(!b.hasRemaining());return bytes(bus.getOutput())}
    }
    for(enc in formats){val input=pcm(enc)
        test("$enc transparent byte-exact"){val f=Fixture(enc,true);f.token=null;check(input.contentEquals(f.push(input))&&f.peq.framesProcessed==0L&&f.cross.framesProcessed==0L)}
        test("$enc both children bypass: byte-exact without dither"){check(input.contentEquals(Fixture(enc,true,false).push(input)))}
        test("$enc actual PEQ + crossfeed preserve frame count and publish receipts"){val f=Fixture(enc);val a=f.push(input);check(a.size==input.size&&!a.contentEquals(input));check(f.peq.currentRenderReceipt()?.processedFrames==4096L&&f.cross.isApplied)}
        test("$enc partition invariance"){val whole=Fixture(enc,true);val split=Fixture(enc,true);val at=137*2*width(enc);check(whole.push(input).contentEquals(split.push(input.copyOfRange(0,at))+split.push(input.copyOfRange(at,input.size))))}
        test("$enc revocation after filters discards private DSP output and evidence"){val f=Fixture(enc,true);f.revokeAt=2;check(input.contentEquals(f.push(input))&&f.resets==1&&f.peq.currentRenderReceipt()==null&&!f.cross.isApplied)}
    }
    for(enc in formats.take(2)){val w=width(enc)
        test("$w-byte dither opt-in only when DSP executes"){val silence=ByteArray(20000*w);check(Fixture(enc).push(silence).all{it==0.toByte()}&&Fixture(enc,true).push(silence).any{it!=0.toByte()})}
        test("$w-byte final quantization equals explicit Float32 reference"){val data=pcm(enc);val source=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);val fs=ByteBuffer.allocate(data.size/w*4).order(ByteOrder.LITTLE_ENDIAN);while(source.hasRemaining()){fs.putFloat(if(w==2)source.short/32768f else{val l=source.get().toInt() and 255;val m=source.get().toInt() and 255;val h=source.get().toInt();((h shl 16)or(m shl 8)or l)/8388608f})};val floats=ByteBuffer.wrap(Fixture(C.ENCODING_PCM_FLOAT).push(fs.array())).order(ByteOrder.LITTLE_ENDIAN);val expected=ByteBuffer.allocate(data.size).order(ByteOrder.LITTLE_ENDIAN);while(floats.hasRemaining()){val x=Wave2TpdfQuantizer.roundWithoutDither(floats.float.toDouble(),w*8);if(w==2)expected.putShort(x.toShort())else{expected.put(x.toByte());expected.put((x shr 8).toByte());expected.put((x shr 16).toByte())}};check(Fixture(enc).push(data).contentEquals(expected.array()))}
        test("$w-byte revocation after quantizer discards output"){val f=Fixture(enc,true);f.revokeAt=3;val input=pcm(enc);check(input.contentEquals(f.push(input))&&f.resets==1&&f.peq.currentRenderReceipt()==null)}
    }
    test("float bypass preserves NaN payload and negative zero"){val f=Fixture(C.ENCODING_PCM_FLOAT);f.token=null;val b=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(0x7fc00035).putInt(Int.MIN_VALUE).array();check(f.push(b).contentEquals(b))}
    test("new occurrence resets filter history"){val f=Fixture(formats[0]);f.push(pcm(formats[0]));f.token=f.token!!.copy(mediaEpoch=12);val b=ByteArray(4096);check(f.push(b).contentEquals(Fixture(formats[0]).push(b))&&f.resets==1)}
    test("partial frame rejects without consuming input"){val f=Fixture(formats[1]);val b=ByteBuffer.allocate(5);check(runCatching{f.bus.queueInput(b)}.isFailure&&b.position()==0)}
    test("TPDF defaults off; persistence and revision identity"){val c=Context();val s=HeadphoneProfileStore(c);check(!s.state.value.tpdfEnabled);val peqRevision=s.state.value.processingWriteRevision;val a=s.state.value.localDspWriteRevision;s.setTpdfEnabled(true);check(s.state.value.processingWriteRevision==peqRevision);val b=s.state.value.localDspWriteRevision;check(b>a&&HeadphoneProfileStore(c).state.value.tpdfEnabled);s.setTpdfEnabled(true);check(s.state.value.localDspWriteRevision==b);s.setTpdfEnabled(false);check(!HeadphoneProfileStore(c).state.value.tpdfEnabled&&s.state.value.localDspWriteRevision>b)}
    test("crossfeed A-B-A never reuses profile revision"){val s=HeadphoneProfileStore(Context());val a=s.state.value.localDspWriteRevision;s.setCrossfeedEnabled(true);val b=s.state.value.localDspWriteRevision;s.setCrossfeedEnabled(false);check(b>a&&s.state.value.localDspWriteRevision>b)}
    test("next configure does not mutate old format before flush"){val f=Fixture(formats[0]);val old=pcm(formats[0]);check(f.bus.configure(AudioProcessor.AudioFormat(96000,2,formats[1])).encoding==formats[1]);check(f.push(old).size==old.size);f.bus.flush();val next=pcm(formats[1]);check(f.push(next).size==next.size)}
    test("TPDF receipt counts actual quantized frames and exact profile") {
        val f=Fixture(formats[0],true);check(f.bus.currentQuantizationReceipt()==null)
        f.push(pcm(formats[0]));val first=checkNotNull(f.bus.currentQuantizationReceipt())
        check(first.frames==4096L && first.authority==f.token && first.targetBits==16 && first.authority.dither)
        f.push(pcm(formats[0]));check(f.bus.currentQuantizationReceipt()?.frames==8192L)
    }
    test("no dither receipt accurately confirms rounding only") {
        val f=Fixture(formats[1]);f.push(pcm(formats[1]));val r=checkNotNull(f.bus.currentQuantizationReceipt());check(r.targetBits==24&&!r.authority.dither)
    }
    test("no receipt for PCM32, float, or neutral bypass") {
        for(enc in formats.drop(2)){val f=Fixture(enc,true);f.push(pcm(enc));check(f.bus.currentQuantizationReceipt()==null)}
        val f=Fixture(formats[0],true,false);f.push(pcm(formats[0]));check(f.bus.currentQuantizationReceipt()==null)
    }
    test("receipt expires on stale or regressive clock") {
        val f=Fixture(formats[0],true);f.push(pcm(formats[0]));f.clock=2_000_000_001L;check(f.bus.currentQuantizationReceipt()==null)
        f.clock=-1L;check(f.bus.currentQuantizationReceipt()==null)
    }
    test("profile revision change invalidates previous quantization receipt") {
        val f=Fixture(formats[0],true);f.push(pcm(formats[0]));f.token=f.token!!.copy(profileRevision=7,dither=false);check(f.bus.currentQuantizationReceipt()==null)
        f.push(pcm(formats[0]));check(f.bus.currentQuantizationReceipt()?.let{it.frames==4096L&&!it.authority.dither}==true)
    }
    test("pause resume and flush cannot revive a prior receipt") {
        val f=Fixture(formats[0],true);f.push(pcm(formats[0]));f.bus.setObservationActive(false);check(f.bus.currentQuantizationReceipt()==null)
        f.push(pcm(formats[0]));f.bus.setObservationActive(true);check(f.bus.currentQuantizationReceipt()==null)
        f.push(pcm(formats[0]));check(f.bus.currentQuantizationReceipt()?.frames==4096L);f.bus.flush();check(f.bus.currentQuantizationReceipt()==null)
    }
    test("revocation after quantizer clears evidence") {
        val f=Fixture(formats[0],true);f.push(pcm(formats[0]));f.revokeAt=f.captures+3;f.push(pcm(formats[0]));check(f.bus.currentQuantizationReceipt()==null)
    }
    test("failed buffer revokes prior quantization proof") {
        val f=Fixture(formats[0],true);f.push(pcm(formats[0]));check(f.bus.currentQuantizationReceipt()!=null)
        check(runCatching{f.bus.queueInput(ByteBuffer.allocate(3))}.isFailure)
        check(f.bus.currentQuantizationReceipt()==null)
    }
    for (enc in formats) test("$enc crossfeed receipt independent of quantization") {
        val f=Fixture(enc,true);check(f.bus.currentCrossfeedReceipt()==null)
        f.push(pcm(enc));val r=checkNotNull(f.bus.currentCrossfeedReceipt())
        check(r.authority==f.token&&r.frames==4096L&&r.targetAmount==.30&&r.sampleRateHz==48000)
        f.push(pcm(enc));check(f.bus.currentCrossfeedReceipt()?.frames==8192L)
    }
    test("crossfeed receipt distinguishes transition from settled amount") {
        val f=Fixture(formats[0]);f.push(pcm(formats[0]));f.token=f.token!!.copy(profileRevision=7)
        f.cross.setEnabled(true,.10){f.token!=null}
        val data=pcm(formats[0]);f.push(data.copyOfRange(0,4));val r=checkNotNull(f.bus.currentCrossfeedReceipt())
        check(r.authority.profileRevision==7L&&r.targetAmount==.10&&!r.settled&&r.frames==1L)
        repeat(2){f.push(data)};check(f.bus.currentCrossfeedReceipt()?.settled==true)
    }
    test("crossfeed receipt expires, revokes, and cannot revive after pause") {
        val f=Fixture(formats[0]);f.push(pcm(formats[0]));check(f.bus.currentCrossfeedReceipt()!=null)
        f.clock=2_000_000_001L;check(f.bus.currentCrossfeedReceipt()==null)
        f.clock=0L;f.bus.setObservationActive(false);f.bus.setObservationActive(true);check(f.bus.currentCrossfeedReceipt()==null)
        f.push(pcm(formats[0]));f.token=f.token!!.copy(profileRevision=9);check(f.bus.currentCrossfeedReceipt()==null)
        f.push(pcm(formats[0]));f.bus.flush();check(f.bus.currentCrossfeedReceipt()==null)
    }
    test("crossfeed-disabled PEQ-only bus never publishes crossfeed receipt") {
        val f=Fixture(formats[0]);f.push(pcm(formats[0]));check(f.bus.currentCrossfeedReceipt()!=null)
        f.token=f.token!!.copy(profileRevision=9);f.cross.setEnabled(false,.30){true};f.push(pcm(formats[0]));check(f.bus.currentCrossfeedReceipt()==null&&f.bus.currentQuantizationReceipt()!=null)
    }
    test("revoked or malformed buffer clears crossfeed receipt") {
        val f=Fixture(formats[0]);f.push(pcm(formats[0]));check(f.bus.currentCrossfeedReceipt()!=null)
        f.revokeAt=f.captures+2;f.push(pcm(formats[0]));check(f.bus.currentCrossfeedReceipt()==null)
        val g=Fixture(formats[0]);g.push(pcm(formats[0]));check(runCatching{g.bus.queueInput(ByteBuffer.allocate(3))}.isFailure&&g.bus.currentCrossfeedReceipt()==null)
    }
    println("R27.28 FLOAT BUS $n/$n PASS (actual PEQ/store/crossfeed/quantizer, host stubs)")
}
