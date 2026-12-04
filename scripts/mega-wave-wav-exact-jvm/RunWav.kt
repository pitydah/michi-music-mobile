package org.michimusic.player.wave2

import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.*
import java.io.IOException

private class InMemoryInput(private val bytes: ByteArray) : ExtractorInput {
    private var positionInt = 0
    private var peek = 0
    override val position: Long get() = positionInt.toLong()
    override val length: Long get() = bytes.size.toLong()
    override fun peekFully(data: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
        if (peek + length > bytes.size) return if (allowEndOfInput) false else error("EOF")
        bytes.copyInto(data, offset, peek, peek + length); peek += length; return true
    }
    override fun resetPeekPosition() { peek = positionInt }
    override fun readFully(data: ByteArray, offset: Int, length: Int) { check(readFully(data, offset, length, false)) }
    override fun readFully(data: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
        if (positionInt + length > bytes.size) return if (allowEndOfInput) false else throw IOException("EOF")
        bytes.copyInto(data, offset, positionInt, positionInt + length); positionInt += length; peek = positionInt; return true
    }
    override fun skipFully(bytes: Int) { require(positionInt + bytes <= this.bytes.size); positionInt += bytes; peek = positionInt }
    fun reposition(to: Long) { positionInt = to.toInt(); peek = positionInt }
}
private class Collector : ExtractorOutput, TrackOutput {
    lateinit var formatSeen: Format
    lateinit var map: SeekMap
    var ended = false
    var failMetadata = false
    val chunks = mutableListOf<ByteArray>()
    val times = mutableListOf<Long>()
    override fun track(id: Int, type: Int): TrackOutput = this
    override fun seekMap(map: SeekMap) { this.map = map }
    override fun endTracks() { ended = true }
    override fun format(format: Format) { formatSeen = format }
    override fun sampleData(data: ParsableByteArray, length: Int) { chunks += data.readBytes(length) }
    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: Any?) {
        if (failMetadata) throw IOException("partial sample publication")
        times += timeUs
    }
    fun pcm(): ByteArray = chunks.fold(ByteArray(0)) { acc, block -> acc + block }
}
private fun ascii(s: String) = s.toByteArray(Charsets.US_ASCII)
private fun le(n: Long, bytes: Int) = ByteArray(bytes) { (n ushr (it*8)).toByte() }
private fun chunk(id: String, data: ByteArray) = ascii(id)+le(data.size.toLong(),4)+data+ByteArray(data.size%2)
private fun fmt(ch: Int, bits: Int, rate: Int, ext: Boolean): ByteArray {
    val frame=ch*(bits/8)
    val basic=le(if(ext) 65534 else 1,2)+le(ch.toLong(),2)+le(rate.toLong(),4)+le(rate.toLong()*frame,4)+le(frame.toLong(),2)+le(bits.toLong(),2)
    return if (!ext) basic else basic+le(22,2)+le(bits.toLong(),2)+le(if(ch==1) 4 else 3,4)+byteArrayOf(1,0,0,0,0,0,16,0,128.toByte(),0,0,170.toByte(),0,56,155.toByte(),113)
}
private fun riff(vararg chunks: ByteArray): ByteArray {
    val body=chunks.fold(ascii("WAVE")) { a,b -> a+b }
    return ascii("RIFF")+le(body.size.toLong(),4)+body
}
private fun wav(pcm: ByteArray,ch: Int,bits: Int,rate: Int,ext:Boolean=false): ByteArray = riff(
    chunk("JUNK",byteArrayOf(7)),chunk("fmt ",fmt(ch,bits,rate,ext)),chunk("data",pcm),chunk("LIST",ascii("INFO")))
private class Run(val data:ByteArray,val window:Wave2CueExactPcmWindow,
    rawMarker:((Int,Int,Int)->String?)?=null,
    confirm:(Wave2WavPcm.AudioInfo,Wave2CueExactPcmWindow.Bounds)->Boolean={_,_->true}) {
    val input=InMemoryInput(data); val collector=Collector(); val extractor=MichiWavExactExtractor(window,confirm,rawMarker)
    init { extractor.init(collector); check(extractor.sniff(input)); check(input.position==0L) }
    fun step():Int {
        val h=PositionHolder(); val r=extractor.read(input,h)
        if(r==Extractor.RESULT_SEEK) input.reposition(h.position)
        return r
    }
    fun drain(){repeat(2000){if(step()==Extractor.RESULT_END_OF_INPUT)return};error("stuck")}
    fun prepare(){repeat(2000){if(collector.ended)return;check(step()!=Extractor.RESULT_END_OF_INPUT)};error("stuck preparing")}
    fun seek(us:Long){val point=collector.map.getSeekPoints(us).first; extractor.seek(point.position,us);input.reposition(point.position);collector.chunks.clear();collector.times.clear()}
}
private var passed=0
private fun test(name:String,block:()->Unit){block();passed++;println("PASS $name")}
private fun reject(data:ByteArray){val r=Run(data,Wave2CueExactPcmWindow(0,null));check(runCatching{r.drain()}.exceptionOrNull() is IOException);check(r.collector.chunks.isEmpty());check(runCatching{r.step()}.exceptionOrNull() is IOException)}
fun main(args:Array<String>){
    test("stopped_WAV_preflight_uses_header_only") {
        val pcm=ByteArray(48000*2*3);val bytes=wav(pcm,2,24,48000,true)
        var opens=0;var checkpoints=0
        val window=Wave2CueExactPcmWindow(1,3)
        val proof=Wave2RawCuePreflight.inspect("wav",window,{ position,consume ->
            opens++;val input=InMemoryInput(bytes);input.reposition(position);consume(input)
        },{checkpoints++}) as Wave2RawCueGeometry.Wav
        check(opens in 2..128 && checkpoints>opens && proof.validFor(window))
        check(proof.bounds.first==640L && proof.bounds.end==1920L && proof.info.declaredFrames==48000L)
        val live=Run(bytes,window,confirm={i,b->proof==Wave2RawCueGeometry.Wav(i,b)})
        live.drain();check(live.collector.pcm().size==1280*6)
    }
    test("stopped_WAV_preflight_rejects_duplicate_and_cancel") {
        val bad=riff(chunk("fmt ",fmt(2,16,48000,false)),chunk("data",ByteArray(8000)),chunk("data",ByteArray(8000)))
        val window=Wave2CueExactPcmWindow(0,null)
        fun opener(bytes:ByteArray):(Long,(ExtractorInput)->Unit)->Unit = {pos,use-> val input=InMemoryInput(bytes);input.reposition(pos);use(input)}
        check(runCatching{Wave2RawCuePreflight.inspect("wav",window,opener(bad))}.isFailure)
        val ok=wav(ByteArray(8000),2,16,48000)
        var n=0
        check(runCatching{Wave2RawCuePreflight.inspect("wav",window,opener(ok)){if(++n==3)throw java.util.concurrent.CancellationException()}}.exceptionOrNull() is java.util.concurrent.CancellationException)
        check(runCatching{Wave2RawCuePreflight.inspect("wav",window,{_,use->use(InMemoryInput(ok))})}.isFailure)
    }
    test("WAV_preflight_does_not_read_audio_payload") {
        val data=wav(ByteArray(48000*8),2,32,48000)
        val window=Wave2CueExactPcmWindow(0,1)
        val proof=Wave2RawCuePreflight.inspect("wav",window,{position,consume->val input=InMemoryInput(data);input.reposition(position);consume(input)}) as Wave2RawCueGeometry.Wav
        check(proof.bounds.end==640L && proof.info.dataBytes==384000L)
    }
    for(rate in listOf(44100,48000,96000,192000,384000)) for(ch in 1..2) for(bits in listOf(16,24,32)) for(ext in listOf(false,true)) {
        test("join_seek_${rate}_${ch}_${bits}_ext$ext") {
            val frame=ch*(bits/8);val split=rate/75*3;val total=split+1801
            val pcm=ByteArray(total*frame){((it*31L+it/7)%256).toByte()};val data=wav(pcm,ch,bits,rate,ext)
            val a=Run(data,Wave2CueExactPcmWindow(0,3));val b=Run(data,Wave2CueExactPcmWindow(3,null));a.drain();b.drain()
            check(a.collector.pcm().size==split*frame);check((a.collector.pcm()+b.collector.pcm()).contentEquals(pcm))
            check(b.collector.times.first()==40000L)
            val target=split+333;val us=target*1000000L/rate;b.seek(us);b.drain();check(b.collector.pcm().contentEquals(pcm.copyOfRange(target*frame,pcm.size)))
            b.seek(40000L);b.drain();check(b.collector.pcm().contentEquals(pcm.copyOfRange(split*frame,pcm.size)))
        }
    }
    val f=fmt(2,16,44100,false); val p=ByteArray(8000)
    test("duplicate trailing data"){reject(riff(chunk("fmt ",f),chunk("data",p),chunk("data",p)))}
    test("duplicate trailing fmt"){reject(riff(chunk("fmt ",f),chunk("data",p),chunk("fmt ",f)))}
    test("data before fmt"){reject(riff(chunk("data",p),chunk("fmt ",f)))}
    test("unaligned payload"){reject(riff(chunk("fmt ",f),chunk("data",ByteArray(3))))}
    test("incorrect block alignment"){val x=f.copyOf();x[12]=2;reject(riff(chunk("fmt ",x),chunk("data",p)))}
    test("incorrect average byte rate"){val x=f.copyOf();x[8]=0;reject(riff(chunk("fmt ",x),chunk("data",p)))}
    test("float"){val x=f.copyOf();x[0]=3;reject(riff(chunk("fmt ",x),chunk("data",p)))}
    test("extensible invalid valid bits"){val x=fmt(2,32,44100,true);x[18]=24;reject(riff(chunk("fmt ",x),chunk("data",p)))}
    test("extensible non PCM GUID"){val x=fmt(2,32,44100,true);x[24]=3;reject(riff(chunk("fmt ",x),chunk("data",p)))}
    test("extensible bad channel mask"){val x=fmt(2,32,44100,true);x[20]=4;reject(riff(chunk("fmt ",x),chunk("data",p)))}
    test("truncated RIFF"){val x=wav(p,2,16,44100);reject(x.copyOf(x.size-1))}
    test("unknown RIFF size"){val x=wav(p,2,16,44100);le(0xffffffffL,4).copyInto(x,4);reject(x)}
    test("nonintegral CUE rate"){reject(wav(p,2,16,32000))}
    test("wavl unsupported"){reject(riff(chunk("fmt ",f),chunk("data",p),chunk("LIST",ascii("wavl"))))}
    test("proof denied before PCM"){val r=Run(wav(p,2,16,44100),Wave2CueExactPcmWindow(0,null)){_,_->false};check(runCatching{r.drain()}.isFailure);check(r.collector.chunks.isEmpty()&&!r.collector.ended)}
    test("raw marker emitted only after exact confirmation") {
        var confirmed=false
        val r=Run(wav(p,2,16,44100),Wave2CueExactPcmWindow(0,null),{rate,ch,bits->
            check(confirmed&&rate==44100&&ch==2&&bits==16);"test-marker"
        }){_,_->confirmed=true;true}
        r.prepare();check(r.collector.formatSeen.codecs=="test-marker");r.drain();check(r.collector.pcm().contentEquals(p))
        val bad=Run(wav(p,2,16,44100),Wave2CueExactPcmWindow(0,null),{_,_,_->null})
        check(runCatching{bad.drain()}.isFailure&&bad.collector.chunks.isEmpty()&&!bad.collector.ended)
    }
    test("misaligned seek terminal"){val r=Run(wav(p,2,16,44100),Wave2CueExactPcmWindow(0,null));r.prepare();val point=r.collector.map.getSeekPoints(1000).first;check(runCatching{r.extractor.seek(point.position+1,1000)}.isFailure);check(runCatching{r.step()}.isFailure)}
    test("publication exception terminal"){val r=Run(wav(p,2,16,44100),Wave2CueExactPcmWindow(0,null));r.prepare();r.collector.failMetadata=true;check(runCatching{r.drain()}.isFailure);val count=r.collector.chunks.size;check(runCatching{r.step()}.isFailure);check(r.collector.chunks.size==count)}
    test("reopen same geometry"){val r=Run(wav(p,2,16,44100),Wave2CueExactPcmWindow(0,null));r.drain();r.extractor.seek(0,0);r.input.reposition(0);r.collector.chunks.clear();r.collector.times.clear();r.drain();check(r.collector.pcm().contentEquals(p))}
    if(args.isNotEmpty()) for(arg in args){
        test("real WAV ${java.io.File(arg).name}"){
            val file=java.io.File(arg);val bytes=file.readBytes();val reference=java.io.File(arg+".pcm").readBytes()
            val a=Run(bytes,Wave2CueExactPcmWindow(0,3));val b=Run(bytes,Wave2CueExactPcmWindow(3,null));a.drain();b.drain();check((a.collector.pcm()+b.collector.pcm()).contentEquals(reference))
        }
    }
    println("WAV_EXACT_JVM=$passed/${passed}_PASS")
}
