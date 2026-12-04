package org.michimusic.player.wave2
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import org.michimusic.core.models.AudioProcessingMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
fun main() {
 var n=0
 fun test(name:String,f:()->Unit){f();n++;println("PASS $name")}
 fun pcm(vararg v:Float)=ByteBuffer.allocate(v.size*4).order(ByteOrder.nativeOrder()).apply{v.forEach{putFloat(it)};flip()}
 val base=Wave2TpdfAudioProcessor.Lease(1,C.ENCODING_PCM_16BIT,true,true,AudioProcessingMode.DSP,false,true,true)
 val fmt=AudioFormat(48000,2,C.ENCODING_PCM_FLOAT)
 var lease:Wave2TpdfAudioProcessor.Lease?=base
 fun p()=Wave2TpdfAudioProcessor({lease},123L)
 test("bypass gates"){for(l in listOf(null,base.copy(optIn=false),base.copy(upstreamModified=false),base.copy(exclusive=true),base.copy(mode=AudioProcessingMode.TRANSPARENT),base.copy(localAuthority=false),base.copy(soleQuantizer=false))){lease=l;check(p().configure(fmt)==AudioFormat.NOT_SET)};lease=base;check(p().configure(fmt.copy(encoding=C.ENCODING_PCM_16BIT))==AudioFormat.NOT_SET)}
 test("receipt and flush"){val a=p();check(a.configure(fmt).encoding==C.ENCODING_PCM_16BIT);check(a.currentReceipt()==null);a.flush();a.queueInput(pcm(.2f,-.2f));check(a.getOutput().remaining()==4);check(a.currentReceipt()?.frames==1L);a.flush();check(a.currentReceipt()==null)}
 test("packed 24 bit"){lease=base.copy(targetEncoding=C.ENCODING_PCM_24BIT);val a=p();a.configure(fmt);a.flush();a.queueInput(pcm(-1f,1f));check(a.getOutput().remaining()==6);check(a.currentReceipt()?.targetBits==24);lease=base}
 test("chunk continuity"){val a=p();val b=p();a.configure(fmt);b.configure(fmt);a.flush();b.flush();a.queueInput(pcm(*FloatArray(200){.1f}));val full=a.getOutput();val split=ByteBuffer.allocate(400);repeat(10){b.queueInput(pcm(*FloatArray(20){.1f}));split.put(b.getOutput())};split.flip();check(full==split)}
 test("revocation"){val a=p();a.configure(fmt);a.flush();a.queueInput(pcm(0f,0f));a.getOutput();lease=base.copy(generation=2);val x=pcm(0f,0f);check(runCatching{a.queueInput(x)}.isFailure);check(x.position()==0);check(a.currentReceipt()==null);lease=base}
 test("invalid frames"){val a=p();a.configure(fmt);a.flush();for(x in listOf(pcm(0f),pcm(0f,Float.NaN))){check(runCatching{a.queueInput(x)}.isFailure);check(x.position()==0)};check(a.currentReceipt()==null)}
 val cue="""FILE "a.flac" WAVE
TRACK 01 AUDIO
INDEX 01 00:00:00
FILE "b.flac" WAVE
TRACK 02 AUDIO
INDEX 01 00:00:00"""
 fun doc(s:String)=Wave2CueImportPolicy.AuthorizedDocument("$s.flac",s,"source","content://library/document/$s",1000)
 val d=listOf(doc("a"),doc("b"))
 fun match(d:List<Wave2CueImportPolicy.AuthorizedDocument>,text:String=cue,owned:(Wave2CueImportPolicy.AuthorizedDocument)->Boolean={true})=Wave2CueImportPolicy.previewExternal(text,d,owned)
 test("CUE ordered plan"){check(match(d.reversed())!!.segments.map{it.libraryTrackId}==listOf("a","b"))}
 test("CUE incomplete or extra"){check(match(d.take(1))==null);check(match(d+doc("c"))==null);check(match(listOf(d[0],d[0]))==null)}
 test("CUE revoked permission"){check(match(d,owned={it.trackId!="b"})==null);check(match(d,owned={error("revoked")})==null)}
 test("CUE aliases and owners"){check(match(listOf(d[0],d[1].copy(contentUri=d[0].contentUri)))==null);check(match(listOf(d[0],d[1].copy(trackId="a")))==null);check(match(listOf(d[0],d[1].copy(sourceId="other")))==null)}
 test("CUE malformed URI and nested paths"){check(match(listOf(d[0],d[1].copy(contentUri="content://")))==null);check(match(d,cue.replace("a.flac","folder/a.flac"))==null)}
 println("R2713=$n/$n PASS")
}
