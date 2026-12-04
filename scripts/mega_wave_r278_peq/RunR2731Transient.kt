package org.michimusic.player
import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.michimusic.player.wave2.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

fun main() {
    var n=0
    fun test(name:String,block:()->Unit){block();n++;println("PASS R27.31 TRANSIENT $name")}
    val oracle=Wave2DspHeadroomOracle
    val bound=Wave2TransientHeadroomBound
    fun impulse(c:Wave2DspHeadroomOracle.BiquadCoeffs,size:Int):DoubleArray {
        var x1=0.0;var x2=0.0;var y1=0.0;var y2=0.0
        return DoubleArray(size){i->val x=if(i==0)1.0 else 0.0;val y=c.b0*x+c.b1*x1+c.b2*x2-c.a1*y1-c.a2*y2;x2=x1;x1=x;y2=y1;y1=y;y}
    }
    val kinds=Wave2FilterKind.values()
    for(rate in listOf(8000,44100,48000,96000,192000,384000)) {
        test("all RBJ kinds, extreme Q/frequency and both gains at $rate Hz bound complete impulse prefix") {
            for(kind in kinds)for(f in listOf(20.0,105.0,1000.0,20000.0))for(q in listOf(.25,.71,1.0,18.0))for(g in listOf(-24.0,-6.0,6.0,24.0)) {
                val c=oracle.designRbj(Wave2FilterBand("b",kind,f,g,q),rate)
                val upper=checkNotNull(bound.singleGainUpper(c));val partial=impulse(c,32768).sumOf { abs(it) }
                check(upper+1e-10>=partial){"rate=$rate kind=$kind f=$f q=$q g=$g upper=$upper impulse=$partial"}
            }
        }
    }
    test("repeated poles and real negative/positive roots") {
        for(c in listOf(Wave2DspHeadroomOracle.BiquadCoeffs(1.0,.5,.25,-1.8,.81),Wave2DspHeadroomOracle.BiquadCoeffs(.2,.3,.1,1.8,.81),Wave2DspHeadroomOracle.BiquadCoeffs(1.0,.2,-.1,-.9,.08),Wave2DspHeadroomOracle.BiquadCoeffs(1.0,.2,-.1,.1,-.2))) {
            check(checkNotNull(bound.singleGainUpper(c))>=impulse(c,32768).sumOf{abs(it)})
        }
    }
    test("exact unity and null transfer do not add artificial reserve") {
        check(bound.singleGainUpper(Wave2DspHeadroomOracle.BiquadCoeffs(1.0,-1.5,.6,-1.5,.6))==1.0)
        check(bound.singleGainUpper(Wave2DspHeadroomOracle.BiquadCoeffs(0.0,0.0,0.0,-1.5,.6))==0.0)
        check(bound.reserveDb(emptyList(),48000)==0f)
    }
    test("invalid or unstable input cannot produce a bound") {
        check(bound.singleGainUpper(Wave2DspHeadroomOracle.BiquadCoeffs(1.0,0.0,0.0,-2.0,1.0))==null)
        check(bound.singleGainUpper(Wave2DspHeadroomOracle.BiquadCoeffs(Double.NaN,0.0,0.0,0.0,0.0))==null)
        check(bound.reserveDb(emptyList(),0)==null)
        check(bound.reserveDb(List(17){Wave2FilterBand("b",Wave2FilterKind.PEAK,1000.0,6.0,1.0)},48000)==null)
    }
    fun band(f:Float,g:Float,q:Float=1f)=PeqBand(f,g,q)
    fun input(v:DoubleArray):ByteBuffer=ByteBuffer.allocate(v.size*4).order(ByteOrder.LITTLE_ENDIAN).apply{v.forEach{putFloat(it.toFloat())};flip()}
    fun feed(p:HeadphonePeqAudioProcessor,v:DoubleArray):DoubleArray {p.queueInput(input(v));val b=p.getOutput().order(ByteOrder.LITTLE_ENDIAN);return DoubleArray(b.remaining()/4){b.float.toDouble()}}
    fun proc(rate:Int=48000)=HeadphonePeqAudioProcessor().also {it.configure(AudioProcessor.AudioFormat(rate,1,C.ENCODING_PCM_FLOAT));it.flush()}
    fun adversarial(bs:List<PeqBand>,rate:Int,frames:Int):DoubleArray {
        val filters=bs.map{oracle.designRbj(it.toOracleBand(),rate)}
        val state=Array(filters.size){DoubleArray(4)}
        val imp=DoubleArray(frames){i->var x=if(i==0)1.0 else 0.0;filters.forEachIndexed{j,c->val z=state[j];val y=c.b0*x+c.b1*z[0]+c.b2*z[1]-c.a1*z[2]-c.a2*z[3];z[1]=z[0];z[0]=x;z[3]=z[2];z[2]=y;x=y};x}
        return DoubleArray(frames){i->if(imp[frames-1-i]>=0)1.0 else -1.0}
    }
    val bank=listOf(band(60f,-12f,.5f),band(1000f,12f,8f),band(3500f,8f,1.5f),band(12000f,-8f,2f))
    for(rate in listOf(44100,48000,192000,384000))test("production PEQ finite unit-peak adversarial input at $rate") {
        val p=proc(rate);p.setProfile(bank,true,{true},profileWriteRevision=7,protectTransientPeaks=true)
        val x=adversarial(bank,rate,8192);val y=feed(p,x);check(y.maxOf{abs(it)}<=1.0&&p.currentProfileRenderReceipt(7)?.let{it.transientProtection && it.headroomDb==p.appliedHeadroomDb}==true)
        val spectral=oracle.boundedSpectralReserveDb(bank.map{it.toOracleBand()},rate,peqHeadroomDb(bank).toDouble());check(p.appliedHeadroomDb>=spectral)
    }
    test("enabling strict mode never crossfades from unprotected old bank") {
        val p=proc();val bs=listOf(band(1200f,12f,8f));val gate=HeadphonePeqAudioProcessor.RouteGate{true}
        p.setProfile(bs,true,gate,profileWriteRevision=1);feed(p,adversarial(bs,48000,8192))
        p.setProfile(bs,true,gate,profileWriteRevision=2,protectTransientPeaks=true)
        val out=feed(p,adversarial(bs,48000,8192));check(out.maxOf{abs(it)}<=1.0&&p.currentProfileRenderReceipt(2)?.frames==8192L)
    }
    test("strict to strict transition mixes only individually protected banks") {
        val p=proc();val gate=HeadphonePeqAudioProcessor.RouteGate{true};p.setProfile(bank,true,gate,protectTransientPeaks=true);feed(p,adversarial(bank,48000,8192))
        val b2=listOf(band(200f,12f,.5f),band(8000f,12f,2f));p.setProfile(b2,true,gate,profileWriteRevision=2,protectTransientPeaks=true)
        check(feed(p,adversarial(b2,48000,8192)).maxOf{abs(it)}<=1.0)
    }
    test("strict bank before format cannot claim PCM; real format rebuild activates") {
        val p=HeadphonePeqAudioProcessor();p.setProfile(bank,true,{true},profileWriteRevision=9,protectTransientPeaks=true);check(!p.hasAcceptedProfileWrite(9));p.configure(AudioProcessor.AudioFormat(48000,1,C.ENCODING_PCM_FLOAT));p.flush();feed(p,adversarial(bank,48000,8192));check(p.currentProfileRenderReceipt(9)!=null)
    }
    test("strict opt-in persists and changes PEQ revision") {
        val c=Context();val store=HeadphoneProfileStore(c);val p=store.state.value;check(!p.transientProtectionEnabled);store.setTransientProtection(true);check(store.state.value.transientProtectionEnabled&&store.state.value.processingWriteRevision>p.processingWriteRevision);check(HeadphoneProfileStore(c).state.value.transientProtectionEnabled);store.setTransientProtection(false);check(!HeadphoneProfileStore(c).state.value.transientProtectionEnabled)
    }
    println("R27.31 TRANSIENT $n/$n PASS")
}
