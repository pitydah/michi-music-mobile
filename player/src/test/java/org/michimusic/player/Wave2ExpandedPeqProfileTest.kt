package org.michimusic.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Wave2ExpandedPeqProfileTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    @Before fun reset() {
        context.getSharedPreferences("michi_headphone_profiles_v1", Context.MODE_PRIVATE).edit().clear().commit()
    }
    @Test fun explicitExpansionPreservesSixAndPersistsAllSixteen() {
        val store = HeadphoneProfileStore(context)
        store.selectPreset("Warm")
        val original = store.state.value.bands
        repeat(20) { store.addPeqBand() }
        assertEquals(16, store.state.value.bands.size)
        assertEquals(original, store.state.value.bands.take(6))
        assertTrue(store.state.value.bands.drop(6).all { it.gainDb == 0f })
        val last = PeqBand(3210f, -7f, 2f)
        store.editBand(15, last, persist = true)
        assertEquals(last, HeadphoneProfileStore(context).state.value.bands.last())
        store.saveNamedProfile()
        store.selectPreset("Neutral")
        store.loadNamedProfile("Mis auriculares")
        assertEquals(last, store.state.value.bands.last())
    }
    @Test fun sixteenthBandChangesRealPcmAndGateRevokesReceipt() {
        val processor = HeadphonePeqAudioProcessor()
        var allowed = true
        val gate = HeadphonePeqAudioProcessor.RouteGate { allowed }
        val bands = List(15) { PeqBand(1000f,0f,1f) } + PeqBand(1000f,-12f,1f)
        processor.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(48000,1,androidx.media3.common.C.ENCODING_PCM_16BIT))
        processor.setProfile(bands,true,gate); processor.flush()
        val samples = ShortArray(4800) { (12000 * kotlin.math.sin(2 * kotlin.math.PI * it / 48)).toInt().toShort() }
        fun feed(): ShortArray {
            val b = java.nio.ByteBuffer.allocateDirect(samples.size*2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            samples.forEach { b.putShort(it) }; b.flip(); processor.queueInput(b)
            val out=processor.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            return ShortArray(samples.size) { out.short }
        }
        val output=feed()
        assertTrue(processor.isApplied)
        assertEquals(4800L, processor.currentRenderReceipt()?.processedFrames)
        val ratio=output.takeLast(2400).maxOf { kotlin.math.abs(it.toInt()) }.toDouble()/12000.0
        assertTrue(ratio in 0.24..0.26)
        allowed=false; assertTrue(feed().contentEquals(samples)); assertNull(processor.currentRenderReceipt())
    }
    @Test fun maximumHeadroomDoesNotRetainOld72DbCap() {
        assertEquals(192f, peqHeadroomDb(List(16) { PeqBand(1000f, 12f, 1f) }), 0.001f)
    }
    @Test fun v2SixBandProfileAndLegacyThreeBandBehaviorArePreserved() {
        val prefs = context.getSharedPreferences("michi_headphone_profiles_v1", Context.MODE_PRIVATE)
        val encoded = defaultPeqBands().joinToString(";") { "${it.frequencyHz},${it.gainDb},${it.q}" }
        prefs.edit().putString("profile_v2", "2|true|Custom|$encoded").commit()
        val six = HeadphoneProfileStore(context).state.value
        assertEquals(defaultPeqBands(), six.bands)
        assertNull(six.selectedRouteId)
        prefs.edit().clear().putString("bands", "60,2,1;200,1,1;2000,-1,1").putBoolean("enabled", true).commit()
        val old = HeadphoneProfileStore(context)
        assertFalse(old.state.value.enabled)
        assertTrue(old.state.value.legacyBandsTruncated)
        old.addPeqBand()
        assertEquals(3, old.state.value.bands.size)
    }
    @Test fun invalidV3CannotFallBackToAnOlderEnabledProfile() {
        val prefs = context.getSharedPreferences("michi_headphone_profiles_v1", Context.MODE_PRIVATE)
        val encoded = defaultPeqBands().joinToString(";") { "${it.frequencyHz},${it.gainDb},${it.q}" }
        prefs.edit().putString("profile_v3", "broken").putString("profile_v2", "2|true|Custom|$encoded").commit()
        val store = HeadphoneProfileStore(context)
        assertFalse(store.state.value.enabled)
        assertTrue(store.state.value.legacyBandsTruncated)
        store.enable(true)
        assertFalse(store.state.value.enabled)
        store.selectPreset("Neutral")
        assertFalse(store.state.value.legacyBandsTruncated)
    }
}
