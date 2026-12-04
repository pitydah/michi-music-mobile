package org.michimusic.player.wave2

import java.security.MessageDigest

/** Bounded inspection of the same MP4 container that will be demuxed by Media3.
 * Supports a single self-contained ALAC track, no edits, composition offsets,
 * fragments, alternate sample descriptions or external data references. */
internal class Wave2AlacMp4Proof private constructor(
    val timing: Wave2AlacExactTiming,
    private val config: ByteArray,
    val metadataDigest: String,
    private val fixedPacketBytes: Int,
    private val packetBytes: IntArray?,
) {
    fun matchesCookie(raw: ByteArray): Boolean =
        Wave2AlacMagicCookieValidator.extractAndValidate(raw)?.config24Bytes?.contentEquals(config) == true

    /** The demuxer must deliver the exact compressed size at the exact packet
     * boundary. Check before handing an untrusted packet to the native codec. */
    fun checkCompressedPacket(timeUs: Long, bytes: Int) {
        val packet=timing.packetAt(timeUs)
        val expected=packetBytes?.get(packet.index.toInt()) ?: fixedPacketBytes
        require(bytes==expected) { "ALAC compressed packet disagrees with stsz" }
    }

    companion object {
        const val MAX_MOOV_BYTES = 8 * 1024 * 1024
        private const val MAX_CHILDREN = 4096
        internal fun u32(b: ByteArray, p: Int): Long {
            require(p >= 0 && p <= b.size - 4)
            return (0..3).fold(0L) { v, i -> (v shl 8) or (b[p+i].toLong() and 255) }
        }
        internal fun u64(b: ByteArray, p: Int): Long {
            val hi = u32(b,p); val lo = u32(b,p+4)
            require(hi <= Int.MAX_VALUE.toLong())
            return (hi shl 32) or lo
        }
        internal fun type(b: ByteArray, p: Int): String {
            require(p >= 0 && p <= b.size - 4)
            return String(b,p,4,Charsets.ISO_8859_1)
        }
        private data class Box(val type: String, val start: Int, val payload: Int, val end: Int) {
            val length get() = end - payload
        }
        private fun children(b: ByteArray, start: Int, end: Int): List<Box> {
            require(start in 0..end && end <= b.size)
            val list = ArrayList<Box>()
            var p = start
            while (p < end) {
                require(end-p >= 8 && list.size < MAX_CHILDREN)
                val size = u32(b,p)
                // Media3 1.9.0 does not accept extended sizes for parsed leaves.
                require(size in 8..(end-p).toLong())
                val next = p+size.toInt()
                list += Box(type(b,p+4),p,p+8,next)
                p=next
            }
            return list
        }
        private fun List<Box>.one(type: String): Box = single { it.type == type }
        private fun List<Box>.only(vararg types: String) = require(all { it.type in types })
        private fun full(b: ByteArray, box: Box, min: Int) {
            require(box.length >= min && u32(b,box.payload) == 0L)
        }
        /** moov payload only; top-level fragmentation and bounds checked by caller. */
        fun parse(b: ByteArray, mediaRanges: List<LongRange>): Wave2AlacMp4Proof {
            require(mediaRanges.isNotEmpty() && mediaRanges.size <= 1024)
            require(b.size in 8..MAX_MOOV_BYTES)
            val moov = children(b,0,b.size)
            require(moov.none { it.type in setOf("mvex","cmov","moof") })
            val trak = moov.one("trak")
            val track = children(b,trak.payload,trak.end)
            require(track.none { it.type in setOf("edts","tref") })
            val mdia = track.one("mdia")
            val media = children(b,mdia.payload,mdia.end)
            val handler = media.one("hdlr")
            full(b,handler,12); require(type(b,handler.payload+8)=="soun")
            val mdhd = media.one("mdhd")
            require(mdhd.length >= 24)
            val v = u32(b,mdhd.payload)
            val scale: Long; val duration: Long
            when(v) {
                0L -> { scale=u32(b,mdhd.payload+12); duration=u32(b,mdhd.payload+16) }
                0x01000000L -> { require(mdhd.length>=36); scale=u32(b,mdhd.payload+20); duration=u64(b,mdhd.payload+24) }
                else -> error("unsupported mdhd version/flags")
            }
            val minf = media.one("minf")
            val info = children(b,minf.payload,minf.end)
            val dinf = info.one("dinf")
            val dref = children(b,dinf.payload,dinf.end).one("dref")
            full(b,dref,8); require(u32(b,dref.payload+4)==1L)
            val url = children(b,dref.payload+8,dref.end).single()
            require(url.type=="url " && url.length==4 && u32(b,url.payload)==1L)
            val stbl = info.one("stbl")
            val table = children(b,stbl.payload,stbl.end)
            table.only("stsd","stts","stsz","stsc","stco","co64")
            val stsd = table.one("stsd")
            full(b,stsd,8); require(u32(b,stsd.payload+4)==1L)
            val entry = children(b,stsd.payload+8,stsd.end).single()
            require(entry.type=="alac" && entry.length>=28)
            require(b[entry.payload+6]==0.toByte() && b[entry.payload+7]==1.toByte())
            require(b[entry.payload+8]==0.toByte() && b[entry.payload+9]==0.toByte()) // version 0
            val cookie = children(b,entry.payload+28,entry.end).single()
            require(cookie.type=="alac" && cookie.length==28)
            val validated = requireNotNull(Wave2AlacMagicCookieValidator.extractAndValidate(b.copyOfRange(cookie.start,cookie.end)))
            require(validated.channelCount in 1..2 && validated.bitDepth in setOf(16,24,32))
            val stsz = table.one("stsz"); full(b,stsz,12)
            val fixed = u32(b,stsz.payload+4); val count = u32(b,stsz.payload+8)
            require(count in 1..2_000_000L)
            require(stsz.length.toLong()==12L+(if(fixed==0L) count*4 else 0))
            val sizes=if(fixed==0L) IntArray(count.toInt()) { i ->
                u32(b,stsz.payload+12+i*4).also { require(it in 1..4_194_304L) }.toInt()
            } else { require(fixed in 1..4_194_304L); null }
            // Every chunk must select the sole ALAC sample description. Verify
            // chunk/sample counts without expanding per-sample offset arrays.
            val offsets = table.filter { it.type=="stco" || it.type=="co64" }.single()
            full(b,offsets,8); val chunks=u32(b,offsets.payload+4)
            val width=if(offsets.type=="stco") 4 else 8
            require(chunks in 1..count && offsets.length.toLong()==8L+chunks*width)
            val stsc=table.one("stsc"); full(b,stsc,8); val runs=u32(b,stsc.payload+4)
            require(runs in 1..chunks && stsc.length.toLong()==8L+runs*12)
            var samples=0L
            var previousEnd = 0L
            var mediaIndex = 0
            for(i in 0 until runs.toInt()) {
                val p=stsc.payload+8+i*12
                val first=u32(b,p); val per=u32(b,p+4); val desc=u32(b,p+8)
                val next=if(i+1==runs.toInt()) chunks+1 else u32(b,p+12)
                require(first in 1..chunks && (i!=0 || first==1L) && next in first+1..chunks+1)
                require(desc==1L && per in 1..count && next-first <= (count-samples)/per)
                for (chunk in first until next) {
                    val offsetPosition = offsets.payload+8+(chunk-1).toInt()*width
                    val offset = if (width==4) u32(b,offsetPosition) else u64(b,offsetPosition)
                    require(offset >= previousEnd)
                    var bytes = 0L
                    if (fixed != 0L) bytes = per*fixed else {
                        for (sample in samples until samples+per) bytes += requireNotNull(sizes)[sample.toInt()]
                    }
                    require(bytes>0 && offset<=Long.MAX_VALUE-bytes)
                    val end=offset+bytes
                    while (mediaIndex<mediaRanges.size && offset>mediaRanges[mediaIndex].last) mediaIndex++
                    require(mediaIndex<mediaRanges.size && offset in mediaRanges[mediaIndex] && end-1 in mediaRanges[mediaIndex])
                    previousEnd=end
                    samples+=per
                }
            }
            require(samples==count)
            val stts=table.one("stts")
            val timing=Wave2AlacExactTiming.fromSttsPayload(b.copyOfRange(stts.payload,stts.end),
                validated.sampleRateHz,scale,duration,count,validated.frameLength,true,false,false)
            val digest=MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
            return Wave2AlacMp4Proof(timing,validated.config24Bytes.copyOf(),digest,fixed.toInt(),sizes)
        }
    }
}
