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
    fun test(name:String,block:()->Unit){block();n++;println("PASS R27.31 SRC $name")}
    fun bytes(b:ByteBuffer)=ByteArray(b.remaining()).also { b.get(it) }
    fun pcm(bits:Int,frames:Int):ByteArray {
        val b=ByteBuffer.allocate(frames*2*bits/8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames*2){i-> val x=(sin(i*.019)*.65*(if(bits==16)32768 else 8388608)).toInt()
            if(bits==16)b.putShort(x.toShort())else{b.put(x.toByte());b.put((x shr 8).toByte());b.put((x shr 16).toByte())}}
        return b.array()
    }
    class Fixture(val bits:Int=16,val rate:Int=44100,target:Int=96000,val dither:Boolean=false,
        enabled:Boolean=false,initialAuthority:Boolean=true, val encoding:Int=if(bits==16)C.ENCODING_PCM_16BIT else C.ENCODING_PCM_24BIT,
        scoped:Boolean=false) {
        val peq=HeadphonePeqAudioProcessor(); val cross=Wave2CrossfeedAudioProcessor()
        var a:Wave2LocalFloatDspAudioProcessor.Authority?=if(initialAuthority)Wave2LocalFloatDspAudioProcessor.Authority(1,"service",2,3,4,5,6,dither,target)else null
        var period: Wave2LocalFloatDspAudioProcessor.RendererPeriod? = null
        val allowedSources = mutableSetOf("A", "B")
        var clock=0L;var captures=0;var revokeAt=Int.MAX_VALUE
        val bus=Wave2LocalFloatDspAudioProcessor(peq,cross,{if(++captures==revokeAt)a=null;a},
            {peq.lastBufferProcessed||cross.lastBufferProcessed},{peq.resetForLocalBusBypass();cross.resetForLocalBusBypass()},123L,{clock},captureRendererPeriod={period},
            authorizeRendererSource=if(scoped) { id,key -> id==key && key in allowedSources } else null)
        fun bind(id:String) {
            val auth=checkNotNull(a)
            period=Wave2LocalFloatDspAudioProcessor.RendererPeriod(auth.sessionId,auth.mediaEpoch,id)
            if (!scoped) bus.setRendererProcessingPeriod(id)
        }
        fun boundary(id:String="B", compatible:Boolean=true) {
            val old=checkNotNull(period).periodId
            bus.markRendererSourceBoundary(compatible,old,id)
            a=a!!.copy(mediaEpoch=a!!.mediaEpoch+1)
            bind(id)
        }
        val input=AudioProcessor.AudioFormat(rate,2,encoding)
        val output:AudioProcessor.AudioFormat
        init {peq.setProfile(listOf(PeqBand(1200f,-6f,1f)),enabled,{a!=null});cross.setEnabled(enabled,.15){a!=null}
            output=bus.configure(input);bus.flush();bus.setObservationActive(true);captures=0}
        fun push(data:ByteArray):ByteArray {val input=ByteBuffer.wrap(data);bus.queueInput(input);check(!input.hasRemaining());return bytes(bus.getOutput())}
        fun eos():ByteArray {bus.queueEndOfStream();return bytes(bus.getOutput())}
        fun revoke(data:ByteArray){val input=ByteBuffer.wrap(data);check(runCatching{bus.queueInput(input)}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked);check(bus.getOutput().remaining()==0);check(bus.currentSrcReceipt()==null)}
    }
    for(bits in listOf(16,24)) {
        val input=pcm(bits,2048);val width=bits/8*2
        test("$bits-bit explicit negotiate 44100→96000 with exact EOS count") {val f=Fixture(bits);check(f.output.sampleRate==96000&&f.output.encoding==f.input.encoding);val a=f.push(input)+f.eos();check(a.size==((2048L*96000+22050)/44100).toInt()*width);val r=checkNotNull(f.bus.currentSrcReceipt());check(r.inputRateHz==44100&&r.outputRateHz==96000&&r.outputFrames==a.size.toLong()/width);check(f.bus.currentQuantizationReceipt()?.frames==r.outputFrames)}
        test("$bits-bit split input, dither and EOS are byte invariant") {val a=Fixture(bits,dither=true,enabled=true);val b=Fixture(bits,dither=true,enabled=true);val cut=157*width;check((a.push(input)+a.eos()).contentEquals(b.push(input.copyOfRange(0,cut))+b.push(input.copyOfRange(cut,input.size))+b.eos()))}
        test("$bits-bit short clip produces no early output, complete EOS") {val f=Fixture(bits);check(f.push(pcm(bits,5)).isEmpty());val tail=f.eos();check(tail.size==11*width&&f.bus.currentSrcReceipt()?.outputFrames==11L)}
        test("$bits-bit same-rate request is byte exact, no SRC/quantization") {val f=Fixture(bits,target=44100,dither=true);check(f.output==f.input);check(f.push(input).contentEquals(input));check(f.eos().isEmpty()&&f.bus.currentSrcReceipt()==null&&f.bus.currentQuantizationReceipt()==null)}
        test("$bits-bit downsampling 96000→44100 EOS count") {val f=Fixture(bits,96000,44100);check((f.push(input)+f.eos()).size==((2048L*44100+48000)/96000).toInt()*width)}
        test("$bits-bit route epoch revocation fails closed rather than source-rate bypass") {val f=Fixture(bits);f.push(input);f.a=f.a!!.copy(routeGeneration=8);f.revoke(input)}
        test("$bits-bit same-generation route ID change fails closed") {val f=Fixture(bits);f.push(input);f.a=f.a!!.copy(routeId=12345);f.revoke(input)}
        test("$bits-bit changed profile rejects delayed EOS tail") {val f=Fixture(bits);f.push(input);f.a=f.a!!.copy(profileRevision=f.a!!.profileRevision+1);check(runCatching{f.eos()}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked);check(f.bus.getOutput().remaining()==0&&f.bus.currentSrcReceipt()==null)}
        test("$bits-bit owner/transparent revocation before EOS rejects tail") {val f=Fixture(bits);f.push(input);f.a=null;check(runCatching{f.eos()}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked);check(f.bus.getOutput().remaining()==0&&f.bus.currentSrcReceipt()==null)}
        test("$bits-bit revoked during processing emits no mismatched frames") {val f=Fixture(bits);f.revokeAt=3;f.revoke(input)}
    }
    test("future configure does not alter old output until flush") {val f=Fixture();val data=pcm(16,2048);val first=f.push(data);check(first.isNotEmpty());val next=AudioProcessor.AudioFormat(48000,2,C.ENCODING_PCM_16BIT);check(f.bus.configure(next).sampleRate==96000);val more=f.push(data);check(more.isNotEmpty());f.eos();f.bus.flush();check(f.push(data).isNotEmpty());check(f.bus.currentSrcReceipt()?.inputRateHz==48000)}
    test("changed target while old sink negotiated rejects old rate") {val f=Fixture();f.a=f.a!!.copy(srcTargetHz=48000);f.revoke(pcm(16,512));check(f.bus.configure(f.input).sampleRate==48000);f.bus.flush();check(f.push(pcm(16,512)).isNotEmpty())}
    test("stale receipt and pause clear SRC frames without reviving prior proof") {val f=Fixture();val data=pcm(16,2048);val first=f.push(data);check(f.bus.currentSrcReceipt()?.outputFrames==first.size.toLong()/4);f.clock=2_000_000_001L;check(f.bus.currentSrcReceipt()==null);f.bus.setObservationActive(false);f.push(data);f.bus.setObservationActive(true);val third=f.push(data);check(f.bus.currentSrcReceipt()?.outputFrames==third.size.toLong()/4)}
    test("new track without flush is rejected rather than silently losing sinc history") {val f=Fixture();f.push(pcm(16,512));f.a=f.a!!.copy(mediaEpoch=3);f.revoke(pcm(16,512));f.bus.flush();check(f.push(pcm(16,512)).isNotEmpty())}
    test("old track EOS tail cannot be attributed to the next occurrence") {val f=Fixture();f.push(pcm(16,512));f.a=f.a!!.copy(mediaEpoch=33);check(runCatching{f.eos()}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked);check(f.bus.currentSrcReceipt()==null&&f.bus.getOutput().remaining()==0)}
    test("confirmed renderer boundary drains exact old SRC tail without successor receipt") {
        val ref=Fixture(); val f=Fixture(); val data=pcm(16,512)
        check(f.push(data).contentEquals(ref.push(data)))
        f.bus.markRendererSourceBoundary(); f.a=f.a!!.copy(mediaEpoch=3)
        check(f.eos().contentEquals(ref.eos()))
        check(f.bus.currentSrcReceipt()==null&&f.bus.currentQuantizationReceipt()==null)
        f.bus.flush(); check(f.push(data).isNotEmpty()); check(f.bus.currentSrcReceipt()?.authority?.mediaEpoch==3L)
    }
    test("renderer boundary does not authorize different route or profile") {
        for (change in listOf<(Wave2LocalFloatDspAudioProcessor.Authority)->Wave2LocalFloatDspAudioProcessor.Authority>(
                {it.copy(mediaEpoch=3,routeId=88)},{it.copy(mediaEpoch=3,profileRevision=7)},
                {it.copy(mediaEpoch=4)})) {
            val f=Fixture(); f.push(pcm(16,512)); f.bus.markRendererSourceBoundary(); f.a=change(f.a!!)
            check(runCatching{f.eos()}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked)
            check(f.bus.currentSrcReceipt()==null&&f.bus.getOutput().remaining()==0)
        }
    }
    test("destructive discontinuity cancels old SRC tail authorization") {
        val f=Fixture(); f.push(pcm(16,512)); f.bus.markRendererSourceBoundary()
        f.bus.discardRendererSourceBoundary(); f.a=f.a!!.copy(mediaEpoch=3)
        check(runCatching{f.eos()}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked)
    }
    // The same converter must produce the same bytes across a qualified
    // content drain as across an ordinary partition of the concatenated PCM.
    for (bits in listOf(16,24)) for (rate in listOf(44100,96000)) for (dither in listOf(false,true)) {
        test("$bits/$rate carry keeps sinc phase and dither: $dither") {
            val target=if(rate==44100)96000 else 44100
            val a=Fixture(bits,rate,target,dither); val ref=Fixture(bits,rate,target,dither)
            val first=pcm(bits,517); val second=pcm(bits,721)
            a.bind("A"); val prefix=a.push(first)
            a.bus.configure(a.input) // identical pending configuration
            a.boundary()
            check(a.bus.armRendererTimestampContinuity())
            check(a.bus.rendererCarryDeferredUs()>0 && a.bus.rendererCarryMixedFrames()>0)
            check(a.eos().isEmpty()); check(a.bus.armRendererTimestampContinuity())
            a.bus.flush()
            val actual=prefix+a.push(second)+a.eos()
            val expected=ref.push(first+second)+ref.eos()
            check(actual.contentEquals(expected)) { "sinc phase or history reset" }
        }
    }
    for (bits in listOf(16,24)) for (dither in listOf(false,true)) {
        test("$bits-bit scoped carry with Main delayed, dither=$dither") {
            val f=Fixture(bits,dither=dither,scoped=true); val ref=Fixture(bits,dither=dither)
            val first=pcm(bits,517); val second=pcm(bits,721)
            f.bind("A"); f.bus.setRendererProcessingPeriod("A","A"); f.bus.commitRendererGainSource("A","A")
            val prefix=f.push(first); check(f.bus.currentSrcReceipt()?.authority?.mediaEpoch==2L)
            f.bus.markRendererSourceBoundary(true,"A","B"); f.bus.setRendererProcessingPeriod("B","B")
            check(f.bus.armRendererTimestampContinuity()); check(f.eos().isEmpty()); f.bus.flush()
            f.bus.commitRendererGainSource("B","B")
            val middle=f.push(second.copyOfRange(0,400*(bits/8)*2)); check(f.bus.currentSrcReceipt()==null)
            f.a=f.a!!.copy(mediaEpoch=3); f.bind("B"); f.bus.setRendererProcessingPeriod("B","B")
            val rest=f.push(second.copyOfRange(400*(bits/8)*2,second.size))+f.eos()
            check((prefix+middle+rest).contentEquals(ref.push(first+second)+ref.eos()))
            check(f.bus.currentSrcReceipt()?.authority?.mediaEpoch==3L)
        }
    }
    test("scoped carry rejects loss of successor permission before commit") {
        val f=Fixture(scoped=true); f.bind("A"); f.bus.setRendererProcessingPeriod("A","A"); f.bus.commitRendererGainSource("A","A")
        f.push(pcm(16,517)); f.bus.markRendererSourceBoundary(true,"A","B"); f.bus.setRendererProcessingPeriod("B","B")
        check(f.bus.armRendererTimestampContinuity()); f.eos(); f.allowedSources.remove("B")
        check(runCatching { f.bus.flush() }.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked)
        check(f.bus.currentSrcReceipt()==null)
    }
    test("mixed history suppresses receipt without dropping the prefix") {
        val f=Fixture(); f.bind("A"); f.push(pcm(16,517)); f.boundary()
        check(f.bus.armRendererTimestampContinuity()); f.eos(); f.bus.flush()
        f.push(pcm(16,70)); check(f.bus.currentSrcReceipt()==null)
        f.push(pcm(16,512)); f.push(pcm(16,512)); check(f.bus.currentSrcReceipt()?.authority?.mediaEpoch==3L)
    }
    for (bits in listOf(16,24)) for (dither in listOf(false,true)) {
        test("active PEQ and crossfeed $bits/$dither carry post-DSP SRC across boundary") {
            val f=Fixture(bits,dither=dither,enabled=true)
            f.bind("A"); val first=f.push(pcm(bits,517))
            check(f.peq.lastBufferProcessed && f.cross.lastBufferProcessed)
            f.boundary(); check(f.bus.armRendererTimestampContinuity())
            check(f.eos().isEmpty()); f.bus.flush()
            check(f.bus.currentQuantizationReceipt()==null && f.bus.currentCrossfeedReceipt()==null)
            val second=f.push(pcm(bits,721)); val tail=f.eos()
            val frames=(517L+721L)*96000L
            check((first.size+second.size+tail.size).toLong()==((frames+22050L)/44100L)*(bits/8*2))
        }
    }
    test("unconsumed boundary cannot be overwritten") {
        val f=Fixture(); f.bind("A"); f.push(pcm(16,512)); f.boundary()
        check(runCatching { f.bus.markRendererSourceBoundary(true,"B","C") }.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked)
    }
    test("same UID different complete period must not authorize carry") {
        val f=Fixture(); f.bind("A"); f.push(pcm(16,512)); f.boundary()
        f.period=f.period!!.copy(periodId="wrong-window-sequence")
        check(!f.bus.armRendererTimestampContinuity())
    }
    test("unbound predecessor or ambiguous successor cannot carry") {
        val f=Fixture(); f.push(pcm(16,512)); f.bind("A"); f.boundary(); check(!f.bus.armRendererTimestampContinuity())
        val g=Fixture(); g.bind("A"); g.push(pcm(16,512)); g.boundary(compatible=false); check(!g.bus.armRendererTimestampContinuity())
    }
    test("post-arm revocation aborts before EOS/flush") {
        val f=Fixture(); f.bind("A"); f.push(pcm(16,512)); f.boundary()
        check(f.bus.armRendererTimestampContinuity()); f.period=null
        check(runCatching{f.eos()}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked)
        val g=Fixture(); g.bind("A"); g.push(pcm(16,512)); g.boundary(); check(g.bus.armRendererTimestampContinuity())
        g.eos(); g.a=g.a!!.copy(profileRevision=99)
        check(runCatching{g.bus.flush()}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked)
    }
    test("successor period must remain bound after flush until history retires") {
        val f=Fixture(); f.bind("A"); f.push(pcm(16,512)); f.boundary(); check(f.bus.armRendererTimestampContinuity())
        f.eos(); f.bus.flush(); f.period=null
        check(runCatching{f.push(pcm(16,512))}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked)
        check(f.bus.getOutput().remaining()==0 && f.bus.currentSrcReceipt()==null)
    }
    test("destructive flush revokes an armed carry and starts a new sinc run") {
        val f=Fixture(); f.bind("A"); f.push(pcm(16,512)); f.boundary(); check(f.bus.armRendererTimestampContinuity())
        f.eos(); f.bus.discardRendererSourceBoundary(); f.bus.flush()
        val data=pcm(16,733); val ref=Fixture()
        check((f.push(data)+f.eos()).contentEquals(ref.push(data)+ref.eos()))
    }
    test("malformed buffer on negotiated SRC is typed output failure, not file corruption") {val f=Fixture();f.push(pcm(16,512));val data=ByteBuffer.allocate(3);check(runCatching{f.bus.queueInput(data)}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcOutputFailure);check(data.position()==0&&f.bus.currentSrcReceipt()==null)}
    test("new AudioTrack observation same topology does not force SRC renegotiation") {val f=Fixture();f.push(pcm(16,512));f.a=f.a!!.copy(observedAtMs=99);check(f.push(pcm(16,512)).isNotEmpty())}
    test("PCM32 not silently converted to Float32 for SRC") {val f=Fixture(32,target=44100,encoding=C.ENCODING_PCM_32BIT);val data=ByteArray(128){it.toByte()};check(f.output==f.input&&f.push(data).contentEquals(data)&&f.bus.currentSrcReceipt()==null)}
    test("PCM Float32 not given hidden integer quantization") {val f=Fixture(32,target=44100,encoding=C.ENCODING_PCM_FLOAT);val data=ByteArray(128);check(f.output==f.input&&f.push(data).contentEquals(data)&&f.bus.currentSrcReceipt()==null)}
    test("absent authority during negotiation preserves original rate") {val f=Fixture(initialAuthority=false);check(f.output==f.input);val data=pcm(16,512);check(f.push(data).contentEquals(data))}
    test("invalid opt-in rate cannot mutate profile; saved setting changes bus revision only") {val c=Context();val store=HeadphoneProfileStore(c);val p=store.state.value;check(p.srcTargetHz==0);store.setSrcTargetHz(123);check(store.state.value==p);store.setSrcTargetHz(96000);check(store.state.value.srcTargetHz==96000&&store.state.value.localDspWriteRevision>p.localDspWriteRevision&&store.state.value.processingWriteRevision==p.processingWriteRevision);check(HeadphoneProfileStore(c).state.value.srcTargetHz==96000);store.setSrcTargetHz(0);check(HeadphoneProfileStore(c).state.value.srcTargetHz==0)}
    for (encoding in listOf(C.ENCODING_PCM_32BIT,C.ENCODING_PCM_FLOAT)) {
        val label=if(encoding==C.ENCODING_PCM_32BIT) "PCM32" else "Float32"
        fun samples(frames:Int,lsb:Int=0):ByteArray {
            val b=ByteBuffer.allocate(frames*8).order(ByteOrder.LITTLE_ENDIAN)
            repeat(frames*2){i->if(encoding==C.ENCODING_PCM_32BIT)b.putInt(0x30000000+lsb) else b.putFloat((sin(i*.07)*.7).toFloat())};return b.array()
        }
        test("$label SRC preserves encoding and complete EOS count") { val f=Fixture(32,encoding=encoding);check(f.output.encoding==encoding&&f.output.sampleRate==96000);val output=f.push(samples(2048))+f.eos();check(output.size==((2048L*96000+22050)/44100).toInt()*8);check(f.bus.currentSrcReceipt()?.outputFrames==output.size.toLong()/8&&f.bus.currentSrcReceipt()?.pcmEncoding==encoding&&f.bus.currentQuantizationReceipt()==null) }
        test("$label partition invariant with opt-in dither ignored") {val a=Fixture(32,dither=true,encoding=encoding);val b=Fixture(32,dither=false,encoding=encoding);val data=samples(2048);val cut=157*8;check((a.push(data)+a.eos()).contentEquals(b.push(data.copyOfRange(0,cut))+b.push(data.copyOfRange(cut,data.size))+b.eos()))}
        test("$label continuous integer/float carry preserves bytes") {
            val f=Fixture(32,encoding=encoding); val ref=Fixture(32,encoding=encoding)
            val a=samples(517); val b=samples(721,1); f.bind("A"); val prefix=f.push(a)
            f.boundary(); check(f.bus.armRendererTimestampContinuity()); check(f.eos().isEmpty()); f.bus.flush()
            check((prefix+f.push(b)+f.eos()).contentEquals(ref.push(a+b)+ref.eos()))
        }
        test("$label short clip drained") {val f=Fixture(32,encoding=encoding);check(f.push(samples(5)).isEmpty());check(f.eos().size==11*8)}
        test("$label downsample exact count") {val f=Fixture(32,96000,44100,encoding=encoding);check((f.push(samples(2048))+f.eos()).size==((2048L*44100+48000)/96000).toInt()*8)}
        test("$label revocation rejects rate mismatch") {val f=Fixture(32,encoding=encoding);f.push(samples(512));f.a=null;f.revoke(samples(512))}
        test("$label EOS revocation") {val f=Fixture(32,encoding=encoding);f.push(samples(512));f.a=null;check(runCatching{f.eos()}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked)}
        test("$label revoked mid-buffer") {val f=Fixture(32,encoding=encoding);f.revokeAt=3;f.revoke(samples(512))}
        if(encoding==C.ENCODING_PCM_32BIT) test("PCM32 one-LSB distinction survives SRC above Float32 precision") {
            val a=Fixture(32,encoding=encoding);val b=Fixture(32,encoding=encoding)
            val x=ByteBuffer.wrap(a.push(samples(2048,0))+a.eos()).order(ByteOrder.LITTLE_ENDIAN)
            val y=ByteBuffer.wrap(b.push(samples(2048,1))+b.eos()).order(ByteOrder.LITTLE_ENDIAN)
            var count=0;while(x.hasRemaining()){if(y.int-x.int==1)count++};check(count>3000){"PCM32 lost low bits: $count"}
        }
        if(encoding==C.ENCODING_PCM_FLOAT) test("Float32 non-finite source rejected without output") {val f=Fixture(32,encoding=encoding);val data=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(Float.NaN).putFloat(0f);data.flip();check(runCatching{f.bus.queueInput(data)}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcOutputFailure);check(f.bus.getOutput().remaining()==0)}
    }
    test("PCM32 interpolation saturation is reported and not TPDF") {
        val f=Fixture(32,encoding=C.ENCODING_PCM_32BIT)
        val b=ByteBuffer.allocate(2048*8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(2048){i->val x=if(i<1024) Int.MIN_VALUE else Int.MAX_VALUE;b.putInt(x);b.putInt(x)}
        f.push(b.array());f.eos();check(checkNotNull(f.bus.currentSrcReceipt()).pcm32SaturatedSamples>0L)
        check(f.bus.currentQuantizationReceipt()==null)
    }
    test("Float32 finite extreme interpolation overflow rejects without PCM") {
        val f=Fixture(32,encoding=C.ENCODING_PCM_FLOAT)
        val b=ByteBuffer.allocate(2048*8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(2048){i->val x=if(i<1024) -Float.MAX_VALUE else Float.MAX_VALUE;b.putFloat(x);b.putFloat(x)}
        check(runCatching{f.push(b.array())}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcOutputFailure)
        check(f.bus.getOutput().remaining()==0&&f.bus.currentSrcReceipt()==null)
    }
    println("R27.32 SRC BUS $n/$n PASS")
}
