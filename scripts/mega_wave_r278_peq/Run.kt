package org.michimusic.player

import android.content.Context
import org.michimusic.core.models.AudioProcessingMode
import android.media.AudioDeviceInfo

fun main() {
    var passed = 0
    fun test(name: String, block: () -> Unit) { block(); passed++; println("PASS $name") }
    fun prefs(c: Context) = c.getSharedPreferences("michi_headphone_profiles_v1", 0)
    val encoded = defaultPeqBands().joinToString(";") { "${it.frequencyHz},${it.gainDb},${it.q}" }
    test("default remains six; expansion preserves all original bands") {
        val s = HeadphoneProfileStore(Context()); s.selectPreset("Warm")
        val original = s.state.value.bands
        repeat(20) { s.addPeqBand() }
        check(s.state.value.bands.size == 16 && s.state.value.bands.take(6) == original)
        check(s.state.value.bands.drop(6).all { it.gainDb == 0f })
    }
    test("sixteenth band persists and loads by name") {
        val c = Context(); val s = HeadphoneProfileStore(c)
        repeat(10) { s.addPeqBand() }; val b = PeqBand(3210f,-7f,2f)
        s.editBand(15,b,true); s.saveNamedProfile(); check(HeadphoneProfileStore(c).state.value.bands.last() == b)
        s.selectPreset("Neutral"); s.loadNamedProfile("Mis auriculares"); check(s.state.value.bands.last() == b)
    }
    test("remove selected with minimum and bounds") {
        val s = HeadphoneProfileStore(Context()); s.addPeqBand(); s.addPeqBand()
        s.editBand(7,PeqBand(500f,3f,1f)); s.removePeqBand(6); check(s.state.value.bands.last().gainDb == 3f)
        s.removePeqBand(99); s.removePeqBand(6); s.removePeqBand(0); check(s.state.value.bands.size == 6)
    }
    test("legacy v2 profile preserves exact six and requires reconfirmed route") {
        val c=Context(); prefs(c).edit().putString("profile_v2","2|true|Custom|$encoded").apply()
        val s=HeadphoneProfileStore(c).state.value; check(s.bands == defaultPeqBands() && !s.legacyBandsTruncated && s.selectedRouteId == null)
    }
    test("old truncated bank remains disabled until explicit preset") {
        val c=Context(); prefs(c).edit().putString("bands","60,2,1;200,1,1;2000,-1,1").putBoolean("enabled",true).apply()
        val s=HeadphoneProfileStore(c); s.addPeqBand(); s.enable(true); check(s.state.value.bands.size==3 && !s.state.value.enabled)
        s.selectPreset("Voice"); check(s.state.value.bands.size==6 && !s.state.value.legacyBandsTruncated)
    }
    test("corrupt v3 cannot revive v2") {
        val c=Context(); prefs(c).edit().putString("profile_v3","broken").putString("profile_v2","2|true|Custom|$encoded").apply()
        val s=HeadphoneProfileStore(c); s.enable(true); check(!s.state.value.enabled && s.state.value.legacyBandsTruncated)
    }
    test("expanded profile cannot silently activate old downgraded binary") {
        val c=Context(); val s=HeadphoneProfileStore(c); s.enable(true); s.addPeqBand()
        check(prefs(c).getString("profile_v2",null)==null && prefs(c).getString("bands",null)==null && !prefs(c).getBoolean("enabled",true))
        check(HeadphoneProfileStore(c).state.value.bands.size==7)
    }
    test("conservative positive boost sum scales to 192 dB") {
        check(peqHeadroomDb(List(6){PeqBand(1000f,12f,1f)})==72f)
        check(peqHeadroomDb(List(16){PeqBand(1000f,12f,1f)})==192f)
    }
    test("expanded route consent and crossfeed remain intact") {
        val c=Context(); val s=HeadphoneProfileStore(c); s.selectRoute(8,10L); s.setCrossfeedEnabled(true); s.addPeqBand()
        val d=TestDevice(8,AudioDeviceInfo.TYPE_WIRED_HEADPHONES); val state=s.state.value
        check(headphonePeqEligible(state,AudioRouteStatus.Confirmed(d,10L),AudioProcessingMode.DSP))
        check(!headphonePeqEligible(state,AudioRouteStatus.Confirmed(d,11L),AudioProcessingMode.DSP))
        check(!headphonePeqEligible(state,AudioRouteStatus.Confirmed(TestDevice(8,2),10L),AudioProcessingMode.DSP))
        check(!headphonePeqEligible(state,AudioRouteStatus.Confirmed(d,10L),AudioProcessingMode.TRANSPARENT))
        check(HeadphoneProfileStore(c).state.value.crossfeedEnabled)
    }
    test("real PCM processor applies sixteenth filter and respects gate") {
        val processor = HeadphonePeqAudioProcessor()
        var allowed = true
        val gate = HeadphonePeqAudioProcessor.RouteGate { allowed }
        val flat = List(16) { PeqBand(1000f,0f,1f) }
        val active = flat.toMutableList().apply { this[15] = PeqBand(1000f,-12f,1f) }
        processor.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(48000,1,androidx.media3.common.C.ENCODING_PCM_16BIT))
        processor.setProfile(active,true,gate); processor.flush()
        val samples = ShortArray(4800) { (12000 * kotlin.math.sin(2 * kotlin.math.PI * it / 48)).toInt().toShort() }
        fun feed(): ShortArray {
            val b = java.nio.ByteBuffer.allocate(samples.size*2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            samples.forEach { b.putShort(it) }; b.flip(); processor.queueInput(b)
            val out=processor.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            return ShortArray(samples.size) { out.short }
        }
        val actual=feed(); check(processor.isApplied && processor.currentRenderReceipt()?.processedFrames == 4800L)
        val ratio = actual.takeLast(2400).maxOf { kotlin.math.abs(it.toInt()) }.toDouble() / 12000.0
        check(ratio in 0.24..0.26) { "Unexpected measured ratio: $ratio" }
        allowed=false; check(feed().contentEquals(samples)); check(processor.currentRenderReceipt()==null)
        check(runCatching { processor.setProfile(flat + flat.first(),true,gate) }.isFailure)
    }
    test("real curve model includes sixteenth filter and rejects seventeen") {
        val flat=List(15) { PeqBand(1000f,0f,1f) }
        val points=org.michimusic.mobile.ui.components.calculatedPeqResponse(flat + PeqBand(1000f,-12f,1f))
        check(points.minOf { it.gainDb } < -11.5f)
        check(org.michimusic.mobile.ui.components.calculatedPeqResponse(List(17) { PeqBand(1000f,0f,1f) }).isEmpty())
    }
    println("R27.8 $passed/11 PASS")
}
