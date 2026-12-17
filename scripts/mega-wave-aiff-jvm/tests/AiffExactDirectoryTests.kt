package org.michimusic.player.wave2

import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.*
import java.io.IOException
import java.math.BigInteger

private class Input(private val data: ByteArray, start: Long = 0, override val length: Long = data.size.toLong()) : ExtractorInput {
    private var p = start.toInt()
    private var peek = p
    var bytesRead = 0L
        private set
    override val position get() = p.toLong()
    fun reposition(to: Long) { require(to in 0..data.size.toLong()); p=to.toInt(); peek=p }
    override fun peekFully(data: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
        if (length > this.data.size-peek) { if (allowEndOfInput) return false; throw IOException("EOF") }
        this.data.copyInto(data,offset,peek,peek+length); peek+=length; return true
    }
    override fun resetPeekPosition() { peek=p }
    override fun readFully(data: ByteArray, offset: Int, length: Int) { if (!readFully(data,offset,length,false)) throw IOException("EOF") }
    override fun readFully(data: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
        if (length > this.data.size-p) { if (allowEndOfInput) return false; throw IOException("EOF") }
        this.data.copyInto(data,offset,p,p+length); p+=length; peek=p; bytesRead+=length; return true
    }
    override fun skipFully(bytes: Int) { reposition(position+bytes) }
}
private class Output : ExtractorOutput, TrackOutput {
    var formats=0; var ended=false; var failMetadata=false
    lateinit var map: SeekMap
    val chunks=mutableListOf<ByteArray>(); val timestamps=mutableListOf<Long>()
    override fun track(id:Int,type:Int):TrackOutput=this
    override fun seekMap(map:SeekMap){this.map=map}
    override fun endTracks(){ended=true}
    override fun format(format:Format){formats++}
    override fun sampleData(data:ParsableByteArray,length:Int){chunks+=data.readBytes(length)}
    override fun sampleMetadata(timeUs:Long,flags:Int,size:Int,offset:Int,cryptoData:Any?){if(failMetadata)throw IOException("metadata failure");timestamps+=timeUs}
    fun pcm()=chunks.fold(ByteArray(0)){a,b->a+b}
}
private fun ascii(s:String)=s.toByteArray(Charsets.US_ASCII)
private fun be16(n:Int)=byteArrayOf((n ushr 8).toByte(),n.toByte())
private fun be32(n:Long)=ByteArray(4){(n ushr (8*(3-it))).toByte()}
private fun rate(n:Int):ByteArray {
    val e=31-Integer.numberOfLeadingZeros(n)
    val m=BigInteger.valueOf(n.toLong()).shiftLeft(63-e).toByteArray().takeLast(8).toByteArray()
    return be16(16383+e)+ByteArray(8-m.size)+m
}
private fun chunk(id:String,body:ByteArray)=ascii(id)+be32(body.size.toLong())+body+ByteArray(body.size and 1)
private fun form(kind:String,body:ByteArray)=ascii("FORM")+be32(4L+body.size)+ascii(kind)+body
private fun comm(ch:Int,bits:Int,n:Int,r:ByteArray,codec:String?)=chunk("COMM",be16(ch)+be32(n.toLong())+be16(bits)+r+(codec?.let{ascii(it)}?:ByteArray(0)))
private fun ssnd(pcm:ByteArray,offset:Int=0,block:Int=0)=chunk("SSND",be32(offset.toLong())+be32(block.toLong())+ByteArray(offset)+pcm)
private fun fixture(ch:Int=1,bits:Int=16,frames:Int=1800,hz:Int=44100,codec:String?=null,offset:Int=0,extra:ByteArray=ByteArray(0),leading:ByteArray=ByteArray(0),r:ByteArray=rate(hz),raw:ByteArray=ByteArray(ch*bits/8*frames){i->(i*31+i/7).toByte()}):ByteArray = form(if(codec==null)"AIFF" else "AIFC",leading+comm(ch,bits,frames,r,codec)+ssnd(raw,offset)+extra)
private val window=Wave2CueExactPcmWindow(1,2)
private fun inspect(file:ByteArray,w:Wave2CueExactPcmWindow=window,onOpen:(Input)->Unit={}):Wave2RawCueGeometry.Aiff = Wave2RawCuePreflight.inspect("aiff",w,{p,use->val input=Input(file,p);use(input);onOpen(input)}) as Wave2RawCueGeometry.Aiff
private fun drain(e:Extractor,input:Input,max:Int=1024,stopAtFormat:Output?=null){
    repeat(max){val h=PositionHolder();when(e.read(input,h)){Extractor.RESULT_SEEK->input.reposition(h.position);Extractor.RESULT_END_OF_INPUT->return;Extractor.RESULT_CONTINUE->if(stopAtFormat?.ended==true)return;else->error("bad result")}}
    error("nonterminating extractor")
}
private fun rejected(f:()->Unit){try{f()}catch(e:IllegalArgumentException){return}catch(e:IOException){return};error("expected rejection")}
private var tests=0
private fun test(n:String,f:()->Unit){f();tests++;println("PASS $n")}
private fun assertInvalid(file:ByteArray){
    rejected{inspect(file)}
    var failed=0;var confirmed=0;val out=Output();val e=MichiAiffCleanRoomExtractor(window,null,confirmGeometry={confirmed++;true},onExactFailure={failed++});e.init(out)
    rejected{drain(e,Input(file))};rejected{e.read(Input(file),PositionHolder())}
    check(failed==1 && confirmed==0 && out.formats==0 && out.chunks.isEmpty())
}
private fun le16(n:Int)=byteArrayOf(n.toByte(),(n ushr 8).toByte())
private fun le32(n:Long)=ByteArray(4){(n ushr (8*it)).toByte()}
private fun riffChunk(id:String,b:ByteArray)=ascii(id)+le32(b.size.toLong())+b+ByteArray(b.size and 1)
private fun wav(ch:Int,bits:Int,hz:Int,raw:ByteArray,tail:ByteArray=ByteArray(0)):ByteArray {
    val fb=ch*bits/8
    val fmt=le16(1)+le16(ch)+le32(hz.toLong())+le32(hz.toLong()*fb)+le16(fb)+le16(bits)
    val body=ascii("WAVE")+riffChunk("fmt ",fmt)+riffChunk("data",raw)+tail
    return ascii("RIFF")+le32(body.size.toLong())+body
}
private fun inspectWav(file:ByteArray)=Wave2RawCuePreflight.inspect("wav",window,{p,use->use(Input(file,p))}) as Wave2RawCueGeometry.Wav
fun main(args:Array<String>){
    if(args.contentEquals(arrayOf("--legacy-repro"))){
        val r=rate(44100);r[9]=1
        val bad=listOf(fixture(r=r),fixture(extra=comm(1,16,1800,rate(44100),null)),fixture(extra=ssnd(byteArrayOf(0,0))),fixture(extra=ascii("BAD")),fixture()+byteArrayOf(1),fixture(raw=ByteArray(3602)))
        val accepted=bad.count{runCatching{inspect(it)}.isSuccess}
        println("legacy incorrect acceptances: $accepted/${bad.size}")
        check(accepted==bad.size)
        return
    }
    require(args.isEmpty())

    for(hz in listOf(44100,48000,88200,96000,176400,192000,384000))for(bits in listOf(16,24,32))for(ch in 1..2)for(codec in listOf(null,"sowt")){
        test("exact PCM windows and trailer $hz/$bits/$ch/$codec"){
            val frameBytes=ch*bits/8;val n=hz/75*3+1;val raw=ByteArray(n*frameBytes){i->(i*31+i/7).toByte()}
            val f=fixture(ch,bits,n,hz,codec,13,chunk("ANNO",byteArrayOf(1,2,3)),chunk("NAME",byteArrayOf(4)),raw=raw)
            var read=0L;var opens=0;val g=inspect(f){read+=it.bytesRead;opens++}
            check(read<100 && opens>=2 && g.bounds.first==hz/75L && g.bounds.end==2*hz/75L)
            val out=Output();var confirms=0;val e=MichiAiffCleanRoomExtractor(window,null,confirmGeometry={confirms++;it==g});e.init(out)
            val input=Input(f);val holder=PositionHolder();check(e.read(input,holder)==Extractor.RESULT_SEEK);check(!out.ended && out.chunks.isEmpty());input.reposition(holder.position)
            drain(e,input);check(confirms==1 && out.formats==1)
            val start=hz/75*frameBytes;val end=2*hz/75*frameBytes;val width=bits/8
            val expected=ByteArray(end-start){i->val j=start+i;raw[if(codec=="sowt")j else j/width*width+(width-1-j%width)]}
            check(out.pcm().contentEquals(expected))
            // Repeated seek must not credit samples from an earlier cursor.
            val target=g.bounds.first+5;val us=g.bounds.timestamp(target);val seek=out.map.getSeekPoints(us).first
            e.seek(seek.position,us);input.reposition(seek.position);out.chunks.clear();out.timestamps.clear();drain(e,input)
            check(out.pcm().contentEquals(expected.copyOfRange(5*frameBytes,expected.size)))
        }
    }
    val base=fixture()
    test("legacy exact rate epsilon admits a noninteger; new path rejects"){
        val r=rate(44100);r[9]=1;check(Wave2AiffPcm.decodeExtended80(r,0)==44100);assertInvalid(fixture(r=r))
    }
    test("reject duplicate COMM after SSND"){assertInvalid(fixture(extra=comm(1,16,1800,rate(44100),null)))}
    test("reject duplicate SSND after SSND"){assertInvalid(fixture(extra=ssnd(byteArrayOf(0,0))))}
    test("reject malformed trailing header"){assertInvalid(fixture(extra=ascii("BAD")))}
    test("reject oversized trailing chunk"){assertInvalid(fixture(extra=ascii("ANNO")+be32(1024)))}
    test("reject missing trailing pad"){assertInvalid(fixture(extra=ascii("ANNO")+be32(1)+byteArrayOf(0)))}
    test("reject bytes after FORM"){assertInvalid(base+byteArrayOf(1))}
    test("reject truncated FORM"){assertInvalid(base.copyOf(base.size-1))}
    test("reject extra SSND samples"){assertInvalid(fixture(raw=ByteArray(3602)))}
    test("reject short SSND samples"){assertInvalid(fixture(raw=ByteArray(3598)))}
    test("reject nonzero block size"){assertInvalid(form("AIFF",comm(1,16,1800,rate(44100),null)+ssnd(ByteArray(3600),block=1)))}
    test("reject SSND before COMM"){assertInvalid(form("AIFF",ssnd(ByteArray(3600))+comm(1,16,1800,rate(44100),null)))}
    test("reject too many chunks"){assertInvalid(fixture(extra=List(255){chunk("ANNO",ByteArray(0))}.fold(ByteArray(0)){a,b->a+b}))}
    test("reject unsupported bit depth and rate"){assertInvalid(fixture(bits=8));assertInvalid(fixture(hz=44101))}
    test("unknown input length cannot publish format"){val e=MichiAiffCleanRoomExtractor(window,null);val out=Output();e.init(out);rejected{e.read(Input(base,length=-1),PositionHolder())};check(out.formats==0)}
    test("length changes during scan are terminal"){var invalid=0;val e=MichiAiffCleanRoomExtractor(window,null,onExactFailure={invalid++});val out=Output();e.init(out);val f=fixture(extra=chunk("ANNO",byteArrayOf(1)));val h=PositionHolder();check(e.read(Input(f),h)==Extractor.RESULT_SEEK);rejected{e.read(Input(f+byteArrayOf(0),h.position),h)};check(invalid==1 && out.formats==0)}
    test("no format on mismatch with staged preflight"){val g=inspect(base);val e=MichiAiffCleanRoomExtractor(window,null,confirmGeometry={it==g});val out=Output();e.init(out);rejected{drain(e,Input(fixture(offset=3)))};check(out.formats==0 && out.chunks.isEmpty())}
    test("ordinary AIFF trailing bytes and extra samples remain compatible"){val f=fixture(raw=ByteArray(3602),extra=chunk("ANNO",byteArrayOf(0)))+byteArrayOf(1);val e=MichiAiffCleanRoomExtractor();val out=Output();e.init(out);drain(e,Input(f));check(out.pcm().size==3600)}
    test("partial PCM publication invalidates once and cannot retry"){val f=fixture();var invalid=0;val e=MichiAiffCleanRoomExtractor(Wave2CueExactPcmWindow(0,null),null,onExactFailure={invalid++});val out=Output();e.init(out);val input=Input(f);drain(e,input,stopAtFormat=out);out.failMetadata=true;rejected{drain(e,input)};val n=out.chunks.size;rejected{e.seek(0,0)};rejected{e.read(input,PositionHolder())};check(n==1 && out.chunks.size==n && invalid==1)}
    test("same occurrence rejects a different directory geometry after rewind"){val e=MichiAiffCleanRoomExtractor(window,null);val out=Output();e.init(out);drain(e,Input(base));e.seek(0,0);rejected{drain(e,Input(fixture(extra=chunk("ANNO",byteArrayOf(0)))))};check(out.formats==1)}
    test("no large PCM preflight reads"){val f=fixture(frames=500000,extra=chunk("ANNO",byteArrayOf(1)));var read=0L;inspect(f){read+=it.bytesRead};check(read<100)}
    for(hz in listOf(44100,48000,88200,96000,176400,192000,384000))for(bits in listOf(16,24,32))for(ch in 1..2){
        test("WAV unchanged PCM window and trailing metadata $hz/$bits/$ch"){
            val fb=ch*bits/8;val n=hz/75*3+1;val raw=ByteArray(n*fb){i->(i*41+i/11).toByte()}
            val f=wav(ch,bits,hz,raw,riffChunk("JUNK",byteArrayOf(1,2,3)))
            val g=inspectWav(f);val e=MichiWavExactExtractor(window,{i,b->Wave2RawCueGeometry.Wav(i,b)==g});val o=Output();e.init(o);drain(e,Input(f))
            check(o.pcm().contentEquals(raw.copyOfRange(hz/75*fb,2*hz/75*fb)))
        }
    }
    test("WAV rejects duplicate data after PCM"){val f=wav(1,16,44100,ByteArray(3600),riffChunk("data",byteArrayOf(0,0)));rejected{inspectWav(f)};val e=MichiWavExactExtractor(window,{_,_->true});val o=Output();e.init(o);rejected{drain(e,Input(f))};check(o.formats==0)}
    test("preflight checkpoint aborts before reopening trailer"){val f=fixture(extra=chunk("ANNO",byteArrayOf(1)));var opens=0;var checkpoints=0;val result=runCatching{Wave2RawCuePreflight.inspect("aiff",window,{p,use->opens++;use(Input(f,p))},{if(++checkpoints==3)throw IOException("cancelled")})};check(result.isFailure && opens==1)}
    println("PASS $tests named cases")
}
