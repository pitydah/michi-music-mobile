package org.michimusic.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.michimusic.core.models.Track
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow
import org.michimusic.mobile.playback.*

private var passed = 0
private fun checkCase(name: String, body: () -> Unit) { body(); passed++; println("PASS $name") }
private fun width(enc: Int) = when(enc) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; else -> 4 }
private fun pcm(enc: Int, frames: Int = 480): ByteBuffer = ByteBuffer.allocate(frames * 2 * width(enc)).order(ByteOrder.LITTLE_ENDIAN).apply {
    repeat(frames * 2) { when(enc) {
        C.ENCODING_PCM_16BIT -> putShort(16000)
        C.ENCODING_PCM_24BIT -> { put(0); put(0); put(64) }
        C.ENCODING_PCM_32BIT -> putInt(1073741824)
        else -> putFloat(0.5f)
    } }; flip()
}
private fun read(enc: Int, b: ByteBuffer): Double = when(enc) {
    C.ENCODING_PCM_16BIT -> b.short / 16000.0
    C.ENCODING_PCM_24BIT -> { val x=b.get().toInt() and 255;val y=b.get().toInt() and 255;val z=b.get().toInt(); ((z shl 16) or (y shl 8) or x) / 4194304.0 }
    C.ENCODING_PCM_32BIT -> b.int / 1073741824.0
    else -> b.float / 0.5
}
private fun processor(enc: Int): ReplayGainAudioProcessor = ReplayGainAudioProcessor().apply {
    configure(AudioProcessor.AudioFormat(48000,2,enc)); flush(); onSongChanged(Track(-6f,-12f))
}
fun main() {
    for(enc in listOf(C.ENCODING_PCM_16BIT,C.ENCODING_PCM_24BIT,C.ENCODING_PCM_32BIT,C.ENCODING_PCM_FLOAT)) {
        checkCase("format $enc: exact revision and rendered attenuation") {
            val p=processor(enc); val rev=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp())
            check(p.currentCausalReadback(rev)==null); p.queueInput(pcm(enc,10)); val r=p.currentCausalReadback(rev)!!
            check(r.frames==10L && r.rampFramesRemaining==0 && !r.bypassed)
            check(abs(read(enc,p.output.order(ByteOrder.LITTLE_ENDIAN))-10.0.pow(-6.0/20))<0.0001)
            check(p.currentCausalReadback(rev-1)==null)
        }
        checkCase("format $enc: retarget ramp is channel-coherent") {
            val p=processor(enc); p.queueInput(pcm(enc,1)); val rev=p.configureWithReceiptRevision(ReplayGainMode.ALBUM,ReplayGainPreAmp())
            p.queueInput(pcm(enc,100)); check(p.currentCausalReadback(rev)!!.rampFramesRemaining==380)
            val b=p.output.order(ByteOrder.LITTLE_ENDIAN); repeat(100) { check(read(enc,b)==read(enc,b)) }
            p.queueInput(pcm(enc,380)); check(p.currentCausalReadback(rev)!!.rampFramesRemaining==0)
        }
        checkCase("format $enc: seek, new song and stale revision") {
            val p=processor(enc); val rev=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp())
            p.queueInput(pcm(enc)); check(p.currentCausalReadback(rev)!=null); p.flush(); check(p.currentCausalReadback(rev)==null)
            p.queueInput(pcm(enc)); check(p.currentCausalReadback(rev)==null)
            val rev2=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp()); p.onSongChanged(Track(-2f,-3f)); p.queueInput(pcm(enc));check(p.currentCausalReadback(rev2)==null)
        }
    }
    checkCase("redundant DSP publication retains same causal revision") { val p=processor(C.ENCODING_PCM_16BIT);val r=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp());p.queueInput(pcm(C.ENCODING_PCM_16BIT));p.setDspPreampDb(0f);p.setUpstreamUnityProtection(false);p.isBypassed=false;check(p.currentCausalReadback(r)!=null) }
    checkCase("real DSP change revokes prior token") { val p=processor(C.ENCODING_PCM_16BIT);val r=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp());p.queueInput(pcm(C.ENCODING_PCM_16BIT));p.setDspPreampDb(-3f);p.queueInput(pcm(C.ENCODING_PCM_16BIT));check(p.currentCausalReadback(r)==null) }
    checkCase("bypass is identified as bypass rather than effect") { val p=processor(C.ENCODING_PCM_16BIT);p.isBypassed=true;val r=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp());p.queueInput(pcm(C.ENCODING_PCM_16BIT));check(p.currentCausalReadback(r)!!.bypassed);check(read(C.ENCODING_PCM_16BIT,p.output.order(ByteOrder.LITTLE_ENDIAN))==1.0) }
    checkCase("tagged preamp persists in rendered gain") { val p=processor(C.ENCODING_PCM_FLOAT);val r=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp(with=-3f));p.queueInput(pcm(C.ENCODING_PCM_FLOAT));check(abs(p.currentCausalReadback(r)!!.renderedGain-10.0.pow(-9.0/20))<1e-6); check(p.currentCausalReadback(r)!!.selectedTag==true) }
    checkCase("untagged preamp is applied only with no tag") { val p=processor(C.ENCODING_PCM_FLOAT);p.onSongChanged(Track());val r=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp(with=-10f,without=-4f));p.queueInput(pcm(C.ENCODING_PCM_FLOAT));check(abs(p.currentCausalReadback(r)!!.renderedGain-10.0.pow(-4.0/20))<1e-6); check(p.currentCausalReadback(r)!!.selectedTag==false) }
    checkCase("freshness expiry and refresh without new settled allocation") { var time=10L;val e=ReplayGainRenderEvidence{time};val rev=e.captureRevision();e.confirm(rev,1,0,0.5f);val a=e.freshSnapshot(rev)!!;time+=3_000_000_001L;check(e.freshSnapshot(rev)==null);e.confirm(rev,1,0,0.5f);check(e.freshSnapshot(rev)===a);time--;check(e.freshSnapshot(rev)==null) }
    checkCase("stale completion cannot resurrect a revoked receipt") { var time=100L;val e=ReplayGainRenderEvidence{time};val r=e.captureRevision();e.invalidate();e.confirm(r,100,0,0.5f);check(e.snapshot()==null);val n=e.captureRevision();e.confirm(n,5,2,0.75f);check(e.freshSnapshot(n)!!.rampFramesRemaining==2) }
    checkCase("empty invalid or non-finite receipt cannot certify PCM") { val e=ReplayGainRenderEvidence{10};val r=e.captureRevision();e.confirm(r,0,0,1f);e.confirm(r,1,-1,1f);e.confirm(r,1,0,Float.NaN);check(e.snapshot()==null) }
    checkCase("concurrent invalidation and completion preserves latest evidence") { repeat(100) { val e=ReplayGainRenderEvidence{1};val r=e.captureRevision(); val worker=Thread{e.confirm(r,1,0,0.5f)};worker.start();e.invalidate();worker.join();check(e.snapshot()==null) } }
    checkCase("OFF does not attribute DSP preamp to ReplayGain") { val p=processor(C.ENCODING_PCM_FLOAT);p.setDspPreampDb(-3f);val r=p.configureWithReceiptRevision(ReplayGainMode.OFF,ReplayGainPreAmp());p.queueInput(pcm(C.ENCODING_PCM_FLOAT));check(p.currentCausalReadback(r)!!.mode==ReplayGainMode.OFF);check(p.currentCausalReadback(r)!!.selectedTag==null) }
    checkCase("invalid infinite tag falls back to finite album tag") { val p=processor(C.ENCODING_PCM_FLOAT);p.onSongChanged(Track(Float.POSITIVE_INFINITY,-6f));val r=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp());p.queueInput(pcm(C.ENCODING_PCM_FLOAT));check(abs(p.currentCausalReadback(r)!!.renderedGain-10.0.pow(-6.0/20))<1e-6);check(p.currentCausalReadback(r)!!.selectedTag==true) }
    checkCase("editor confirms only the exact rendered revision and live occurrence") {
        val p=processor(C.ENCODING_PCM_FLOAT); val rev=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp(with=-3f))
        val c=SignalTruthEditorsReadbackCoordinator(); val kind=SignalTruthEditorKind.REPLAY_GAIN_OR_PREAMP
        val ctx=ControlFeedbackContext(true,1,"session",2,3); check(c.recordCommittedWrite(kind,ctx,rev)!=null)
        fun evidence(): ControlReadbackEvidence { val r=p.currentCausalReadback(rev);return ControlReadbackEvidence(true,r?.revision?:-1,r?.frames?:0,r!=null && r.rampFramesRemaining==0 && !r.bypassed) }
        check(c.projectForEditor(kind,ctx,evidence()).state==SignalTruthControlFeedbackState.PCM_PENDING)
        p.queueInput(pcm(C.ENCODING_PCM_FLOAT));check(c.projectForEditor(kind,ctx,evidence()).state==SignalTruthControlFeedbackState.APPLIED_CAUSAL)
        check(c.projectForEditor(kind,ctx.copy(mediaEpoch=3),evidence()).state==SignalTruthControlFeedbackState.REVOKED_CONTEXT_CHANGED)
        check(c.projectForEditor(kind,ctx,evidence()).state==SignalTruthControlFeedbackState.IDLE)
    }
    checkCase("new gain invalidates previous UI ticket despite continued PCM") {
        val p=processor(C.ENCODING_PCM_24BIT);val rev=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp());p.queueInput(pcm(C.ENCODING_PCM_24BIT))
        val c=SignalTruthEditorsReadbackCoordinator();val ctx=ControlFeedbackContext(true,1,"session",2,3);val kind=SignalTruthEditorKind.REPLAY_GAIN_OR_PREAMP
        c.recordCommittedWrite(kind,ctx,rev);val newer=p.configureWithReceiptRevision(ReplayGainMode.TRACK,ReplayGainPreAmp(with=-1f));p.queueInput(pcm(C.ENCODING_PCM_24BIT));val receipt=p.currentCausalReadback(newer)!!
        check(p.currentCausalReadback(rev)==null);check(c.projectForEditor(kind,ctx,ControlReadbackEvidence(true,receipt.revision,receipt.frames,true)).state==SignalTruthControlFeedbackState.PCM_PENDING)
    }
    println("R27.21 ReplayGain checks: $passed/$passed PASS")
}
