package org.michimusic.player.wave2
import androidx.media3.common.*
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.*
import java.io.IOException
import java.nio.ByteBuffer
private var checks=0
private fun yes(v:Boolean,m:String){check(v){m};checks++}
private inline fun <reified T:Throwable> fails(f:()->Unit){try{f();error("expected ${T::class.simpleName}")}catch(e:Throwable){if(e !is T)throw e;checks++}}
private fun flac(bits:Int=32):Format {
 val r=96000; val a=ByteArray(34);a[1]=16;a[2]=16;a[10]=(r shr 12).toByte();a[11]=(r shr 4).toByte();a[12]=((r shl 4) or 2 or ((bits-1) shr 4)).toByte();a[13]=((bits-1) shl 4).toByte();return Format(MimeTypes.AUDIO_FLAC,r,2,listOf(a),encoderDelay=2,encoderPadding=3)
}
private fun alac(bits:Int):Format {val a=ByteBuffer.allocate(24).putInt(4096).put(0).put(bits.toByte()).put(40).put(10).put(14).put(2).putShort(255).putInt(0).putInt(0).putInt(48000).array();return Format(MimeTypes.AUDIO_ALAC,48000,2,listOf(a),encoderDelay=2,encoderPadding=3)}
private class Port:Wave2NativeDecoderPort {
 var opens=0;var flushes=0;val depths=mutableMapOf<Long,Int>();val closed=mutableListOf<Long>();val inputs=mutableListOf<List<Byte>>()
 var openZero=false;var decodeNull=false;var decodeThrows=false;var flushFalse=false;var closeThrows=false;var wrongSize=false;var decoded:ByteArray?=null
 override fun open(c:Wave2NativeLossless.Contract):Long {opens++;return if(openZero)0 else opens.toLong().also{depths[it]=c.bits}}
 override fun decode(handle:Long,data:ByteArray,size:Int):ByteArray?{inputs.add(data.take(size));if(decodeThrows)throw IOException("decode consumed");return if(decodeNull)null else decoded?.copyOf() ?: ByteArray(if(wrongSize)3 else 8){i->if(i%4<(32-depths.getValue(handle))/8)0 else data[0]}}
 override fun flush(handle:Long):Boolean{flushes++;return !flushFalse}
 override fun close(handle:Long){closed.add(handle);if(closeThrows&&handle==1L)throw IllegalStateException("close")}
}
private class Capture:TrackOutput {
 val formats=mutableListOf<Format>();val payloads=mutableListOf<List<Byte>>();val metadata=mutableListOf<List<Long>>();var failFormat=false;var failMetadata=false
 override fun durationUs(durationUs:Long){}
 override fun format(format:Format){if(failFormat)throw IOException("format");formats.add(format)}
 override fun sampleData(input:DataReader,length:Int,allowEndOfInput:Boolean,sampleDataPart:Int)=input.read(ByteArray(length),0,length)
 override fun sampleData(data:ParsableByteArray,length:Int,sampleDataPart:Int){val b=ByteArray(length);data.readBytes(b,0,length);payloads.add(b.toList())}
 override fun sampleMetadata(timeUs:Long,flags:Int,size:Int,offset:Int,cryptoData:TrackOutput.CryptoData?){if(failMetadata)throw IOException("metadata");metadata.add(listOf(timeUs,flags.toLong(),size.toLong(),offset.toLong()))}
}
private class Output:ExtractorOutput {val captures=mutableMapOf<Int,Capture>();override fun track(id:Int,type:Int):TrackOutput=captures.getOrPut(id){Capture()};override fun endTracks(){};override fun seekMap(map:SeekMap){}}
private class Delegate:Extractor {
 lateinit var out:ExtractorOutput;var action:()->Int={0};var reads=0;var seeks=0;var releases=0;var failSeek=false;var failRelease=false
 override fun sniff(input:ExtractorInput)=true;override fun init(output:ExtractorOutput){out=output};override fun read(input:ExtractorInput,position:PositionHolder):Int{reads++;return action()};override fun seek(position:Long,timeUs:Long){seeks++;if(failSeek)throw IOException("seek")};override fun release(){releases++;if(failRelease)throw IOException("release")}
}
private class Rig(window: Wave2CueExactPcmWindow? = null, timing: Wave2AlacExactTiming? = null, confirm: ((String,Wave2CueExactPcmWindow.Bounds)->Boolean)? = null) {val p=Port();val d=Delegate();val out=Output();val x=Wave2NativeLosslessExtractor(d,p,window,confirm,timing);init{x.init(out)};fun track(id:Int=1)=d.out.track(id,C.TRACK_TYPE_AUDIO);fun read()=x.read(ExtractorInput{_,_,_->-1},PositionHolder());fun perform(action:()->Unit){d.action={action();0};read()}}
private fun TrackOutput.feed(vararg bytes:Int)=sampleData(ParsableByteArray(ByteArray(bytes.size){bytes[it].toByte()}),bytes.size,0)
private fun TrackOutput.commit(size:Int,offset:Int=0,time:Long=123)=sampleMetadata(time,1,size,offset,null)
private fun exactFlac(rate:Int,bits:Int,total:Long):Format {
 val a=flac(bits).initializationData.single().copyOf()
 a[2]=18; a[3]=0 // STREAMINFO max block size 4608 frames
 a[10]=(rate shr 12).toByte();a[11]=(rate shr 4).toByte();a[12]=((rate shl 4) or 2 or ((bits-1) shr 4)).toByte()
 a[13]=(((bits-1) shl 4) or (total shr 32).toInt()).toByte()
 for(i in 14..17)a[i]=(total shr ((17-i)*8)).toByte()
 return Format(MimeTypes.AUDIO_FLAC,rate,2,listOf(a))
}
private fun exactCues(){
 // Production decoder wrapper + PCM window. Independent deterministic oracle:
 // concatenate two clipped sessions, compare every byte to original interleaved PCM.
 for(rate in listOf(44100,48000,88200,96000,176400,192000,384000)) for(bits in listOf(16,24,32)) for(block in listOf(16,257,4096,4608)){
  val splitCd=3L;val split=splitCd*(rate/75);val total=split+block+11L
  val source=ByteArray((total*8).toInt()){i->if(i%4<(32-bits)/8)0 else ((i*71+17) xor (i/8)).toByte()}
  val f=exactFlac(rate,bits,total)
  val ts:(Long)->Long={it*1_000_000/rate}
  fun play(window:Wave2CueExactPcmWindow, seek:Long=0L, firstBlock:Long=0L): Pair<List<Byte>,List<List<Long>>> {
   val r=Rig(window);val t=r.track();r.perform{t.format(f)}
   if(seek!=0L)r.x.seek(99,seek)
   var at=firstBlock
   while(at<total){
    val end=minOf(total,at+block);r.p.decoded=source.copyOfRange((at*8).toInt(),(end*8).toInt())
    // If the bounded window has already ended, read() returns EOS before touching delegate.
    r.d.action={t.feed(1);t.commit(1,time=ts(at));0}
    if(r.read()==Extractor.RESULT_END_OF_INPUT)break
    at=end
   }
   r.d.action={Extractor.RESULT_END_OF_INPUT};yes(r.read()==Extractor.RESULT_END_OF_INPUT,"CUE EOS")
   val capture=r.out.captures.getValue(1)
   yes(r.p.opens==1,"one native decoder")
   yes(capture.formats.single().encoderDelay==0&&capture.formats.single().encoderPadding==0,"no double trim")
   val result=capture.payloads.flatten() to capture.metadata.toList()
   r.x.release();yes(r.p.closed==listOf(1L),"CUE close once")
   return result
  }
  val a=play(Wave2CueExactPcmWindow(0,splitCd))
  val b=play(Wave2CueExactPcmWindow(splitCd,null))
  yes(a.first==source.take((split*8).toInt()),"left exact bytes $rate/$bits/$block")
  yes(b.first==source.drop((split*8).toInt()),"right exact bytes $rate/$bits/$block")
  yes(a.first+b.first==source.toList(),"album exact concatenation")
  yes(b.second.first().first()==ts(split),"first right timestamp exact")
  val wanted=split+7
  val seek=play(Wave2CueExactPcmWindow(splitCd,null),ts(wanted),wanted/block*block)
  yes(seek.first==source.drop((wanted*8).toInt()),"fresh seek exact PCM")
  yes(seek.second.first().first()==ts(wanted),"fresh seek timestamp")
 }
 val f=exactFlac(44100,24,5000)
 run {
  var calls=0;val r=Rig(Wave2CueExactPcmWindow(1,2)){sig,b->calls++;yes(sig.startsWith("native:flac:24:"),"exact callback signature");yes(b.first==588L&&b.end==1176L,"exact callback bounds");false}
  val t=r.track();fails<ParserException>{r.perform{t.format(f)}};yes(calls==1&&r.p.opens==0,"rejected occurrence never opens decoder");r.x.release()
 }
 fun badFormat(f:Format,window:Wave2CueExactPcmWindow=Wave2CueExactPcmWindow(1,2)){
  val r=Rig(window);val t=r.track();fails<ParserException>{r.perform{t.format(f)}};yes(r.p.opens==0,"reject before native open");r.x.release()
 }
 badFormat(f.copy(encoderDelay=1));badFormat(f.copy(encoderPadding=1));badFormat(alac(24));badFormat(exactFlac(44101,24,5000));badFormat(exactFlac(44100,24,0));badFormat(exactFlac(44100,20,5000));badFormat(f,Wave2CueExactPcmWindow(10,null))
 // Discontinuous, non-canonical timestamps, truncated source, impossible seek.
 for(mode in 0..5){
  val r=Rig(Wave2CueExactPcmWindow(1,2));val t=r.track();r.perform{t.format(f)}
  val ts:(Long)->Long={it*1_000_000/44100}
  r.p.decoded=ByteArray(600*8)
  when(mode){
   0->fails<ParserException>{r.perform{t.feed(1);t.commit(1,time=ts(589))}}
   1->fails<ParserException>{r.perform{t.feed(1);t.commit(1,time=1)}}
   2->{r.perform{t.feed(1);t.commit(1,time=0)};fails<ParserException>{r.perform{t.feed(1);t.commit(1,time=ts(601))}}}
   3->{r.perform{t.feed(1);t.commit(1,time=0)};fails<ParserException>{r.perform{t.feed(1);t.commit(1,time=ts(599))}}}
   4->{r.perform{t.feed(1);t.commit(1,time=0)};r.d.action={-1};fails<ParserException>{r.read()}}
   5->fails<ParserException>{r.x.seek(0,ts(1177))}
  }
  fails<ParserException>{r.read()};r.x.release()
 }
 // The final CUE clip must see real EOF, not merely reach the declared total.
 run{val r=Rig(Wave2CueExactPcmWindow(0,null));val t=r.track();r.perform{t.format(exactFlac(44100,24,16))};r.p.decoded=ByteArray(16*8);r.perform{t.feed(1);t.commit(1,time=0)};r.p.decoded=ByteArray(8);fails<ParserException>{r.perform{t.feed(2);t.commit(1,time=16L*1_000_000/44100)}};r.x.release()}
 run{val r=Rig(Wave2CueExactPcmWindow(0,null));val t=r.track();fails<ParserException>{r.perform{t.feed(1)}};yes(r.out.captures.getValue(1).payloads.isEmpty(),"no raw bypass");r.x.release()}
}
private fun exactAlacCues(){
 fun stts(vararg runs: Pair<Int,Int>):ByteArray = ByteBuffer.allocate(8+8*runs.size).putInt(0).putInt(runs.size).also{b->runs.forEach{(n,d)->b.putInt(n).putInt(d)}}.array()
 val raw=stts(2 to 4096,1 to 13)
 val total=8205L
 fun proof(payload:ByteArray=raw,scale:Long=48000,duration:Long=total,count:Long=3,max:Int=4096,
   single:Boolean=true,edits:Boolean=false,ctts:Boolean=false)=Wave2AlacExactTiming.fromSttsPayload(payload,48000,scale,duration,count,max,single,edits,ctts)
 val timing=proof()
 // The immutable run table is independent of the demuxer buffer and never expands per packet.
 val mutable=raw.copyOf();val immutable=proof(mutable);mutable.fill(0)
 val ts:(Long)->Long={it*1_000_000L/48000}
 yes(immutable.exactPacketStart(ts(8192),13)==8192L,"ALAC table immutable")
 yes(timing.exactPacketStart(0,4096)==0L,"first packet")
 yes(timing.exactPacketStart(ts(4096),4096)==4096L,"second packet")
 yes(timing.exactPacketStart(ts(8192),13)==8192L,"short terminal packet")
 for (bad in listOf<()->Unit>(
   {proof(scale=1000)}, {proof(duration=total-1)}, {proof(count=4)}, {proof(max=4095)}, {proof(single=false)},
   {proof(edits=true)}, {proof(ctts=true)}, {proof(raw.copyOf(raw.size-1))}, {proof(raw+byteArrayOf(0))},
   {proof(raw.copyOf().also{it[0]=1})}, {proof(stts(0 to 4096,1 to 13))}, {proof(stts(-1 to 4096))},
   {proof(stts(2 to 0,1 to 13))}, {timing.exactPacketStart(ts(4095),4096)},
   {timing.exactPacketStart(ts(8192),14)}, {timing.exactPacketStart(ts(total),1)},
   {timing.exactPacketStart(1,4096)}, {timing.exactPacketStart(Long.MAX_VALUE,4096)})) fails<IllegalArgumentException>(bad)
 for (bits in listOf(16,24,32)) {
   val format=alac(bits).copy(encoderDelay=0,encoderPadding=0)
   val original=ByteArray((total*8).toInt()){i->if(i%4<(32-bits)/8)0 else (i*29+17).toByte()}
   fun play(window:Wave2CueExactPcmWindow, seek:Long=0, startPacket:Long=0):List<Byte>{
     val r=Rig(window,timing);val t=r.track();r.perform{t.format(format)}
     if(seek>0)r.x.seek(99,ts(seek))
     for((at,n) in listOf(0L to 4096,4096L to 4096,8192L to 13)) {
       if(at<startPacket)continue
       r.p.decoded=original.copyOfRange((at*8).toInt(),((at+n)*8).toInt())
       r.d.action={t.feed(1);t.commit(1,time=ts(at));0}
       if(r.read()==Extractor.RESULT_END_OF_INPUT)break
     }
     r.d.action={Extractor.RESULT_END_OF_INPUT};yes(r.read()==Extractor.RESULT_END_OF_INPUT,"ALAC exact EOS")
     val c=r.out.captures.getValue(1);yes(c.formats.single().encoderPadding==0,"one trim owner")
     val out=c.payloads.flatten();r.x.release();yes(r.p.closed==listOf(1L),"ALAC release")
     return out
   }
   val split=4480 // 7 CUE frames, in the second ALAC packet
   val a=play(Wave2CueExactPcmWindow(0,7));val b=play(Wave2CueExactPcmWindow(7,null))
   yes(a==original.take(split*8),"ALAC left sample-exact $bits")
   yes(b==original.drop(split*8),"ALAC right sample-exact $bits")
   yes(a+b==original.toList(),"ALAC exact join $bits")
   yes(play(Wave2CueExactPcmWindow(7,null),5001,4096)==original.drop(5001*8),"ALAC exact seek $bits")
   run{val r=Rig(Wave2CueExactPcmWindow(0,null),timing);val t=r.track();r.perform{t.format(format)};r.p.decoded=ByteArray(4095*8)
     fails<ParserException>{r.perform{t.feed(1);t.commit(1,time=0)}};yes(r.out.captures.getValue(1).payloads.isEmpty(),"no PCM on table mismatch");fails<ParserException>{r.read()};r.x.release()}
   run{val r=Rig(Wave2CueExactPcmWindow(0,null),timing);val t=r.track();r.perform{t.format(format)};r.p.decoded=ByteArray(4096*8)
     r.perform{t.feed(1);t.commit(1,time=0)};fails<ParserException>{r.perform{t.feed(1);t.commit(1,time=0)}};r.x.release()}
   run{val r=Rig(Wave2CueExactPcmWindow(0,null));val t=r.track();fails<ParserException>{r.perform{t.format(format)}};yes(r.p.opens==0,"ALAC no proof never opens");r.x.release()}
 }
}
private class Mp4Input(private val data:ByteArray, var at:Int=0, private val declaredLength:Long=data.size.toLong()):ExtractorInput {
 var bytesRead=0; var failAt:Int?=null
 override fun getPosition()=at.toLong()
 override fun getLength()=declaredLength
 override fun read(buffer:ByteArray,offset:Int,length:Int):Int {
  if(failAt==at){failAt=null;throw IOException("injected metadata IO")}
  if(at>=data.size)return -1
  val n=minOf(length,data.size-at,257)
  data.copyInto(buffer,offset,at,at+n);at+=n;bytesRead+=n;return n
 }
}
private fun inspectMp4(bytes:ByteArray, declaredLength:Long=bytes.size.toLong()): Pair<Wave2AlacMp4Proof,Int> {
 val scanner=Wave2AlacMp4Preflight();val input=Mp4Input(bytes,declaredLength=declaredLength);val seek=PositionHolder()
 repeat(1030){
  when(scanner.step(input,seek)){
   null->{check(input.at==0);return requireNotNull(scanner.proof) to input.bytesRead}
   Extractor.RESULT_SEEK->{check(seek.position in 0..bytes.size.toLong());input.at=seek.position.toInt()}
   Extractor.RESULT_CONTINUE->Unit
   else->error("unexpected preflight result")
  }
 }
 error("unbounded preflight")
}
private fun realMp4Tests(dir:java.io.File){
 val start=checks
 fun read(name:String)=dir.resolve(name).readBytes()
 fun findType(b:ByteArray,type:String):Int {
  val t=type.toByteArray(Charsets.ISO_8859_1)
  return (4..b.size-4).first{p->(0..3).all{b[p+it]==t[it]}}
 }
 fun mutate(b:ByteArray,type:String,rel:Int,value:Int):ByteArray=b.copyOf().also{ByteBuffer.wrap(it).putInt(findType(it,type)+rel,value)}
 fun cookie(b:ByteArray):ByteArray {
  val p=(4..b.size-32).first{p->ByteBuffer.wrap(b).getInt(p-4)==36 && String(b,p,4,Charsets.ISO_8859_1)=="alac"}
  return b.copyOfRange(p-4,p+32)
 }
 for(name in listOf("fast","tail","hires")){
  val file=read("$name.m4a");val (proof,readBytes)=inspectMp4(file)
  var opens=0;var closes=0;var checkpoints=0
  val independentlyInspected=Wave2AlacMp4Preflight.inspect(open={pos,consume->
   opens++
   val input=Mp4Input(file);input.at=pos.toInt()
   try {consume(input)} finally {closes++}
  },checkpoint={checkpoints++})
  yes(independentlyInspected.metadataDigest==proof.metadataDigest,"independent M4A inspection matches playback $name")
  yes(opens==closes&&opens in 2..128&&checkpoints>opens,"bounded open/close $name")
  fails<java.util.concurrent.CancellationException>{Wave2AlacMp4Preflight.inspect(open={_,_->error("opened after cancellation")},checkpoint={throw java.util.concurrent.CancellationException()})}
  fails<ParserException>{Wave2AlacMp4Preflight.inspect(open={pos,consume->val input=Mp4Input(file,declaredLength=if(pos==0L)file.size.toLong() else file.size.toLong()+1);input.at=pos.toInt();consume(input)})}

  val rows=dir.resolve("$name.tsv").readLines().map{it.split("\t").map(String::toLong)}
  val rate=rows.first()[0].toInt();val channels=rows.first()[1].toInt();val bits=rows.first()[2].toInt()
  val packets=rows.drop(1);val total=packets.sumOf{it[1]}
  yes(proof.timing.rate==rate&&proof.timing.totalFrames==total,"real MP4 duration $name")
  yes(readBytes<file.size,"mdat skipped $name")
  val wrappedCookie=cookie(file);val rawCookie=wrappedCookie.copyOfRange(12,36)
  yes(proof.matchesCookie(wrappedCookie)&&proof.matchesCookie(rawCookie),"real ALAC cookie $name")
  yes(!proof.matchesCookie(rawCookie.copyOf().also{it[5]=(if(bits==16)24 else 16).toByte()}),"different cookie rejected")
  packets.forEachIndexed{i,(pts,n,_,size)->
   val ts=pts*1_000_000L/rate
   yes(proof.timing.exactPacketStart(ts,n.toInt())==pts&&proof.timing.packetAt(ts).index==i.toLong(),"ffprobe packet timing $name")
   proof.checkCompressedPacket(ts,size.toInt());yes(true,"ffprobe packet size $name")
   fails<IllegalArgumentException>{proof.checkCompressedPacket(ts,size.toInt()+1)}
  }
  val original=read("$name.pcm");val frameBytes=channels*4
  yes(original.size.toLong()==total*frameBytes,"real reference PCM geometry")
  fun run(window:Wave2CueExactPcmWindow, rejectCookie:Boolean=false, seekFrame:Long=0, rejectPacket:Boolean=false):List<Byte>{
   val d=Delegate(); val p=Port(); val out=Output();var confirmed=0
   val x=Wave2NativeLosslessExtractor(d,p,window,{_,_->true},confirmAlacMetadata={digest->confirmed++;digest==proof.metadataDigest})
   x.init(out);val input=Mp4Input(file);val seek=PositionHolder()
   var track:TrackOutput?=null
   d.action={
    yes(input.at==0&&confirmed==1,"delegate starts only after proof and rewind")
    track=d.out.track(1,C.TRACK_TYPE_AUDIO)
    val c=if(rejectCookie)rawCookie.copyOf().also{it[5]=(if(bits==16)24 else 16).toByte()} else rawCookie
    track!!.format(Format(MimeTypes.AUDIO_ALAC,rate,channels,listOf(c)))
    Extractor.RESULT_CONTINUE
   }
   try{
    fun pump(){repeat(1030){
     val result=x.read(input,seek)
     if(result==Extractor.RESULT_SEEK)input.at=seek.position.toInt()
     if(track!=null)return
     yes(p.opens==0&&out.captures.isEmpty()&&d.reads==0,"preflight no PCM")
    };error("delegate never reached")}
    if(rejectCookie){fails<ParserException>{pump()};yes(p.opens==0,"bad cookie never opens decoder");return emptyList()}
    pump();yes(p.opens==1,"exact ALAC native decoder opened once")
    if(seekFrame>0){val packet=packets.last{it[0]<=seekFrame};x.seek(packet[2],seekFrame*1_000_000L/rate)}
    for((pts,n,pos,size) in packets){
     if(pts+n<=seekFrame)continue
     val at=(pts*frameBytes).toInt();p.decoded=original.copyOfRange(at,at+(n*frameBytes).toInt())
     d.action={val packet=file.copyOfRange(pos.toInt(),(pos+size).toInt()-(if(rejectPacket)1 else 0));track!!.sampleData(ParsableByteArray(packet),packet.size,0);track!!.commit(packet.size,time=pts*1_000_000L/rate);Extractor.RESULT_CONTINUE}
     if(rejectPacket){fails<ParserException>{x.read(input,seek)};yes(p.inputs.isEmpty()&&out.captures.getValue(1).payloads.isEmpty(),"bad compressed size rejected before JNI/PCM");return emptyList()}
     if(x.read(input,seek)==Extractor.RESULT_END_OF_INPUT)break
    }
    d.action={Extractor.RESULT_END_OF_INPUT};yes(x.read(input,seek)==Extractor.RESULT_END_OF_INPUT,"exact EOS")
    return out.captures.getValue(1).payloads.flatten()
   }finally{x.release()}
  }
  val split=7*(rate/75)*frameBytes
  val left=run(Wave2CueExactPcmWindow(0,7));val right=run(Wave2CueExactPcmWindow(7,null))
  yes(left==original.take(split)&&right==original.drop(split)&&left+right==original.toList(),"real PCM reference join $name")
  val seekFrame=7L*(rate/75)+19
  yes(run(Wave2CueExactPcmWindow(7,null),seekFrame=seekFrame)==original.drop((seekFrame*frameBytes).toInt()),"real PCM reference seek $name")
  run(Wave2CueExactPcmWindow(0,7),true)
  run(Wave2CueExactPcmWindow(0,7),rejectPacket=true)
 }
 val good=read("fast.m4a")
 fun reopened(bytes:ByteArray):Wave2AlacMp4Proof = Wave2AlacMp4Preflight.inspect(open={pos,consume->val input=Mp4Input(bytes);input.at=pos.toInt();consume(input)})
 for(name in listOf("edit","aac","fragment","multi")) {
  fails<ParserException>{inspectMp4(read("$name.m4a"))}
  fails<ParserException>{reopened(read("$name.m4a"))}
 }
 // Real bytes through the production local adapter, Android DataSource doubles.
 kotlinx.coroutines.runBlocking {
  val fixture=androidx.media3.datasource.LocalInspectionFixture
  val ctx=android.content.Context()
  for(name in listOf("fast","tail","hires","edit","aac","fragment","multi")) {
   val path=dir.resolve("$name.m4a")
   val content="content://fixture/$name"
   fixture.contentFiles[content]=path
   for(uri in listOf(path.toURI().toString(),content)) {
    fixture.reset()
    val found=Wave2AlacLocalInspection.digest(ctx,android.net.Uri.parse(uri))
    val expected=if(name in setOf("fast","tail","hires"))inspectMp4(path.readBytes()).first.metadataDigest else null
    yes(found==expected,"local classification $name")
    yes(fixture.opens==fixture.closes&&fixture.active==0&&fixture.opens in 1..128,"local descriptor closure $name")
   }
  }
  val local=android.net.Uri.parse(dir.resolve("fast.m4a").toURI().toString())
  for(fault in 0..2) {
   fixture.reset();fixture.unknownLength=fault==0;fixture.failOpen=fault==1;fixture.wrongUri=fault==2
   yes(Wave2AlacLocalInspection.digest(ctx,local)==null,"local inspection fail closed $fault")
   yes(fixture.opens==fixture.closes&&fixture.active==0,"failure closes descriptor $fault")
  }
  fixture.reset()
  yes(Wave2AlacLocalInspection.digest(ctx,android.net.Uri.parse("https://example.invalid/a.m4a"))==null&&fixture.opens==0,"network never opened")
  yes(Wave2AlacLocalInspection.digest(ctx,android.net.Uri.parse("content://fixture/revoked"))==null&&fixture.opens==fixture.closes,"revoked grant closed")
  fixture.reset()
  val cancelled=kotlinx.coroutines.Job().also{it.cancel()}
  try { kotlinx.coroutines.withContext(cancelled){Wave2AlacLocalInspection.digest(ctx,local)};error("expected cancellation") }
  catch(_:java.util.concurrent.CancellationException){yes(fixture.opens==0,"cancelled inspection opens no resource")}
 }

 for(bad in listOf(
   mutate(good,"mdhd",16,1000), // timescale mismatch
   mutate(good,"stsz",12,4), // sample count mismatch
   mutate(good,"stsc",20,2), // wrong description
   mutate(good,"stco",12,0), // chunk points outside mdat
   mutate(good,"stts",16,0), // invalid delta
   mutate(good,"moov",-4,Int.MAX_VALUE),
   mutate(good,"ftyp",-4,4),
   good.copyOf(good.size-1),
   good+byteArrayOf(0,0,0,8,109,111,111,102), // trailing fragment
   good+byteArrayOf(0,0,0,8,109,111,111,118), // duplicate moov
   good+byteArrayOf(0,0,0,1,102,114,101,101,-1,-1,-1,-1,-1,-1,-1,-1)
 ))fails<ParserException>{inspectMp4(bad)}
 fails<ParserException>{inspectMp4(good,-1)}
 // Read retry after a partially consumed moov box must restart that box.
 run{val scanner=Wave2AlacMp4Preflight();val input=Mp4Input(good);val seek=PositionHolder()
  yes(scanner.step(input,seek)==Extractor.RESULT_SEEK,"skip ftyp");input.at=seek.position.toInt()
  input.failAt=input.at+8
  fails<IOException>{scanner.step(input,seek)}
  yes(scanner.step(input,seek)==Extractor.RESULT_SEEK,"retry returns to box start")
  input.at=seek.position.toInt();repeat(20){val r=scanner.step(input,seek);if(r==Extractor.RESULT_SEEK)input.at=seek.position.toInt()}
  yes(scanner.proof?.metadataDigest==inspectMp4(good).first.metadataDigest,"retry proof identical")
 }
 println("WAVE2_REAL_ALAC_MP4=${checks-start}/${checks-start} PASS (real MP4/FFmpeg reference PCM, stub demuxer/JNI)")
}
fun main(args:Array<String>){
 if(args.isNotEmpty())aacGaplessCases(java.io.File(args[0]))
 if(args.isNotEmpty())realMp4Tests(java.io.File(args.single()))

 for(f in listOf(flac(16),flac(24),flac(32),alac(16),alac(24),alac(32))){
  val r=Rig();val t=r.track();r.perform{t.format(f)};val c=r.out.captures.getValue(1)
  yes(r.p.opens==1,"single decoder");yes(c.formats.single().sampleMimeType==MimeTypes.AUDIO_RAW,"raw projection");yes(c.formats.single().pcmEncoding==22,"integer PCM");yes(c.formats.single().encoderDelay==2&&c.formats.single().encoderPadding==3,"trim retained");yes(c.formats.single().initializationData.isEmpty(),"no compressed cookie")
  val projected=c.formats.single();val sig=Wave2NativeLossless.projectedSignature(projected)
  yes(sig!=null&&sig==Wave2NativeLossless.declaredProjectionSignature(f,requireNotNull(Wave2NativeLossless.contract(f))),"trim identity authenticated")
  yes(Wave2NativeLossless.projectedSignature(projected.copy(encoderDelay=0))==null,"delay tampering")
  yes(Wave2NativeLossless.projectedSignature(projected.copy(encoderPadding=4))==null,"padding tampering")
  r.perform{t.format(f.copy(initializationData=f.initializationData.map{it.copyOf()},label="new"))};yes(r.p.opens==1&&c.formats.size==1,"metadata update")
  r.perform{t.feed(1,2,3,4);t.commit(2,2);t.feed(5);t.commit(3,0,456)};yes(r.p.inputs==listOf(listOf<Byte>(1,2),listOf<Byte>(3,4,5)),"lookahead exact");val bits=requireNotNull(Wave2NativeLossless.contract(f)).bits;yes(c.payloads==listOf(1,3).map{v->List<Byte>(8){i->if(i%4<(32-bits)/8)0 else v.toByte()}},"payload exact");yes(c.metadata==listOf(listOf(123L,1L,8L,0L),listOf(456L,1L,8L,0L)),"metadata rewritten")
  r.perform{t.feed(6,7)};r.x.seek(10,200);yes(r.p.flushes==1&&r.d.seeks==1,"seek flush");r.perform{t.feed(8);t.commit(1)};yes(r.p.inputs.last()==listOf<Byte>(8),"seek discards staging");r.d.action={-1};yes(r.read()==-1,"clean EOS");r.x.release();r.x.release();yes(r.p.closed==listOf(1L)&&r.d.releases==1,"release once")
 }
 for(op in listOf<(Rig,TrackOutput)->Unit>({_,t->t.feed(1);t.commit(2)},{_,t->t.feed(1,2);t.commit(1,0)},{_,t->t.feed(1);t.sampleMetadata(0,C.BUFFER_FLAG_ENCRYPTED,1,0,null)},{_,t->t.feed(1);t.format(flac(24))},{_,t->t.format(flac().copy(encoderDelay=5))},{_,t->t.sampleData(ParsableByteArray(byteArrayOf(1)),2,0)},{_,t->t.sampleData(ParsableByteArray(byteArrayOf(1)),1,1)},{_,t->t.sampleData(DataReader{_,_,_->8},1,true,0)},{_,t->t.sampleData(ParsableByteArray(ByteArray(4*1024*1024+1)),4*1024*1024+1,0)},{r,t->r.p.decodeNull=true;t.feed(1);t.commit(1)},{r,t->r.p.wrongSize=true;t.feed(1);t.commit(1)})){
  val r=Rig();val t=r.track();r.perform{t.format(flac())};fails<ParserException>{r.perform{op(r,t)}};val n=r.d.reads;fails<ParserException>{r.read()};yes(r.d.reads==n,"no delegate retry");yes(r.out.captures.getValue(1).metadata.isEmpty(),"no malformed PCM");r.x.release();yes(r.p.closed==listOf(1L),"failure release")
 }
 run{val r=Rig();val t=r.track();r.perform{t.format(flac());t.feed(1)};r.d.action={-1};fails<ParserException>{r.read()};r.x.release()}
 run{val r=Rig();val t=r.track();r.perform{t.format(flac())};r.p.decodeThrows=true;fails<IOException>{r.perform{t.feed(1);t.commit(1)}};fails<ParserException>{r.read()};yes(r.p.inputs.size==1,"packet consumed once");r.x.release()}
 run{val r=Rig();val t=r.track();r.perform{t.format(flac())};r.out.captures.getValue(1).failMetadata=true;fails<IOException>{r.perform{t.feed(1);t.commit(1)}};fails<ParserException>{r.read()};yes(r.p.inputs.size==1,"no duplicate PCM");r.x.release()}
 run{val r=Rig();val t=r.track();r.out.captures.getValue(1).failFormat=true;fails<IOException>{r.perform{t.format(flac())}};fails<ParserException>{r.read()};r.x.release();yes(r.p.closed==listOf(1L),"unpublished handle closed")}
 run{val r=Rig();val t=r.track();r.p.openZero=true;fails<ParserException>{r.perform{t.format(flac())}};r.x.release();yes(r.p.closed.isEmpty(),"never close invalid handle")}
 run{val r=Rig();val t=r.track();r.perform{t.format(flac())};r.p.flushFalse=true;fails<ParserException>{r.x.seek(0,0)};fails<ParserException>{r.read()};yes(r.d.seeks==0,"no partial delegate seek");r.x.release()}
 run{val r=Rig();val t=r.track();r.perform{t.format(flac())};r.d.failSeek=true;fails<IOException>{r.x.seek(0,0)};fails<ParserException>{r.read()};r.x.release()}
 run{val r=Rig();val t=r.track();r.perform{t.format(flac())};r.d.action={throw IOException("source")};fails<IOException>{r.read()};r.perform{t.feed(1);t.commit(1)};yes(r.p.inputs.size==1,"upstream retry");r.x.release()}
 run{val r=Rig();val t=r.track();val o=r.track(2);r.perform{t.format(flac());o.format(alac(16))};r.d.failRelease=true;r.p.closeThrows=true;fails<IOException>{r.x.release()};yes(r.p.closed==listOf(1L,2L),"all releases attempted");r.x.release();yes(r.p.closed.size==2,"no close retry")}
 run{val r=Rig();val t=r.track();r.perform{t.format(flac().copy(drmInitData=Any()));t.feed(2);t.commit(1)};yes(r.p.opens==0,"DRM stock");yes(r.out.captures.getValue(1).formats.single().sampleMimeType==MimeTypes.AUDIO_FLAC,"passthrough");r.x.release()}
 run{val r=Rig();fails<IllegalStateException>{r.x.init(r.out)};r.x.release();fails<ParserException>{r.read()}}
 run{val r=Rig();val t=r.track();r.perform{t.feed(1)};fails<ParserException>{r.perform{t.format(flac())}};yes(r.p.opens==0,"never mix stock data and PCM");r.x.release()}
 run{val r=Rig();val t=r.track();r.perform{t.sampleData(DataReader{_,_,_->1},1,true,0)};fails<ParserException>{r.perform{t.format(alac(16))}};yes(r.p.opens==0,"never project after stock reader");r.x.release()}
 run{val r=Rig();val t=r.track();r.perform{t.commit(1)};fails<ParserException>{r.perform{t.format(flac())}};yes(r.p.opens==0,"never project after stock metadata");r.x.release()}
 // Test the real extractor's authenticated marker and actual packet validation.
 for(source in listOf(flac(16),flac(24),flac(32),alac(16),alac(24),alac(32))){
  val f=source.copy(encoderDelay=0,encoderPadding=0);val c=requireNotNull(Wave2NativeLossless.contract(f))
  val r=Rig();val t=r.track();r.perform{t.format(f)};val output=r.out.captures.getValue(1);val projected=output.formats.single()
  val signature=Wave2NativeLossless.projectedSignature(projected)
  yes(signature==Wave2NativeLossless.declaredProjectionSignature(f,c)&&signature!=null,"metadata projection exact $c")
  yes(signature!!.startsWith("native:${c.name}:${c.bits}:"),"domain separated native identity")
  yes(Wave2NativeLossless.projectedSignature(projected.copy(sampleRate=44100))==null,"marker geometry tampering")
  yes(Wave2NativeLossless.projectedSignature(projected.copy(pcmEncoding=21))==null,"marker requires PCM32")
  yes(Wave2NativeLossless.projectedSignature(projected.copy(encoderPadding=1))==null,"marker trim prohibited")
  yes(Wave2NativeLossless.projectedSignature(projected.copy(codecs="michi-native-lossless/${c.name}/${c.bits}"))==null,"legacy marker prohibited")
  val marker=requireNotNull(projected.codecs)
  yes(Wave2NativeLossless.projectedSignature(projected.copy(codecs=marker.dropLast(1)+if(marker.last()=='a') 'b' else 'a'))==null,"forged tag prohibited")
  val padding=(32-c.bits)/8
  val pcm=ByteArray(8){i->if(i%4<padding) 0 else (i*71+129).toByte()};r.p.decoded=pcm
  r.perform{t.feed(1);t.commit(1)};yes(output.payloads.single()==pcm.toList(),"native PCM32 unchanged")
  if(padding>0){
   r.p.decoded=pcm.copyOf().also{it[4+padding-1]=1};fails<ParserException>{r.perform{t.feed(2);t.commit(1)}}
   yes(output.payloads.size==1&&output.metadata.size==1,"malformed padding not published")
   fails<ParserException>{r.read()}
  }
  r.x.release();yes(r.p.closed==listOf(1L),"projected handle released")
 }
 for(source in listOf(flac(20),alac(20))){
  val f=source.copy(encoderDelay=0,encoderPadding=0);val c=requireNotNull(Wave2NativeLossless.contract(f))
  yes(Wave2NativeLossless.declaredProjectionSignature(f,c)==null,"20 bit still unsupported in USB")
 }
 val before=checks;exactCues();println("WAVE2_NATIVE_CUE_EXACT=${checks-before}/${checks-before} PASS")
 val alacBefore=checks;exactAlacCues();println("WAVE2_ALAC_CUE_EXACT=${checks-alacBefore}/${checks-alacBefore} PASS")
 println("WAVE2_NATIVE_EXTRACTOR=$checks/$checks PASS (host JNI doubles; no real codecs)")
}
