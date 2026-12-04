package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

private var n=0
private fun check(ok:Boolean,message:String) {if(!ok)error("R15_MEDIA3_SRC:$message");n++}
private fun input(values:FloatArray)=ByteBuffer.allocateDirect(values.size*4).order(ByteOrder.nativeOrder())
    .also{ b->values.forEach(b::putFloat);b.flip() }
private fun floats(buffer:ByteBuffer):FloatArray {
    val copy=buffer.duplicate().order(ByteOrder.nativeOrder())
    return FloatArray(copy.remaining()/4){copy.float}
}
fun main(){
    val proc=Wave2OptionalPcmSrcAudioProcessor(48000)
    val output=proc.configure(AudioProcessor.AudioFormat(44100,2,C.ENCODING_PCM_FLOAT))
    check(output.sampleRate==48000&&output.channelCount==2,"output rate metadata")
    proc.flush()
    val samples=FloatArray(4410*2){ if(it%2==0)0.2f else -0.2f }
    val b=input(samples)
    proc.queueInput(b)
    check(!b.hasRemaining(),"Media3 input consumed")
    val first=floats(proc.getOutput())
    proc.end()
    val tail=floats(proc.getOutput())
    check(first.size+tail.size==4800*2,"EOS frames exact no artificial frame count drift")
    check((first+tail).all{it.isFinite()},"output finite")
    check((first+tail).indices.step(2).all{abs((first+tail)[it]+(first+tail)[it+1])<1e-5},"stereo no crosstalk")
    check(proc.configure(AudioProcessor.AudioFormat(48000,2,C.ENCODING_PCM_FLOAT))==AudioProcessor.AudioFormat.NOT_SET,"equal rate bypass")
    check(proc.configure(AudioProcessor.AudioFormat(44100,2,C.ENCODING_PCM_16BIT)).sampleRate==48000,
        "explicit SRC accepts signed PCM16 and reports a float output")
    check(proc.configure(AudioProcessor.AudioFormat(44100,2,C.ENCODING_PCM_24BIT)).encoding==C.ENCODING_PCM_FLOAT,
        "explicit SRC accepts packed PCM24 as float DSP")
    check(proc.configure(AudioProcessor.AudioFormat(44100,2,C.ENCODING_PCM_32BIT)).encoding==C.ENCODING_PCM_FLOAT,
        "explicit SRC accepts PCM32 as float DSP")
    check(runCatching{proc.configure(AudioProcessor.AudioFormat(44100,2,123456))}.isFailure,
        "unsupported input rejected")
    proc.reset();check(proc.configure(AudioProcessor.AudioFormat(44100,2,C.ENCODING_PCM_FLOAT)).sampleRate==48000,"fresh session")
    fun checkIntegerInput(encoding: Int, raw: IntArray, expected: FloatArray) {
        val encodedBytes = when(encoding){
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            else -> 4
        }
        val pcm = ByteBuffer.allocateDirect(raw.size*encodedBytes).order(ByteOrder.nativeOrder())
        for (value in raw) when(encoding) {
            C.ENCODING_PCM_16BIT -> pcm.putShort(value.toShort())
            C.ENCODING_PCM_24BIT -> {
                pcm.put((value and 255).toByte())
                pcm.put(((value shr 8) and 255).toByte())
                pcm.put(((value shr 16) and 255).toByte())
            }
            else -> pcm.putInt(value)
        }
        pcm.flip()
        val dsp=Wave2OptionalPcmSrcAudioProcessor(48000)
        val advertised=dsp.configure(AudioProcessor.AudioFormat(44100,1,encoding))
        check(advertised.encoding==C.ENCODING_PCM_FLOAT,"integer conversion is explicitly float")
        dsp.flush()
        dsp.queueInput(pcm)
        check(!pcm.hasRemaining(),"integer PCM consumed only on success")
        val produced=floats(dsp.getOutput())
        dsp.end()
        val tail=floats(dsp.getOutput())
        val ref=Wave2SincPcmResampler(44100,48000,1).process(expected,endOfStream=true)
        check((produced+tail).contentEquals(ref),"integer source decoded exactly before sinc")
        check((produced+tail).all{it.isFinite()},"integer SRC output finite")
    }
    checkIntegerInput(C.ENCODING_PCM_16BIT,
        intArrayOf(-32768,-32767,-1,0,1,16384,32767),
        floatArrayOf(-1f,-32767f/32768f,-1f/32768f,0f,1f/32768f,.5f,32767f/32768f))
    checkIntegerInput(C.ENCODING_PCM_24BIT,
        intArrayOf(-8388608,-8388607,-1,0,1,4194304,8388607),
        floatArrayOf(-1f,-8388607f/8388608f,-1f/8388608f,0f,1f/8388608f,.5f,8388607f/8388608f))
    checkIntegerInput(C.ENCODING_PCM_32BIT,
        intArrayOf(Int.MIN_VALUE,Int.MIN_VALUE+1,-1,0,1,1073741824,Int.MAX_VALUE),
        floatArrayOf(-1f,((Int.MIN_VALUE+1).toDouble()/2147483648.0).toFloat(),(-1.0/2147483648.0).toFloat(),0f,(1.0/2147483648.0).toFloat(),.5f,(Int.MAX_VALUE.toDouble()/2147483648.0).toFloat()))
    check(n>=20,"integer input coverage")

    // Repeated renderer buffers must not return stale scratch suffix or change EOS length.
    run {
        val p = Wave2OptionalPcmSrcAudioProcessor(48000)
        p.configure(AudioProcessor.AudioFormat(44100,2,C.ENCODING_PCM_FLOAT));p.flush()
        val parts=mutableListOf<FloatArray>();var offset=0
        for(size in listOf(1000,2,40,2990,788)) {
            p.queueInput(input(samples.copyOfRange(offset,offset+size)));offset+=size
            parts.add(floats(p.getOutput()))
        }
        p.end();parts.add(floats(p.getOutput()))
        val expected=Wave2SincPcmResampler(44100,48000,2).process(samples.copyOfRange(0,offset),true)
        check(parts.fold(FloatArray(0)){a,x->a+x}.contentEquals(expected),"reused scratch partition invariance")
        p.flush();p.queueInput(input(samples.copyOfRange(0,offset)));val head=floats(p.getOutput());p.end()
        check((head+floats(p.getOutput())).contentEquals(expected),"same-format flush resets phase and kernel history")
    }
    run {
        val kernel=Wave2SincPcmResampler(44100,48000,2)
        val src=floatArrayOf(0.5f,-0.5f,Float.NaN,Float.NaN)
        val count=kernel.requiredOutputSamples(2,true)
        val dest=FloatArray(count+3){99f}
        check(runCatching{kernel.processInto(src,2,FloatArray(0),true)}.isFailure && kernel.inputFrames==0L,"short scratch rejected before mutation")
        check(runCatching{kernel.processInto(src,4,dest,true)}.isFailure && kernel.inputFrames==0L,"invalid input rejected before mutation")
        check(kernel.processInto(src,2,dest,true)==count && dest.drop(count).all{it==99f},"caller-owned scratch prefix only")
        check(dest.copyOf(count).contentEquals(Wave2SincPcmResampler(44100,48000,2).process(src.copyOf(2),true)),"scratch kernel exact reference")
    }
    run {
        val p=Wave2OptionalPcmSrcAudioProcessor(192000)
        p.configure(AudioProcessor.AudioFormat(8000,1,C.ENCODING_PCM_FLOAT));p.flush()
        val oversized=ByteBuffer.allocate(1_000_000).order(ByteOrder.nativeOrder())
        check(runCatching{p.queueInput(oversized)}.isFailure&&oversized.position()==0,"upsampling expansion budget before consumption")
        val valid=input(FloatArray(100){.25f});p.queueInput(valid);val head=floats(p.getOutput());p.end()
        check((head+floats(p.getOutput())).size==2400,"valid input after rejected expansion")
    }
    println("MEGA_WAVE_R15_MEDIA3_SRC_STUB_JVM=$n/$n PASS")
}
