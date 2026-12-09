package org.michimusic.player.wave2

/** Narrow backport of the shortened final AAC sample case (#3489). The proof
 * is metadata only; the existing Media3 trim owner consumes the corrected
 * encoderPadding. No decoding or sample trimming occurs here. */
internal data class Wave2AacGaplessProof(val rate: Int, val delay: Int, val oldPadding: Int, val padding: Int) {
    companion object {
        private data class Box(val kind: String, val start: Int, val end: Int) { val size get() = end-start }
        private fun u32(b: ByteArray, p: Int) = Wave2AlacMp4Proof.u32(b,p)
        private fun boxes(b: ByteArray, start: Int, end: Int): List<Box> {
            require(start in 0..end && end <= b.size)
            var p=start; val out=ArrayList<Box>()
            while(p<end) {
                require(end-p>=8 && out.size<4096)
                val n=u32(b,p); require(n in 8..(end-p).toLong())
                out += Box(Wave2AlacMp4Proof.type(b,p+4),p+8,p+n.toInt()); p+=n.toInt()
            }
            return out
        }
        private fun List<Box>.one(kind:String)=single { it.kind==kind }
        private fun full0(b:ByteArray, box:Box, n:Int) { require(box.size>=n && u32(b,box.start)==0L) }
        /** Only a single audio track, one rate-1 edit, AAC-LC (verified at
         * Format publication), uniform 1024-sample packets and one short tail.
         * Unknown structures are not corrected. */
        fun parse(b:ByteArray):Wave2AacGaplessProof? = try {
            require(b.size in 8..Wave2AlacMp4Proof.MAX_MOOV_BYTES)
            val m=boxes(b,0,b.size); require(m.none{it.kind in setOf("mvex","cmov","moof")})
            val mv=m.one("mvhd"); full0(b,mv,20); val movieRate=u32(b,mv.start+12); require(movieRate in 1..1_000_000L)
            val tr=m.one("trak"); val t=boxes(b,tr.start,tr.end)
            val ed=t.one("edts"); val el=boxes(b,ed.start,ed.end).one("elst"); full0(b,el,20)
            require(el.size==20 && u32(b,el.start+4)==1L && u32(b,el.start+16)==0x10000L)
            val editDuration=u32(b,el.start+8); val delay=u32(b,el.start+12)
            require(editDuration>0 && delay==1024L)
            val md=t.one("mdia"); val media=boxes(b,md.start,md.end); val hd=media.one("hdlr")
            full0(b,hd,12); require(Wave2AlacMp4Proof.type(b,hd.start+8)=="soun")
            val mh=media.one("mdhd"); full0(b,mh,24); val rate=u32(b,mh.start+12); val duration=u32(b,mh.start+16)
            require(rate in 8000..96000L)
            val mi=media.one("minf"); val st=boxes(b,mi.start,mi.end).one("stbl"); val table=boxes(b,st.start,st.end)
            require(table.none{it.kind in setOf("ctts","senc","saiz","saio")})
            val sd=table.one("stsd"); full0(b,sd,8); require(u32(b,sd.start+4)==1L)
            val entry=boxes(b,sd.start+8,sd.end).single(); require(entry.kind=="mp4a" && entry.size>=28)
            require(u32(b,entry.start+24)==rate*65536L)
            val ts=table.one("stts"); full0(b,ts,24); require(ts.size==24 && u32(b,ts.start+4)==2L)
            val count=u32(b,ts.start+8); val full=u32(b,ts.start+12); val tail=u32(b,ts.start+20)
            require(count in 2..2_000_000L && full==1024L && u32(b,ts.start+16)==1L && tail in 1..1023L)
            val sz=table.one("stsz"); full0(b,sz,12); require(u32(b,sz.start+8)==count+1)
            val fixed=u32(b,sz.start+4); require(sz.size.toLong()==12L+if(fixed==0L) (count+1)*4 else 0)
            require(duration==count*full+tail && delay<duration)
            val end=delay+editDuration*rate/movieRate
            val tolerance=maxOf(1L,rate/movieRate)
            require(kotlin.math.abs(end-duration)<=tolerance)
            Wave2AacGaplessProof(rate.toInt(),delay.toInt(),maxOf(0L,duration-end).toInt(),(full-tail).toInt())
        } catch (_:IllegalArgumentException) { null } catch (_:NoSuchElementException) { null } catch (_:IllegalStateException) { null }
    }
}
