package org.michimusic.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.michimusic.player.wave2.*
import org.michimusic.mobile.ui.components.calculatedPeqResponse
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

fun main() {
    var count = 0
    fun test(name: String, block: () -> Unit) { block(); count++; println("PASS R27.9 $name") }
    val low = PeqBand(1000f, -12f, 0.707f, Wave2FilterKind.LOW_SHELF)
    val high = low.copy(kind = Wave2FilterKind.HIGH_SHELF)
    fun magnitude(b: PeqBand, hz: Double, rate: Int = 48000) = Wave2DspHeadroomOracle.designRbj(b.toOracleBand(), rate).magnitudeDb(hz, rate)
    fun record(bands: List<Wave2FilterBand> = listOf(low.toOracleBand()), gain: Double = -6.0) =
        OpraEqProfileRecord("vendor:model::eq", "vendor::model", "Author", "Target", "https://example.org/profile", gain, bands)
    fun prefs(c: Context) = c.getSharedPreferences("michi_headphone_profiles_v1", 0)
    test("shelves satisfy independent DC/Nyquist and center invariants") {
        check(abs(magnitude(low,0.0)+12) < 1e-6); check(abs(magnitude(low,24000.0)) < 1e-6)
        check(abs(magnitude(high,0.0)) < 1e-6); check(abs(magnitude(high,24000.0)+12) < 1e-6)
        check(abs(magnitude(low,1000.0)+6) < 1e-6); check(abs(magnitude(high,1000.0)+6) < 1e-6)
    }
    test("all kinds stable at extreme supported sample rates; bound includes resonance") {
        for (rate in listOf(8000,44100,48000,96000,192000,384000)) for (kind in Wave2FilterKind.values())
            for (fc in listOf(20f,1000f,20000f)) for (q in listOf(.3f,.707f,2f,8f)) for (g in listOf(-12f,0f,12f)) {
                val b=PeqBand(fc,g,q,kind); val co=Wave2DspHeadroomOracle.designRbj(b.toOracleBand(),rate)
                check(co.isStable()); val bound=peqHeadroomDb(listOf(b))
                for (i in 0..128) {
                    val hz=if(i==0) 0.0 else 1.0 * (rate/2.0).pow((i-1)/127.0)
                    check(co.magnitudeDb(hz,rate) <= bound + .002) { "$b $rate $hz $bound" }
                }
            }
    }
    test("v4 typed profile persists, named restore retains kind and old keys cannot activate") {
        val c=Context(); val s=HeadphoneProfileStore(c); s.selectRoute(3,11L); s.editBand(0,low,true)
        check(s.state.value.bands.first()==low); check(prefs(c).getString("profile_v4",null)!=null)
        check(prefs(c).getString("profile_v3",null)==null && prefs(c).getString("profile_v2",null)==null && !prefs(c).getBoolean("enabled",true))
        s.saveNamedProfile(); s.selectPreset("Neutral"); s.loadNamedProfile("Mis auriculares")
        check(s.state.value.bands.first()==low && !s.state.value.enabled && s.state.value.selectedRouteId==null)
        check(HeadphoneProfileStore(c).state.value.bands.first()==low)
    }
    test("corrupt typed snapshot cannot fall back to an active legacy profile") {
        val c=Context(); val s=HeadphoneProfileStore(c); s.selectPreset("Warm"); s.enable(true)
        prefs(c).edit().putString("profile_v4","4|true|Custom|0|-|bad").apply()
        val loaded=HeadphoneProfileStore(c).state.value; check(loaded.legacyBandsTruncated && !loaded.enabled)
    }
    test("OPRA whole-profile import, attribution and preamp persist; consent revoked") {
        val c=Context(); val s=HeadphoneProfileStore(c); s.selectRoute(3,11L)
        check(s.importOpraProfile(record(),"Model")); val imported=s.state.value
        check(imported.bands.first()==low && imported.bands.size==6 && imported.bands.drop(1).all{it.gainDb==0f})
        check(!imported.enabled && imported.selectedRouteId==null && imported.requestedPreampDb==-6f)
        check(imported.opraCredit?.author=="Author" && imported.opraCredit?.productId=="vendor::model")
        s.editBand(1,high,true); s.saveNamedProfile(); s.selectPreset("Neutral")
        check(s.state.value.opraCredit==null && s.state.value.requestedPreampDb==0f)
        s.loadNamedProfile("Model"); val loaded=HeadphoneProfileStore(c).state.value
        check(loaded.opraCredit?.modified==true && loaded.opraCredit?.sourceLink=="https://example.org/profile" && loaded.requestedPreampDb==-6f && loaded.bands[1]==high)
    }
    test("OPRA rejection is atomic; no truncation or silent parameter clamp") {
        val s=HeadphoneProfileStore(Context()); val before=s.state.value
        for (invalid in listOf(record(List(17){low.toOracleBand()}), record(listOf(low.toOracleBand().copy(q=9.0))), record(listOf(low.toOracleBand().copy(gainDb=13.0))), record(gain=Double.NaN), record(listOf(low.toOracleBand().copy(enabled=false))))) {
            check(!s.importOpraProfile(invalid,"Model")); check(s.state.value==before)
        }
    }
    test("headroom is max of requested cut and filter bound, not double subtraction") {
        check(peqEffectiveHeadroomDb(listOf(PeqBand(1000f,6f,1f)),-10f)==10f)
        check(peqEffectiveHeadroomDb(listOf(PeqBand(1000f,6f,1f)),-3f)==6f)
        check(peqEffectiveHeadroomDb(listOf(PeqBand(1000f,0f,1f)),6f)==0f)
    }
    fun pcmRatio(b: PeqBand, frequency: Double, gain: Float = 0f): Double {
        val proc=HeadphonePeqAudioProcessor(); val gate=HeadphonePeqAudioProcessor.RouteGate{true}
        proc.configure(AudioProcessor.AudioFormat(48000,1,C.ENCODING_PCM_16BIT)); proc.setProfile(listOf(b),true,gate,gain); proc.flush()
        val n=48000; val buffer=ByteBuffer.allocate(n*2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n){ buffer.putShort((10000*sin(2*PI*frequency*it/48000)).toInt().toShort()) };buffer.flip();proc.queueInput(buffer)
        val out=proc.output.order(ByteOrder.LITTLE_ENDIAN); var sum=0.0
        repeat(n){ val x=out.short.toDouble();if(it>=n/2)sum+=x*x }
        check(proc.currentRenderReceipt()?.processedFrames==n.toLong()); return sqrt(sum/(n/2))*sqrt(2.0)/10000.0
    }
    test("production PCM applies both shelves and preamp even with neutral filters") {
        for (b in listOf(low,high)) for (hz in listOf(100.0,1000.0,10000.0)) {
            val actual=pcmRatio(b,hz);val expected=10.0.pow(magnitude(b,hz)/20.0)
            check(abs(actual-expected)<.002){"$b $hz: $actual / $expected"}
        }
        check(abs(pcmRatio(PeqBand(1000f,0f,1f),1000.0,-6f)-10.0.pow(-6.0/20.0))<.002)
    }
    test("curve uses same shelf coefficients without implying active DSP") {
        val pts=calculatedPeqResponse(listOf(low,high));check(pts.all{it.gainDb.isFinite()})
        for(pt in pts)check(abs(pt.gainDb-(magnitude(low,pt.frequencyHz.toDouble())+magnitude(high,pt.frequencyHz.toDouble())))<.001)
    }
    test("spectral advisory includes shelf resonance and DC/Nyquist") {
        val b=PeqBand(1000f,-12f,8f,Wave2FilterKind.LOW_SHELF)
        val est=Wave2PeqResponseEstimator.estimate(listOf(b),48000)
        check(est.peakBoostDbSampled>0 && est.conservativeBoundDb>0 && est.recommendedPreampDb<=est.conservativeBoundDb)
        val boost=PeqBand(10000f,12f,.707f,Wave2FilterKind.HIGH_SHELF)
        check(Wave2PeqResponseEstimator.estimate(listOf(boost),48000).peakBoostDbSampled in 11.99..12.01)
    }
    test("PCM receipt waits for complete transition; only stable new frames count") {
        val proc=HeadphonePeqAudioProcessor(); var allowed=true; val gate=HeadphonePeqAudioProcessor.RouteGate{allowed}
        proc.configure(AudioProcessor.AudioFormat(48000,1,C.ENCODING_PCM_16BIT)); proc.setProfile(listOf(low),true,gate);proc.flush()
        fun feed(n:Int){val b=ByteBuffer.allocate(n*2).order(ByteOrder.LITTLE_ENDIAN);repeat(n){b.putShort(2000)};b.flip();proc.queueInput(b);proc.output.position(proc.output.limit())}
        feed(64);val first=proc.currentRenderReceipt()!!;proc.setProfile(listOf(high),true,gate)
        check(proc.currentRenderReceipt()==null);feed(120);check(proc.currentRenderReceipt()==null);feed(120);check(proc.currentRenderReceipt()==null)
        feed(32);val receipt=proc.currentRenderReceipt()!!;check(receipt.revision>first.revision && receipt.processedFrames==32L)
        allowed=false;feed(32);check(proc.currentRenderReceipt()==null)
    }
    println("R27.9 $count/11 PASS")
}
