package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.PositionHolder
import java.io.EOFException

/** One loading-thread scan, before the stock demuxer can publish any format or
 * samples. Large mdat is skipped via RESULT_SEEK, never buffered. Scan the
 * entire top-level directory (including after moov) to reject fragments. */
@OptIn(UnstableApi::class)
internal class Wave2AlacMp4Preflight {
    private var next = 0L
    private var length = -1L
    private var boxes = 0
    private var sawFtyp = false
    private var sawMdat = false
    private var candidate: Wave2AlacMp4Proof? = null
    private var moovPayload: ByteArray? = null
    private val mediaRanges = ArrayList<LongRange>()
    private var rewinding = false
    private var failed = false
    var proof: Wave2AlacMp4Proof? = null
        private set

    /** null means positioned at byte zero, ready for delegate.read. */
    fun step(input: ExtractorInput, seek: PositionHolder): Int? {
        if (failed) throw malformed("terminal preflight")
        if (proof != null) return null
        try {
            if(length<0) length=input.length
            require(length>=8 && input.length==length) { "unknown/changed MP4 length" }
            if (rewinding) {
                require(input.position==0L) { "rewind failed" }
                proof=requireNotNull(candidate)
                return null
            }
            if(input.position!=next) {
                seek.position=next
                return Extractor.RESULT_SEEK
            }
            require(length-next>=8 && boxes<1024)
            val header=ByteArray(8); input.readFully(header,0,8)
            val size32=Wave2AlacMp4Proof.u32(header,0)
            val type=Wave2AlacMp4Proof.type(header,4)
            val headerSize=if(size32==1L) 16 else 8
            val size=when(size32) {
                0L -> length-next
                1L -> ByteArray(8).let { input.readFully(it,0,8); Wave2AlacMp4Proof.u64(it,0) }
                else -> size32
            }
            require(size in headerSize.toLong()..length-next)
            when(type) {
                "ftyp" -> { require(!sawFtyp && next==0L && size in 16..4096); sawFtyp=true }
                "mdat" -> { require(size>headerSize); sawMdat=true; mediaRanges += (next+headerSize) until (next+size) }
                "moov" -> {
                    require(moovPayload==null && size-headerSize in 8..Wave2AlacMp4Proof.MAX_MOOV_BYTES.toLong())
                    val payload=ByteArray((size-headerSize).toInt()); input.readFully(payload,0,payload.size)
                    moovPayload=payload
                }
                "free", "skip", "wide" -> Unit
                else -> error("unsupported top-level MP4 box $type")
            }
            boxes++
            next+=size
            if(next==length) {
                require(sawFtyp && sawMdat && moovPayload!=null)
                candidate=Wave2AlacMp4Proof.parse(requireNotNull(moovPayload),mediaRanges)
                moovPayload=null; mediaRanges.clear()
                rewinding=true; seek.position=0; return Extractor.RESULT_SEEK
            }
            if(input.position!=next) { seek.position=next; return Extractor.RESULT_SEEK }
            return Extractor.RESULT_CONTINUE
        } catch(e: IllegalArgumentException) { failed=true; throw malformed(e.message,e) }
        catch(e: IllegalStateException) { failed=true; throw malformed(e.message,e) }
        catch(e: NoSuchElementException) { failed=true; throw malformed("missing or duplicate MP4 box",e) }
        catch(e: EOFException) { failed=true; throw malformed("truncated MP4 metadata",e) }
        // Ordinary IO errors can retry the same box; no state commit occurs
        // until its header/payload has been fully consumed.
    }
    companion object {
        /** Independent local pre-inspection. Each reposition owns one input and
         * closes it before the next open. The playback extractor repeats the
         * same scan and must corroborate the digest before publishing PCM.
         * Caps reopen work, not the time of a blocking provider operation. */
        fun inspect(open: (Long, (ExtractorInput) -> Unit) -> Unit,
            checkpoint: () -> Unit = {}): Wave2AlacMp4Proof {
            val scan = Wave2AlacMp4Preflight()
            val seek = PositionHolder()
            var position = 0L
            var steps = 0
            repeat(128) {
                checkpoint()
                open(position) { input ->
                    require(input.position == position)
                    while (true) {
                        checkpoint()
                        require(++steps <= 2048) { "MP4 inspection step budget" }
                        when (scan.step(input, seek)) {
                            null -> break
                            Extractor.RESULT_SEEK -> { position = seek.position; break }
                            Extractor.RESULT_CONTINUE -> Unit
                            else -> error("unexpected preflight result")
                        }
                    }
                }
                scan.proof?.let { return it }
            }
            error("MP4 inspection reopen budget")
        }
    }
    private fun malformed(message: String?, cause: Throwable?=null) =
        ParserException.createForMalformedContainer("ALAC exact preflight: $message",cause)
}
