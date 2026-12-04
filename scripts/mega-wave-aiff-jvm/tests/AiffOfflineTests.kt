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
private fun be16(n: Int) = byteArrayOf((n ushr 8).toByte(), n.toByte())
private fun be32(n: Long) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
private fun ascii(s: String): ByteArray = s.toByteArray(Charsets.US_ASCII)
private fun ext80rate(rate: Int): ByteArray {
    var exp = 16383
    var power = rate.toLong()
    while(power > 1) { power = power shr 1; exp++ }
    val mantissa = java.math.BigInteger.valueOf(rate.toLong()).shiftLeft(63 - (exp - 16383))
    val bytes = mantissa.toByteArray().takeLast(8).toByteArray()
    return be16(exp) + ByteArray(8 - bytes.size) + bytes
}
private fun chunk(id: String, body: ByteArray): ByteArray = ascii(id) + be32(body.size.toLong()) + body + if (body.size % 2 != 0) byteArrayOf(0) else byteArrayOf()
private fun aiff(
    pcm: ByteArray, channels: Int = 2, bits: Int = 16, frames: Int = pcm.size / (channels * (bits/8)),
    aifc: Boolean = false, codec: String = "NONE", offset: Int = 0, block: Long = 0L,
    commExtra: ByteArray = byteArrayOf(), leading: ByteArray = byteArrayOf(),
): ByteArray {
    val comm = be16(channels) + be32(frames.toLong()) + be16(bits) + ext80rate(44100) +
        (if (aifc) ascii(codec) else byteArrayOf()) + commExtra
    val ssnd = be32(offset.toLong()) + be32(block) + ByteArray(offset) + pcm
    val body = ascii(if (aifc) "AIFC" else "AIFF") + leading + chunk("COMM", comm) + chunk("SSND", ssnd)
    return ascii("FORM") + be32(body.size.toLong()) + body
}
private fun runExtractor(file: ByteArray, window: Wave2CueExactPcmWindow? = null,
    proof: ((Wave2AiffPcm.AudioInfo, Wave2CueExactPcmWindow.Bounds) -> Boolean)? = null): Collector {
    val input = InMemoryInput(file)
    val e = MichiAiffCleanRoomExtractor(window, proof); val collector = Collector(); e.init(collector)
    check(e.sniff(input))
    var loops = 0
    while (true) {
        check(++loops < 1000) { "Extractor got stuck" }
        val holder = PositionHolder()
        when(e.read(input, holder)) {
            Extractor.RESULT_CONTINUE -> Unit
            Extractor.RESULT_END_OF_INPUT -> break
            Extractor.RESULT_SEEK -> input.reposition(holder.position)
            else -> error("Unknown result")
        }
    }
    return collector
}
private fun failure(f: () -> Unit) {
    try { f() } catch (_: IOException) { return } catch (_: IllegalArgumentException) { return }
    error("Expected rejection")
}
private var passed = 0
private fun t(name: String, block: () -> Unit) { block(); passed++; println("PASS $name") }
fun main(args: Array<String>) {
    t("stopped AIFF preflight and extractor corroborate geometry") {
        val data=aiff(ByteArray(44100*6),channels=2,bits=24,aifc=true,codec="sowt",offset=12)
        val window=Wave2CueExactPcmWindow(1,3)
        var opened=0
        val proof=Wave2RawCuePreflight.inspect("aiff",window,{pos,use->
            check(pos==0L);opened++;val input=InMemoryInput(data);use(input)
            check(input.position < data.size-1000)
        }) as Wave2RawCueGeometry.Aiff
        check(opened==1 && proof.validFor(window) && proof.bounds.first==588L && proof.bounds.end==1764L)
        val collector=Collector();var confirmed=false
        val e=MichiAiffCleanRoomExtractor(window,null,confirmGeometry={g->confirmed=g==proof;confirmed});e.init(collector)
        val input=InMemoryInput(data)
        repeat(30) { val holder=PositionHolder();if(e.read(input,holder)==Extractor.RESULT_SEEK)input.reposition(holder.position) }
        check(confirmed && collector.pcm().size==1176*6)
        val changed=aiff(ByteArray(44100*6),channels=2,bits=24,aifc=true,codec="sowt",offset=14)
        var invalidated=false;val other=Collector();val bad=MichiAiffCleanRoomExtractor(window,null,
            confirmGeometry={it==proof},onExactFailure={invalidated=true});bad.init(other)
        failure{bad.read(InMemoryInput(changed),PositionHolder())}
        check(invalidated && !other.ended && other.chunks.isEmpty())
    }
    t("stopped AIFF preflight rejects truncated or nonintegral bounds") {
        val data=aiff(ByteArray(44100*4))
        val w=Wave2CueExactPcmWindow(0,null)
        failure{Wave2RawCuePreflight.inspect("aiff",w,{_,use->use(InMemoryInput(data.copyOf(data.size-1)))})}
        failure{Wave2RawCuePreflight.inspect("aiff",Wave2CueExactPcmWindow(0,100),{_,use->use(InMemoryInput(data))})}
    }
    t("AIFF signed16 stereo endian") {
        val c = runExtractor(aiff(byteArrayOf(0x12,0x34,0xFF.toByte(),0,0,1,0,2)))
        check(c.pcm().contentEquals(byteArrayOf(0x34,0x12,0,0xFF.toByte(),1,0,2,0)))
        check(c.formatSeen.sampleRate == 44100 && c.formatSeen.channelCount == 2)
    }
    t("AIFC sowt little16 identity") {
        val raw = byteArrayOf(0x34,0x12,0x78,0x56)
        check(runExtractor(aiff(raw, aifc=true, codec="sowt")).pcm().contentEquals(raw))
    }
    t("AIFC twos big24") {
        check(runExtractor(aiff(byteArrayOf(0x12,0x34,0x56),channels=1,bits=24,aifc=true,codec="twos"))
            .pcm().contentEquals(byteArrayOf(0x56,0x34,0x12)))
    }
    t("AIFF big32") {
        check(runExtractor(aiff(byteArrayOf(1,2,3,4),channels=1,bits=32)).pcm().contentEquals(byteArrayOf(4,3,2,1)))
    }
    t("AIFF8 signed -> signed16 lossless") {
        check(runExtractor(aiff(byteArrayOf((-128).toByte(),(-1).toByte(),0,127),channels=1,bits=8)).pcm()
            .contentEquals(byteArrayOf(0,(-128).toByte(),0,(-1).toByte(),0,0,0,127)))
    }
    t("AIFF-C sowt32 no conversion") {
        val raw=byteArrayOf(1,2,3,4)
        check(runExtractor(aiff(raw,channels=1,bits=32,aifc=true,codec="sowt")).pcm().contentEquals(raw))
    }
    t("Extended80 rate is decoded exactly") {
        for(rate in listOf(8000,44100,48000,88200,96000,192000,384000)) check(Wave2AiffPcm.decodeExtended80(ext80rate(rate),0)==rate)
    }
    t("Extended80 negative invalid") {
        val b=ext80rate(44100);b[0]=(b[0].toInt() or 0x80).toByte()
        failure { Wave2AiffPcm.decodeExtended80(b,0) }
    }
    t("Extended80 special invalid") {
        val b=ext80rate(44100);b[0]=0x7f;b[1]=0x7f
        failure { Wave2AiffPcm.decodeExtended80(b,0) }
    }
    t("AIFC compressed fl32 fails closed") { failure { runExtractor(aiff(byteArrayOf(0,0,0,0),channels=1,bits=32,aifc=true,codec="fl32")) } }
    t("AIFF-C arbitrary codec rejected") { failure { runExtractor(aiff(byteArrayOf(0,0),channels=1,aifc=true,codec="MAC3")) } }
    t("SSND larger than form rejects") { val b=aiff(byteArrayOf(0,0),channels=1); val p=b.indexOfSlice(ascii("SSND"));be32(0x7FFFFFFF).copyInto(b,p+4);failure{runExtractor(b)} }
    t("SSND smaller than declared frames rejects") { failure { runExtractor(aiff(byteArrayOf(0,0),channels=1,frames=2)) } }
    t("SSND nonzero blockSize unsupported") { failure { runExtractor(aiff(byteArrayOf(0,0),channels=1,block=1)) } }
    t("SSND offset respected") { check(runExtractor(aiff(byteArrayOf(0x22,0x11),channels=1,offset=3)).pcm().contentEquals(byteArrayOf(0x11,0x22))) }
    t("Padding for leading odd chunk") {
        val raw=byteArrayOf(0x22,0x11)
        check(runExtractor(aiff(raw,channels=1,leading=chunk("ANNO",ascii("X")))).pcm().contentEquals(byteArrayOf(0x11,0x22)))
    }
    t("Duplicate COMM rejected") {
        val prefix=chunk("COMM",be16(1)+be32(1)+be16(16)+ext80rate(44100))
        failure { runExtractor(aiff(byteArrayOf(0,0),channels=1,leading=prefix)) }
    }
    t("FORM truncated rejected") { val b=aiff(byteArrayOf(0,0),channels=1); failure { runExtractor(b.copyOf(b.size-1)) } }
    t("sniff does not accept WAV and resets position") {
        val input=InMemoryInput(ascii("RIFF")+ByteArray(8)); val extractor=MichiAiffCleanRoomExtractor()
        check(!extractor.sniff(input) && input.position==0L)
    }
    t("sample frame metadata and seeking") {
        val samples=ByteArray(44100*2) { if(it%2==0) 0x12 else 0x34 }
        val bytes=aiff(samples,channels=1,bits=16)
        val c=runExtractor(bytes)
        check(c.map.isSeekable() && c.map.getDurationUs()==1_000_000L)
        val point=c.map.getSeekPoints(500_000L).first
        check(point.timeUs==500_000L && point.position>0)
        check(c.times.first()==0L && c.times.zipWithNext().all{(a,b)->b>a})
    }
    t("Media3 seek consumes the correct half-second sample") {
        val pcm = ByteArray(44100*2) { i ->
            val frame = i/2
            if (i%2==0) (frame and 255).toByte() else ((frame ushr 8) and 255).toByte()
        }
        val input=InMemoryInput(aiff(pcm,channels=1,bits=16,aifc=true,codec="sowt"))
        val extractor=MichiAiffCleanRoomExtractor();val output=Collector();extractor.init(output)
        check(extractor.sniff(input))
        check(extractor.read(input,PositionHolder()) == Extractor.RESULT_CONTINUE)
        val point=output.map.getSeekPoints(500_000L).first
        extractor.seek(point.position,point.timeUs);input.reposition(point.position)
        check(extractor.read(input,PositionHolder())==Extractor.RESULT_CONTINUE)
        val sample=22050
        check(output.chunks.last().take(2).toByteArray().contentEquals(byteArrayOf((sample and 255).toByte(),((sample ushr 8) and 255).toByte())))
        check(output.times.last()==500_000L)
    }
    t("AIFC NONE is big endian, not sowt") {
        check(runExtractor(aiff(byteArrayOf(0x12,0x34),channels=1,bits=16,aifc=true,codec="NONE"))
            .pcm().contentEquals(byteArrayOf(0x34,0x12)))
    }
    t("extractor factory preserves stock path and prepends AIFF") {
        check(Wave2AiffExtractorsFactory().createExtractors().first() is MichiAiffCleanRoomExtractor)
    }
    t("frame alignment guard") {
        val info=Wave2AiffPcm.parseComm(be16(1)+be32(1)+be16(24)+ext80rate(44100),false)
        failure { Wave2AiffPcm.toLittleEndianPcm(byteArrayOf(1,2),2,info) }
    }
    t("seeking at boundary excludes overflow") {
        val info=Wave2AiffPcm.parseComm(be16(1)+be32(44100)+be16(16)+ext80rate(44100),false)
        check(Wave2AiffPcm.seekFrame(-5,info)==0L)
        check(Wave2AiffPcm.seekFrame(1_000_000,info)==44100L)
        check(Wave2AiffPcm.seekFrame(Long.MAX_VALUE,info)==44100L)
    }
    if (args.isNotEmpty()) {
        val root = java.io.File(args.single())
        val rows = root.resolve("aiff_cases.tsv").readLines().filter { it.isNotBlank() }
        check(rows.size == 6)
        for (row in rows) {
            val (filename, rateText, bitsText, framesText, channelsText) = row.split('\t')
            val rate = rateText.toInt(); val bits = bitsText.toInt(); val frames = framesText.toInt()
            val channels = channelsText.toInt(); val frameBytes = channels * bits / 8
            val raw = root.resolve("$filename.pcm").readBytes()
            val file = root.resolve(filename).readBytes()
            t("independent corpus $filename exact PCM and format") {
                val c = runExtractor(file)
                check(c.pcm().contentEquals(raw))
                check(c.formatSeen.sampleRate == rate && c.formatSeen.channelCount == channels)
                check(c.formatSeen.pcmEncoding == when(bits) {16 -> androidx.media3.common.C.ENCODING_PCM_16BIT
                    24 -> androidx.media3.common.C.ENCODING_PCM_24BIT
                    else -> androidx.media3.common.C.ENCODING_PCM_32BIT })
                check(raw.size == frames * frameBytes)
                check(c.map.getDurationUs() == frames.toLong() * 1_000_000 / rate)
            }
            t("independent corpus $filename seek suffix") {
                val input = InMemoryInput(file); val e = MichiAiffCleanRoomExtractor(); val c = Collector()
                e.init(c); check(e.sniff(input)); check(e.read(input,PositionHolder()) == Extractor.RESULT_CONTINUE)
                val targetFrame = frames / 3
                val targetUs = (targetFrame.toLong()*1_000_000 + rate - 1)/rate
                val point = c.map.getSeekPoints(targetUs).first
                val chosenFrame = (point.timeUs * rate + 999999)/1000000
                check(chosenFrame in 0L until frames.toLong())
                c.chunks.clear(); c.times.clear(); e.seek(point.position,point.timeUs); input.reposition(point.position)
                var loops = 0
                while (true) {
                    check(++loops < 1000)
                    val pos=PositionHolder()
                    when(e.read(input,pos)) { Extractor.RESULT_CONTINUE -> Unit; Extractor.RESULT_SEEK -> input.reposition(pos.position)
                        Extractor.RESULT_END_OF_INPUT -> break; else -> error("bad result") }
                }
                check(c.pcm().contentEquals(raw.copyOfRange(chosenFrame.toInt()*frameBytes,raw.size)))
            }
        }
    }
    for (bits in listOf(16, 24, 32)) for (channels in 1..2) for (little in listOf(false, true)) {
        val frameBytes = channels * bits / 8
        val frames = 588 * 7 + 37
        val raw = ByteArray(frames * frameBytes) { i -> ((i * 43 + i / 7) and 255).toByte() }
        val file = aiff(raw, channels, bits, aifc = little, codec = if (little) "sowt" else "NONE", offset = 13)
        // Independent expected PCM, not a second invocation of the same trim or endian routine.
        val full = if (little) raw else ByteArray(raw.size) { i ->
            val width = bits / 8
            raw[(i / width) * width + (width - 1 - i % width)]
        }
        t("exact AIFF CUE join $bits/$channels/$little") {
            var proofs = 0
            val a = runExtractor(file, Wave2CueExactPcmWindow(0, 3)) { info, b ->
                proofs++; check(info.outputBytesPerFrame == frameBytes && b.end == 1764L); true
            }
            val b = runExtractor(file, Wave2CueExactPcmWindow(3, null))
            check(proofs == 1 && a.pcm().size == 1764 * frameBytes)
            check((a.pcm() + b.pcm()).contentEquals(full))
            check(b.times.first() == 1764L * 1_000_000L / 44100)
        }
        t("exact AIFF CUE seek and repeated occurrence $bits/$channels/$little") {
            val input = InMemoryInput(file); val output = Collector()
            val e = MichiAiffCleanRoomExtractor(Wave2CueExactPcmWindow(1, 5), null)
            e.init(output); check(e.read(input, PositionHolder()) == Extractor.RESULT_CONTINUE)
            for (target in listOf(588, 1000, 1765, 2940, 588)) {
                val us = target.toLong() * 1_000_000L / 44100
                val point = output.map.getSeekPoints(us).first
                e.seek(point.position, us); input.reposition(point.position)
                output.chunks.clear(); output.times.clear()
                var loops = 0
                while (true) {
                    check(++loops < 100)
                    val holder = PositionHolder()
                    when (e.read(input, holder)) {
                        Extractor.RESULT_CONTINUE -> Unit
                        Extractor.RESULT_SEEK -> input.reposition(holder.position)
                        Extractor.RESULT_END_OF_INPUT -> break
                        else -> error("unexpected result")
                    }
                }
                check(output.pcm().contentEquals(full.copyOfRange(target * frameBytes, 2940 * frameBytes)))
                if (target < 2940) check(output.times.first() == us)
            }
        }
    }
    t("exact AIFF rejects unverified proof and unsupported geometry") {
        val file = aiff(ByteArray(588 * 4 * 3))
        failure { runExtractor(file, Wave2CueExactPcmWindow(0, 1)) { _, _ -> false } }
        failure { runExtractor(file, Wave2CueExactPcmWindow(0, 4)) }
        failure { runExtractor(aiff(ByteArray(588 * 2), bits = 8), Wave2CueExactPcmWindow(0, 1)) }
        failure { runExtractor(aiff(ByteArray(588 * 6), channels = 3), Wave2CueExactPcmWindow(0, 1)) }
    }
    t("exact AIFF marker follows proof and cannot publish without it") {
        val input=InMemoryInput(aiff(ByteArray(588*4*3)))
        val output=Collector();var confirmed=false
        val e=MichiAiffCleanRoomExtractor(Wave2CueExactPcmWindow(0,1),{_,_->confirmed=true;true},{r,c,b->
            check(confirmed&&r==44100&&c==2&&b==16);"test-marker"
        })
        e.init(output);e.read(input,PositionHolder());check(output.formatSeen.codecs=="test-marker")
        val rejected=Collector();val bad=MichiAiffCleanRoomExtractor(Wave2CueExactPcmWindow(0,1),{_,_->true},{_,_,_->null})
        bad.init(rejected);failure { bad.read(InMemoryInput(aiff(ByteArray(588*4*3))),PositionHolder()) }
        check(rejected.chunks.isEmpty()&&!rejected.ended)
    }
    t("exact AIFF rejects unaligned seek and remains terminal") {
        val file = aiff(ByteArray(588 * 4 * 3)); val input = InMemoryInput(file); val output = Collector()
        val e = MichiAiffCleanRoomExtractor(Wave2CueExactPcmWindow(0, 2), null)
        e.init(output); e.read(input, PositionHolder())
        val pos = output.map.getSeekPoints(0).first.position
        failure { e.seek(pos + 1, 0) }
        failure { e.seek(pos, 0) }
        failure { e.read(input, PositionHolder()) }
    }
    t("exact AIFF partial sample publication is terminal") {
        val file = aiff(ByteArray(588 * 4 * 3)); val input = InMemoryInput(file); val output = Collector()
        val e = MichiAiffCleanRoomExtractor(Wave2CueExactPcmWindow(0, 2), null)
        e.init(output); e.read(input, PositionHolder()); output.failMetadata = true
        failure { e.read(input, PositionHolder()) }
        val chunks = output.chunks.size
        failure { e.read(input, PositionHolder()) }; failure { e.seek(0, 0) }
        check(chunks == 1 && output.chunks.size == chunks && output.times.isEmpty())
    }
    t("exact AIFF rejects geometry change on source reopen") {
        val first = InMemoryInput(aiff(ByteArray(588 * 4 * 3)))
        val changed = InMemoryInput(aiff(ByteArray(588 * 4 * 4)))
        val e = MichiAiffCleanRoomExtractor(Wave2CueExactPcmWindow(0, 2), null)
        e.init(Collector()); e.read(first, PositionHolder()); e.seek(0, 0)
        failure { e.read(changed, PositionHolder()) }; failure { e.read(changed, PositionHolder()) }
    }
    t("exact cursor rejects gap, overlap and invalid frame width") {
        val bounds = Wave2CueExactPcmWindow(0, 1).resolve(44100, 588)
        for (next in listOf(0L, 3L)) {
            val c = Wave2CueExactPcmWindow.Cursor(bounds, 0)
            c.acceptAbsolute(0, 4, 2)
            failure { c.acceptAbsolute(next, 2, 2) }
        }
        val c = Wave2CueExactPcmWindow.Cursor(bounds, 0)
        failure { c.acceptAbsolute(0, 5, 5) }
        failure { c.acceptAbsolute(Long.MAX_VALUE, 4, 2) }
        failure { c.accept(1, 4, 2) }
    }
    println("AIFF_OFFLINE_TESTS=$passed/$passed PASS")
}
private fun ByteArray.indexOfSlice(part: ByteArray): Int = (0..size-part.size).first { i -> part.indices.all { this[i+it]==part[it] } }
