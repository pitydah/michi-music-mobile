package org.michimusic.player
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import org.michimusic.core.models.Track
import org.michimusic.player.wave2.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Production gain/tap/bus; Media3 and PEQ stand-ins, not Android runtime. */
fun main() {
    var passed = 0
    fun test(name: String, body: () -> Unit) { body(); passed++; println("PASS $name") }
    fun bytes(buffer: ByteBuffer) = ByteArray(buffer.remaining()).also { buffer.get(it) }
    fun pcm16(vararg v: Int) = ByteBuffer.allocate(v.size*2).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putShort(it.toShort()) }; flip() }
    fun pcm24(vararg v: Int) = ByteBuffer.allocate(v.size*3).apply { v.forEach { put(it.toByte()); put((it shr 8).toByte()); put((it shr 16).toByte()) }; flip() }
    fun pcm32(vararg v: Int) = ByteBuffer.allocate(v.size*4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putInt(it) }; flip() }
    fun floats(vararg v: Float) = ByteBuffer.allocate(v.size*4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putFloat(it) }; flip() }
    class Multiplier : BaseAudioProcessor(), Wave2DoublePcmStage {
        var factor = 1f; var duringRender: () -> Unit = {}
        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat) = inputAudioFormat
        override fun onFlush() = Unit
        override fun queueLocalDouble(input: ByteBuffer) {
            val out = replaceOutputBuffer(input.remaining()).order(ByteOrder.LITTLE_ENDIAN)
            input.order(ByteOrder.LITTLE_ENDIAN)
            while (input.hasRemaining()) out.putDouble(input.double * factor)
            out.flip(); duringRender()
        }
        override fun queueInput(inputBuffer: ByteBuffer) {
            val out = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.LITTLE_ENDIAN)
            if (factor == 1f) out.put(inputBuffer) else {
                check(inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
                val source=inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                while(source.hasRemaining()) out.putFloat(source.float*factor)
            }
            out.flip(); duringRender()
        }
    }
    class Fixture(encoding: Int = C.ENCODING_PCM_16BIT, db: Float = 0f, factor: Float = 1f, local: Boolean = true, dither: Boolean = false, target: Int = 0) {
        val gain=ReplayGainAudioProcessor(); val tap=RtpPcmAudioTap()
        val filter=Multiplier().apply { this.factor=factor }; val cross=Wave2CrossfeedAudioProcessor()
        var authority=if(local) Wave2LocalFloatDspAudioProcessor.Authority(1,"service",2,3,4,5,6,dither,target) else null
        val bus=Wave2LocalFloatDspAudioProcessor(filter,cross,{authority?.takeUnless{tap.isEnabled}}, {filter.factor!=1f||cross.lastBufferProcessed},{cross.resetForLocalBusBypass()},123L,upstream=Wave2PlaybackDspUpstream(gain,tap))
        init { gain.onSongChanged(Track(replayGainTrack=db));gain.configure(ReplayGainMode.TRACK,ReplayGainPreAmp());tap.beginMediaEpoch(2);bus.configure(AudioProcessor.AudioFormat(48000,2,encoding));bus.flush();bus.setObservationActive(true) }
        fun push(b:ByteBuffer):ByteBuffer { bus.queueInput(b);check(!b.hasRemaining());return bus.getOutput().order(ByteOrder.LITTLE_ENDIAN) }
    }
    val half=(-20.0*kotlin.math.log10(2.0)).toFloat()
    test("PCM16 fractional gain preserved before filter") { val f=Fixture(db=half,factor=2f);check(f.push(pcm16(1,-1,3,-3)).asShortBuffer().let{it.get().toInt()==1&&it.get().toInt()==-1&&it.get().toInt()==3&&it.get().toInt()==-3});check(f.gain.currentRenderReceipt()?.processedFrames==2L) }
    test("PCM24 fractional gain preserved before filter") { val f=Fixture(C.ENCODING_PCM_24BIT,half,2f);val data=bytes(pcm24(1,-1,3,-3));check(bytes(f.push(ByteBuffer.wrap(data))).contentEquals(data)) }
    test("gain only is not bypassed") {val f=Fixture(db=half);val out=f.push(pcm16(1000,-1000));check(out.short.toInt()==500&&out.short.toInt()==-500);check(f.bus.currentQuantizationReceipt()?.frames==1L)}
    test("Float32 gain remains float") {val f=Fixture(C.ENCODING_PCM_FLOAT,half);check(abs(f.push(floats(.5f,-.5f)).float-.25f)<1e-7f)}
    test("unity with dither enabled stays byte-exact") {val f=Fixture(dither=true);val data=bytes(pcm16(1,-1,32767,-32768));check(bytes(f.push(ByteBuffer.wrap(data))).contentEquals(data));check(f.bus.currentQuantizationReceipt()==null)}
    test("Float32 unity preserves NaN payload and negative zero") {val f=Fixture(C.ENCODING_PCM_FLOAT);val data=bytes(pcm32(0x7fc00035,Int.MIN_VALUE));check(bytes(f.push(ByteBuffer.wrap(data))).contentEquals(data))}
    test("PCM32 Double unity preserves low bits") {val f=Fixture(C.ENCODING_PCM_32BIT);val data=bytes(pcm32(0x23456735,-123456789));check(bytes(f.push(ByteBuffer.wrap(data))).contentEquals(data))}
    test("PCM32 half-gain then boost preserves sub-LSB and high magnitude") {
        val f=Fixture(C.ENCODING_PCM_32BIT,half,2f)
        val data=bytes(pcm32(1,-1,0x30000001,-0x30000001))
        check(bytes(f.push(ByteBuffer.wrap(data))).contentEquals(data))
    }
    test("ordinary route applies gain once") {val f=Fixture(db=half,local=false);val out=f.push(pcm16(1000,-1000));check(out.short.toInt()==500&&out.short.toInt()==-500)}
    test("RTP sends legacy gain and mutes local PCM") {val f=Fixture(db=half);var sent:ByteArray?=null;f.tap.startSender{sent=it};check(bytes(f.push(pcm16(1000,-1000))).all{it==0.toByte()});check(sent!!.contentEquals(bytes(pcm16(500,-500))))}
    test("local tap publishes format without delivering RTP") {val f=Fixture(db=half);f.tap.pcmChunkListener={error("unexpected sender")};f.push(pcm16(1000,-1000));check(f.tap.formatReceipts.value.format?.bitDepth==16)}
    test("gain revision revoked during filter discards output and proof") {val f=Fixture(db=half,factor=2f);f.filter.duringRender={f.gain.setDspPreampDb(-3f)};val input=pcm16(1000,-1000);check(runCatching{f.bus.queueInput(input)}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.LocalGainAuthorizationRevoked);check(input.position()==0&&!f.bus.getOutput().hasRemaining()&&f.gain.currentRenderReceipt()==null)}
    test("RTP activation during filter cannot leak raw or DSP PCM") {val f=Fixture(db=half,factor=2f);var sends=0;f.filter.duringRender={f.tap.startSender{sends++}};val input=pcm16(1000,-1000);check(runCatching{f.bus.queueInput(input)}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.LocalGainAuthorizationRevoked);check(sends==0&&input.position()==0&&!f.bus.getOutput().hasRemaining())}
    test("revocation before buffer retains ordinary gain once") {val f=Fixture(db=half,factor=2f);f.push(pcm16(1000,-1000));f.authority=null;val out=f.push(pcm16(1000,-1000));check(out.short.toInt()==500&&out.short.toInt()==-500)}
    test("configure and flush propagate to children") {val f=Fixture(db=half);f.push(pcm16(1000,-1000));f.bus.configure(AudioProcessor.AudioFormat(96000,2,C.ENCODING_PCM_24BIT));f.bus.flush();check(f.push(pcm24(1000,-1000)).remaining()==6);check(f.tap.formatReceipts.value.format?.sampleRate==96000)}
    test("SRC consumes gain before conversion and drains") {val f=Fixture(db=half,target=96000);val first=f.push(pcm16(*IntArray(512){1000})).remaining();f.bus.queueEndOfStream();check(first+f.bus.getOutput().remaining()==2048);check(f.gain.currentRenderReceipt()?.processedFrames==256L)}
    test("Float32 source bytes immutable") {val f=Fixture(C.ENCODING_PCM_FLOAT,half);val input=floats(.5f,-.5f);val original=bytes(input.duplicate());f.push(input);input.rewind();check(bytes(input).contentEquals(original))}
    class Real32(val target: Int = 0, val dither: Boolean = false, val db: Float = half, val enable: Boolean = true) {
        val gain = ReplayGainAudioProcessor(); val tap = RtpPcmAudioTap()
        val eq = HeadphonePeqAudioProcessor(); val cross = Wave2CrossfeedAudioProcessor()
        var owner: Wave2LocalFloatDspAudioProcessor.Authority? = Wave2LocalFloatDspAudioProcessor.Authority(1,"service",2,3,4,5,6,dither,target)
        val bus = Wave2LocalFloatDspAudioProcessor(eq,cross,{owner?.takeUnless { tap.isEnabled }},
            {eq.lastBufferProcessed || cross.lastBufferProcessed},{eq.resetForLocalBusBypass();cross.resetForLocalBusBypass()},123L,
            upstream=Wave2PlaybackDspUpstream(gain,tap))
        init {
            eq.setProfile(listOf(PeqBand(1300f,-3f,1f)),enable,{owner!=null},profileWriteRevision=1L)
            cross.setEnabled(enable,.15){owner!=null}
            gain.onSongChanged(Track(replayGainTrack=db));gain.configure(ReplayGainMode.TRACK,ReplayGainPreAmp())
            tap.beginMediaEpoch(2);bus.configure(AudioProcessor.AudioFormat(48000,2,C.ENCODING_PCM_32BIT));bus.flush();bus.setObservationActive(true)
        }
        fun push(data: ByteArray): ByteArray { val b=ByteBuffer.wrap(data);bus.queueInput(b);check(!b.hasRemaining());return bytes(bus.getOutput()) }
        fun eos(): ByteArray { bus.queueEndOfStream();return bytes(bus.getOutput()) }
    }
    val pattern = bytes(pcm32(*IntArray(2048){i -> (kotlin.math.sin(i*.017)*0x70000000).toInt() or 1}))
    test("PCM32 actual PEQ crossfeed and gain process exactly once") {
        val f=Real32(dither=true);val output=f.push(pattern)
        check(output.size==pattern.size&&!output.contentEquals(pattern))
        check(f.eq.currentRenderReceipt()?.processedFrames==1024L && f.cross.isApplied && f.gain.currentRenderReceipt()?.processedFrames==1024L)
        check(f.bus.currentQuantizationReceipt()?.let{it.targetBits==32 && !it.ditherApplied && it.frames==1024L}==true)
    }
    test("PCM32 actual PEQ/crossfeed partition invariant") {
        val f=Real32();val g=Real32();val cut=137*8
        check(f.push(pattern).contentEquals(g.push(pattern.copyOfRange(0,cut))+g.push(pattern.copyOfRange(cut,pattern.size))))
    }
    test("PCM32 dither request does not change final output") {check(Real32(dither=true).push(pattern).contentEquals(Real32(dither=false).push(pattern)))}
    test("PCM32 native unity exact bypass no quantization receipt") {
        val f=Real32(dither=true,db=0f,enable=false);check(f.push(pattern).contentEquals(pattern)&&f.bus.currentQuantizationReceipt()==null)
    }
    test("PCM32 SRC with full processing exact frame count and tail receipt") {
        val f=Real32(96000,true);val a=f.push(pattern);val b=f.eos();check(a.size+b.size==2*pattern.size)
        check(f.bus.currentSrcReceipt()?.outputFrames==2048L)
        check(f.bus.currentQuantizationReceipt()?.let{it.frames==2048L && !it.ditherApplied}==true)
    }
    test("PCM32 SRC partition invariant with actual filters") {
        val f=Real32(96000);val g=Real32(96000);val cut=137*8
        check((f.push(pattern)+f.eos()).contentEquals(g.push(pattern.copyOfRange(0,cut))+g.push(pattern.copyOfRange(cut,pattern.size))+g.eos()))
    }
    test("PCM32 final saturation counted; no hidden intermediate clip") {
        val f=Fixture(C.ENCODING_PCM_32BIT,0f,2f);val out=f.push(pcm32(Int.MAX_VALUE,Int.MIN_VALUE))
        check(out.int==Int.MAX_VALUE&&out.int==Int.MIN_VALUE)
        check(f.bus.currentQuantizationReceipt()?.overRangeSamples==2L)
    }
    test("PCM32 low bits survive actual crossfeed on equal stereo signal") {
        val f=Real32(db=0f,enable=false);f.cross.setEnabled(true,.3){true}
        val data=bytes(pcm32(0x30000001,0x30000001,-0x30000001,-0x30000001))
        check(f.push(data).contentEquals(data) && f.cross.isApplied)
    }
    test("PCM32 gain revocation during filter rejects scratch") {
        val f=Fixture(C.ENCODING_PCM_32BIT,half,2f);f.filter.duringRender={f.gain.setDspPreampDb(-3f)};val input=pcm32(1000,-1000)
        check(runCatching{f.bus.queueInput(input)}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.LocalGainAuthorizationRevoked)
        check(input.position()==0&&!f.bus.getOutput().hasRemaining()&&f.gain.currentRenderReceipt()==null)
    }
    test("PCM32 revoked SRC EOS cannot emit stale tail") {
        val f=Real32(96000);f.push(pattern);f.owner=null;check(runCatching{f.eos()}.exceptionOrNull() is Wave2LocalFloatDspAudioProcessor.SrcAuthorizationRevoked)
        check(f.bus.currentSrcReceipt()==null&&f.bus.currentQuantizationReceipt()==null)
    }
    println("R27.41 UNIFIED DSP $passed/$passed PASS (host, actual PEQ for PCM32 cases)")
}
