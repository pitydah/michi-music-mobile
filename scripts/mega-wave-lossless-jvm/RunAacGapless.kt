package org.michimusic.player.wave2

import androidx.media3.common.*
import androidx.media3.extractor.*
import androidx.media3.common.util.ParsableByteArray
import java.io.File

private class Input(val bytes:ByteArray):ExtractorInput {
 var at=0
 override fun getPosition()=at.toLong(); override fun getLength()=bytes.size.toLong()
 override fun read(dst:ByteArray,off:Int,len:Int):Int { val n=minOf(len,bytes.size-at);if(n==0)return -1;bytes.copyInto(dst,off,at,at+n);at+=n;return n }
}
private fun moov(b:ByteArray):ByteArray { var p=0;while(p<b.size){val n=Wave2AlacMp4Proof.u32(b,p).toInt();require(n>=8);if(Wave2AlacMp4Proof.type(b,p+4)=="moov")return b.copyOfRange(p+8,p+n);p+=n};error("moov") }
fun aacGaplessCases(dir:File) {
 var n=0;fun ok(v:Boolean){check(v){"AAC case ${n+1}"};n++}
 for((name,rate,frames) in listOf(Triple("aac-fast.m4a",44100,132357),Triple("aac-tail.m4a",48000,16017))) {
  val file=File(dir,name).readBytes();val m=moov(file)
  val proof=requireNotNull(Wave2AacGaplessProof.parse(m));val padding=(1024-frames%1024)%1024
  ok(proof.rate==rate&&proof.delay==1024&&proof.padding==padding)
  // Truncation at every prefix boundary near the metadata header must not invent trim.
  for(k in 0..minOf(50,m.size-1))ok(Wave2AacGaplessProof.parse(m.copyOf(k))==null)
  val asc=if(rate==44100) byteArrayOf(0x12,8,0x56,0xe5.toByte(),0) else byteArrayOf(0x11,0x88.toByte(),0x56,0xe5.toByte(),0)
  val fmt=Format(sampleMimeType="audio/mp4a-latm",sampleRate=rate,channelCount=1,initializationData=listOf(asc),encoderDelay=proof.delay,encoderPadding=proof.oldPadding,codecs="mp4a.40.2")
  fun project(format:Format,bytes:ByteArray=file):Format {
   val input=Input(bytes);val seek=PositionHolder();var projected:Format?=null;var read=0
   val target=object:TrackOutput {
    override fun durationUs(durationUs:Long){};override fun format(f:Format){projected=f}
    override fun sampleData(input:DataReader,length:Int,allowEndOfInput:Boolean,sampleDataPart:Int)=error("unexpected PCM")
    override fun sampleData(data:ParsableByteArray,length:Int,sampleDataPart:Int)=error("unexpected PCM")
    override fun sampleMetadata(timeUs:Long,flags:Int,size:Int,offset:Int,cryptoData:TrackOutput.CryptoData?)=error("unexpected PCM")
   }
   val delegate=object:Extractor {
    lateinit var out:ExtractorOutput
    override fun sniff(input:ExtractorInput)=true;override fun init(o:ExtractorOutput){out=o};override fun seek(position:Long,timeUs:Long){};override fun release(){}
    override fun read(i:ExtractorInput,s:PositionHolder):Int {ok(i.position==0L);read++;out.track(1,C.TRACK_TYPE_AUDIO).format(format);return Extractor.RESULT_END_OF_INPUT}
   }
   val x=Wave2AacGaplessExtractor(delegate);x.init(object:ExtractorOutput{override fun track(id:Int,type:Int)=target;override fun endTracks(){};override fun seekMap(map:SeekMap){}})
   repeat(1030){if(x.read(input,seek)==Extractor.RESULT_SEEK)input.at=seek.position.toInt();if(projected!=null){ok(read==1);x.release();return projected!!}}
   error("not reached")
  }
  ok(project(fmt).encoderPadding==padding)
  for(bad in listOf(fmt.copy(codecs="mp4a.40.5"),fmt.copy(encoderDelay=0),fmt.copy(encoderPadding=999),fmt.copy(sampleRate=32000),fmt.copy(drmInitData=Any()),fmt.copy(initializationData=listOf(byteArrayOf(0x12,0x0c)))))ok(project(bad)==bad)
  val truncated=file.copyOf(file.size-1);ok(project(fmt,truncated)==fmt)
 }
 println("AAC_GAPLESS_BACKPORT=$n/$n PASS (FFmpeg containers + extractor doubles)")
}
