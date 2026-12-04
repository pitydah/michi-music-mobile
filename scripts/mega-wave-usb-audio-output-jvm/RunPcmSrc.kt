package org.michimusic.player.wave2

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

private object Check {var n=0;fun yes(b:Boolean,name:String){if(!b)error("R15_SRC:$name");n++}}
private fun tones(rate:Int,frames:Int,frequency:Double,channels:Int=1):FloatArray =
    FloatArray(frames*channels) { i -> sin(2.0*PI*frequency*(i/channels)/rate).toFloat() }
private fun rms(samples:FloatArray,begin:Int,end:Int):Double {
    var power=0.0
    for(i in begin until end)power+=samples[i].toDouble()*samples[i]
    return sqrt(power/(end-begin))
}
fun main() {
    val rates=listOf(44100 to 48000,48000 to 44100,96000 to 48000,48000 to 96000,48000 to 16000)
    for((input,output) in rates){
        val source=tones(input, input/4,1000.0)
        val continuous=Wave2SincPcmResampler(input,output,1)
        val one=continuous.process(source,endOfStream=true)
        val split=Wave2SincPcmResampler(input,output,1)
        val a=split.process(source.copyOfRange(0,323))
        val b=split.process(source.copyOfRange(323,2000))
        val c=split.process(source.copyOfRange(2000,source.size),endOfStream=true)
        val merged=a+b+c
        Check.yes(one.contentEquals(merged),"chunk-invariant-$input-$output")
        Check.yes(one.size==((source.size.toLong()*output+input/2)/input).toInt(),"exact-length-$input-$output")
        Check.yes(rms(one,one.size/3,one.size*2/3) in 0.65..0.75,"1kHz-gain-$input-$output")
        Check.yes(one.all{it.isFinite()},"finite-$input-$output")
        Check.yes(runCatching{continuous.process(floatArrayOf(1f))}.isFailure,"EOS-is-terminal")
        continuous.reset();Check.yes(continuous.process(source,endOfStream=true).contentEquals(one),"reset-$input-$output")
    }
    run { val clean=Wave2SincPcmResampler(48000,16000,1)
        val high=clean.process(tones(48000,24000,12000.0),endOfStream=true)
        val low=Wave2SincPcmResampler(48000,16000,1).process(tones(48000,24000,1000.0),endOfStream=true)
        Check.yes(rms(high,500,high.size-500)<0.04,"stopband suppresses 12kHz alias")
        Check.yes(rms(low,500,low.size-500)>0.65,"passband preserves 1kHz")
    }
    run { val stereo=Wave2SincPcmResampler(44100,48000,2)
        val input=FloatArray(4410*2){i->if(i%2==0) 0.5f else -0.5f}
        val output=stereo.process(input,endOfStream=true)
        Check.yes(output.size==4800*2,"stereo frame count")
        Check.yes(output.indices.step(2).all{abs(output[it]+output[it+1])<1e-6f},"channels independent")
    }
    run {val src=Wave2SincPcmResampler(44100,48000,2)
        Check.yes(runCatching{src.process(floatArrayOf(0.1f))}.isFailure,"reject partial interleaved frame")
        Check.yes(runCatching{src.process(floatArrayOf(Float.NaN,0f))}.isFailure,"reject NaN")
        Check.yes(runCatching{src.process(floatArrayOf(Float.POSITIVE_INFINITY,0f))}.isFailure,"reject infinity")
    }
    run {
        val out=Wave2SincPcmResampler(48000,44100,1).process(tones(48000,48000,23000.0),true)
        val rejection=rms(out,500,out.size-500)
        Check.yes(rejection<0.0001,"Kaiser rejection above Nyquist")
        println("KAISER_48_TO_44K1_23KHZ_RMS=$rejection")
    }
    for ((input,output) in listOf(8000 to 192000,192000 to 8000,48000 to 44100)) {
        for (n in listOf(0,1,63,64,65,129,1024)) {
            val source=FloatArray(n){0.25f}
            val a=Wave2SincPcmResampler(input,output,1).process(source,true)
            val kernel=Wave2SincPcmResampler(input,output,1)
            val b=kernel.process(source)+kernel.process(FloatArray(0),true)
            Check.yes(a.contentEquals(b),"small chunk and EOS $input/$output/$n")
        }
    }
    Check.yes(Check.n>=35,"coverage")
    println("MEGA_WAVE_R15_OPTIONAL_SINC_SRC=${Check.n}/${Check.n} PASS")
}
