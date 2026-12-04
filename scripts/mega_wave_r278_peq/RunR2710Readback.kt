package org.michimusic.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

fun main() {
    var passed=0
    fun test(name:String, run:()->Unit) { run(); passed++; println("PASS R27.10 $name") }
    val store=HeadphoneProfileStore(Context())
    fun write()=store.state.value.processingWriteRevision
    fun committed()=store.state.value.committedProcessingWriteRevision
    test("committed write differs from in-memory slider until explicit persist") {
        val initial=write();check(initial>0 && initial==committed())
        store.editBand(0,store.state.value.bands[0].copy(gainDb=-4f),false)
        check(write()>initial && committed()==initial)
        val changed=write();store.persistCurrent();check(write()==changed && committed()==changed)
    }
    test("A-B-A and new store instance cannot reuse a write revision") {
        val band=store.state.value.bands[0];val a=write()
        store.editBand(0,band.copy(gainDb=-6f),true);val b=write();check(b>a)
        store.editBand(0,band,true);check(write()>b)
        check(HeadphoneProfileStore(Context()).state.value.processingWriteRevision>write())
    }
    test("metadata and persistence without audio changes do not rebuild PEQ") {
        val r=write();store.rename("new name");store.setCrossfeedAmount(.2f,true);store.persistCurrent()
        check(write()==r && committed()==r)
    }
    val proc=HeadphonePeqAudioProcessor();var allowed=true;val gate=HeadphonePeqAudioProcessor.RouteGate{allowed}
    proc.configure(AudioProcessor.AudioFormat(48000,1,C.ENCODING_PCM_16BIT));proc.flush()
    fun feed(n:Int){val b=ByteBuffer.allocate(n*2).order(ByteOrder.LITTLE_ENDIAN);repeat(n){b.putShort(2000)};b.flip();proc.queueInput(b);val out=proc.output;out.position(out.limit())}
    fun apply(){val s=store.state.value;proc.setProfile(s.bands,true,gate,s.requestedPreampDb,s.processingWriteRevision)}
    test("real renderer accepts the exact store revision then confirms only after PCM") {
        apply();val r=write();check(proc.hasAcceptedProfileWrite(r));check(proc.currentProfileRenderReceipt(r)==null)
        feed(480);check(proc.currentProfileRenderReceipt(r)?.frames==480L);check(proc.currentProfileRenderReceipt(r-1)==null)
    }
    test("A-B-A conflated update still forces a new receipt and stable PCM") {
        val previous=write();val b=store.state.value.bands[0];store.editBand(0,b.copy(gainDb=-3f),true);store.editBand(0,b,true)
        apply();val next=write();check(next!=previous && proc.hasAcceptedProfileWrite(next));check(proc.currentProfileRenderReceipt(previous)==null)
        check(proc.currentProfileRenderReceipt(next)==null);feed(240);check(proc.currentProfileRenderReceipt(next)==null)
        feed(32);check(proc.currentProfileRenderReceipt(next)?.frames==32L)
    }
    test("freshness, pause epoch and route revocation suppress receipt") {
        val r=write();check(proc.currentProfileRenderReceipt(r)!=null)
        check(proc.currentProfileRenderReceipt(r,System.nanoTime()+4_000_000_000L)==null)
        proc.invalidateRenderEvidence();check(proc.currentProfileRenderReceipt(r)==null);feed(32);check(proc.currentProfileRenderReceipt(r)!=null)
        allowed=false;check(!proc.hasAcceptedProfileWrite(r));check(proc.currentProfileRenderReceipt(r)==null);feed(32);check(proc.currentProfileRenderReceipt(r)==null)
    }
    test("neutral bypass never claims processing even if store revision is accepted") {
        allowed=true;store.selectPreset("Neutral");apply();val r=write();check(proc.hasAcceptedProfileWrite(r));feed(480);check(proc.currentProfileRenderReceipt(r)==null)
    }
    check(passed==7);println("R27.10 READBACK $passed/7 PASS")
}
