package org.michimusic.player.wave2
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

fun main() {
    var n = 0
    fun ok(x:Boolean, label:String) { check(x){label}; n++; println("PASS $label") }
    fun input(x:FloatArray) = ByteBuffer.allocate(x.size*4).order(ByteOrder.LITTLE_ENDIAN).also { b -> x.forEach(b::putFloat); b.flip() }
    fun bytes(b:ByteBuffer)=ByteArray(b.remaining()).also { b.get(it) }
    fun make(bits:Int, channels:Int=2)=Wave2FinalPcmQuantizer(bits,913L).also {
        val f=it.configure(AudioProcessor.AudioFormat(48000,channels,C.ENCODING_PCM_FLOAT))
        check(f.encoding==if(bits==16) C.ENCODING_PCM_16BIT else C.ENCODING_PCM_24BIT);it.flush()
    }
    fun push(q:Wave2FinalPcmQuantizer,x:FloatArray):ByteArray { val b=input(x);q.queueInput(b);check(!b.hasRemaining());return bytes(q.getOutput()) }
    fun value(out:ByteArray,i:Int,bits:Int):Int {val k=i*bits/8;return if(bits==16) ((out[k].toInt() and 255) or (out[k+1].toInt() shl 8)).toShort().toInt() else (out[k].toInt() and 255) or ((out[k+1].toInt() and 255) shl 8) or (out[k+2].toInt() shl 16)}
    for(bits in listOf(16,24)) {
        val samples=FloatArray(16000){i->(kotlin.math.sin(i*.072)*.9).toFloat()}
        val whole=make(bits);val split=make(bits)
        val one=push(whole,samples);val two=push(split,samples.copyOfRange(0,248))+push(split,samples.copyOfRange(248,samples.size))
        ok(one.contentEquals(two),"$bits partition-independent PRNG and PCM")
        ok(one.size==samples.size*bits/8 && split.currentEvidence()?.frames==8000L,"$bits exact frames and receipt")
        val q=make(bits);val out=push(q,floatArrayOf(-2f,2f,-1f,1f));val scale=1 shl(bits-1)
        ok(value(out,0,bits) in -scale..-scale+1 && value(out,1,bits) in scale-2..scale-1,"$bits saturation and signed packing")
        ok(q.currentEvidence()?.overRangeSamples==2L,"$bits reports overrange")
        q.flush();ok(q.currentEvidence()==null,"$bits flush revokes")
        val next=push(q,floatArrayOf(0f,0f));ok(q.currentEvidence()?.epoch==2L && next.size==bits/4,"$bits new epoch")
        val invalid=input(floatArrayOf(.2f,Float.NaN));ok(runCatching{q.queueInput(invalid)}.isFailure && invalid.position()==0 && q.currentEvidence()==null,"$bits non-finite rejects atomically")
        val partial=ByteBuffer.allocate(4);ok(runCatching{q.queueInput(partial)}.isFailure && partial.position()==0,"$bits partial frame rejects")
        val src=Wave2OptionalPcmSrcAudioProcessor(48000)
        val fmt=src.configure(AudioProcessor.AudioFormat(44100,2,C.ENCODING_PCM_FLOAT));src.flush()
        val final=Wave2FinalPcmQuantizer(bits,913L);final.configure(fmt);final.flush()
        src.queueInput(input(FloatArray(8820){if(it%2==0) .5f else -.5f}));final.queueInput(src.getOutput());val a=bytes(final.getOutput())
        src.end();final.queueInput(src.getOutput());val b=bytes(final.getOutput());final.end()
        ok(a.size+b.size==4800*2*bits/8 && final.currentEvidence()?.frames==4800L,"$bits SRC -> TPDF EOS exact")
        final.reset();ok(final.currentEvidence()==null,"$bits reset revokes")
        val silent=push(make(bits,1),FloatArray(100000));val vals=IntArray(100000){i->value(silent,i,bits)}
        ok(vals.all{it in -1..1} && abs(vals.average())<.01 && vals.count{it!=0} in 23000..27000,"$bits TPDF silence unbiased empirical")
    }
    val q=Wave2FinalPcmQuantizer(16,1L)
    for(enc in listOf(C.ENCODING_PCM_16BIT,C.ENCODING_PCM_24BIT,C.ENCODING_PCM_32BIT)) ok(q.configure(AudioProcessor.AudioFormat(48000,2,enc))==AudioProcessor.AudioFormat.NOT_SET,"integer $enc untouched")
    ok(runCatching{q.configure(AudioProcessor.AudioFormat(48000,0,C.ENCODING_PCM_FLOAT))}.isFailure,"invalid channels rejected")
    println("FINAL_QUANTIZER $n/$n PASS")
}
