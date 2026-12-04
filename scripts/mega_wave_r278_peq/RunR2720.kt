package org.michimusic.player
import org.michimusic.player.wave2.*
import kotlin.math.*
fun main() {
    val oracle=Wave2DspHeadroomOracle
    fun band(f:Double,g:Double,q:Double=1.0,k:Wave2FilterKind=Wave2FilterKind.PEAK)=Wave2FilterBand("b",k,f,g,q)
    fun old(bs:List<Wave2FilterBand>)=bs.sumOf { max(0.0,it.gainDb)+if(it.kind!=Wave2FilterKind.PEAK && it.gainDb!=0.0) 20*log10(max(1.0,it.q*sqrt(2.0))) else 0.0 }
    var count=0
    fun checkBank(bs:List<Wave2FilterBand>,rate:Int):Double {
        val fallback=old(bs); val reserve=oracle.boundedSpectralReserveDb(bs,rate,fallback)
        val co=bs.map{oracle.designRbj(it,rate)}
        var peak=0.0
        for(i in 0..16384){ val f=if(i==0) 0.0 else (rate/2.0).pow((i-1)/16383.0);peak=max(peak,co.sumOf{it.magnitudeDb(f,rate)}) }
        check(reserve+0.002>=peak && reserve<=fallback+1e-8){"rate=$rate reserve=$reserve peak=$peak fallback=$fallback"};count++;return reserve
    }
    val profile=listOf(band(105.0,5.5,.71,Wave2FilterKind.LOW_SHELF),band(220.0,-2.5),band(1800.0,2.8,2.0),band(3200.0,-3.5,2.5),band(5500.0,4.0,3.0),band(10000.0,-2.0,.71,Wave2FilterKind.HIGH_SHELF),band(60.0,1.5,1.4),band(900.0,1.0,1.5),band(7500.0,1.5,3.5),band(13000.0,.8,2.0))
    val reserve=checkBank(profile,48000);check(reserve<old(profile)-5.0);println("PROFILE old=${old(profile)} new=$reserve")
    for(rate in listOf(8000,44100,48000,96000,192000,384000)) {
        checkBank(profile,rate)
        checkBank(List(16){band(1000.0,12.0,8.0)},rate)
        checkBank(List(16){band(20.0*1000.0.pow(it/15.0),6.0,8.0)},rate)
        checkBank(listOf(band(20.0,-12.0,8.0,Wave2FilterKind.LOW_SHELF),band(20000.0,12.0,8.0,Wave2FilterKind.HIGH_SHELF)),rate)
    }
    val rng=java.util.Random(2720)
    repeat(24){ val bs=List(16){band(20.0*1000.0.pow(rng.nextDouble()),rng.nextDouble()*24-12,.3+rng.nextDouble()*7.7,Wave2FilterKind.values()[rng.nextInt(3)])};checkBank(bs,listOf(44100,48000,192000,384000)[it%4]) }
    check(oracle.boundedSpectralReserveDb(profile,0,old(profile))==old(profile));count++
    check(oracle.boundedSpectralReserveDb(listOf(band(Double.NaN,6.0)),48000,6.0)==6.0);count++
    val processor=HeadphonePeqAudioProcessor()
    val pcmBands=profile.map { PeqBand(it.frequencyHz.toFloat(),it.gainDb.toFloat(),it.q.toFloat(),it.kind) }
    var allowed=true
    val gate=HeadphonePeqAudioProcessor.RouteGate{allowed}
    processor.setProfile(pcmBands,true,gate,profileWriteRevision=1L)
    fun feed(rate:Int):Double {
        processor.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(rate,1,androidx.media3.common.C.ENCODING_PCM_16BIT));processor.flush()
        val input=java.nio.ByteBuffer.allocate(rate*2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        repeat(rate){ input.putShort((10000*sin(2*PI*1000*it/rate)).toInt().toShort()) };input.flip();processor.queueInput(input)
        val out=processor.output.order(java.nio.ByteOrder.LITTLE_ENDIAN);var energy=0.0
        repeat(rate){ val sample=out.short.toDouble();if(it>=rate/2)energy+=sample*sample }
        return sqrt(energy/(rate/2))*sqrt(2.0)/10000.0
    }
    for(rate in listOf(44100,48000,192000)) {
        val ratio=feed(rate);val receipt=processor.currentRenderReceipt()!!
        val expected=10.0.pow((pcmBands.sumOf{oracle.designRbj(it.toOracleBand(),rate).magnitudeDb(1000.0,rate)}-receipt.headroomDb)/20)
        check(abs(ratio-expected)<.002 && receipt.headroomDb<peqHeadroomDb(pcmBands));count++
    }
    processor.setProfile(pcmBands,true,gate,-20f,2L);feed(48000);check(processor.currentRenderReceipt()!!.headroomDb>=20f);count++
    allowed=false;feed(48000);check(processor.currentRenderReceipt()==null && processor.appliedHeadroomDb==0f);count++
    println("R27.20 $count/$count PASS (dense spectrum and processor host checks, not transient guarantee)")
}
