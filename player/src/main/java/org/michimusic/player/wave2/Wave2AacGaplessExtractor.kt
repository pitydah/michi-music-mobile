package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.TrackOutput
import java.io.EOFException

/** Optional local MP4 metadata inspection. On unsupported files rewind and
 * let stock Media3 run unchanged. Internal seeks never grant playback authority. */
@OptIn(UnstableApi::class)
internal class Wave2AacGaplessExtractor(private val delegate:Extractor):Extractor by delegate {
    private var next=0L
    private var length=-1L
    private var boxes=0
    private var moov:ByteArray?=null
    private var sawFtyp=false
    private var sawMdat=false
    private var rewinding=false
    private var complete=false
    private var proof:Wave2AacGaplessProof?=null
    private fun finish(seek:PositionHolder, p:Wave2AacGaplessProof?):Int {
        proof=p; moov=null; rewinding=true; seek.position=0; return Extractor.RESULT_SEEK
    }
    override fun init(output:ExtractorOutput) {
        delegate.init(object:ExtractorOutput by output {
            override fun track(id:Int,type:Int):TrackOutput {
                val target=output.track(id,type)
                if(type!=C.TRACK_TYPE_AUDIO) return target
                return object:TrackOutput by target {
                    override fun format(format:Format) {
                        val p=proof
                        // Exact AAC-LC, no explicit SBR/PS, no DRM. Never add to
                        // an existing trim; replace only the known old result.
                        val asc=format.initializationData.singleOrNull()
                        val lc=asc!=null && asc.size>=2 && ((asc[0].toInt() and 255) shr 3)==2 &&
                            (asc[1].toInt() and 7)==0 && (asc.size==2 ||
                                (asc.size==5 && (asc[2].toInt() and 255)==0x56 && (asc[3].toInt() and 255)==0xe5 && asc[4]==0.toByte()))
                        target.format(if(p!=null && lc && format.sampleMimeType=="audio/mp4a-latm" &&
                            format.codecs=="mp4a.40.2" && format.sampleRate==p.rate && format.channelCount in 1..2 &&
                            format.drmInitData==null && format.cryptoType==C.CRYPTO_TYPE_NONE &&
                            format.encoderDelay==p.delay && format.encoderPadding==p.oldPadding)
                            format.buildUpon().setEncoderPadding(p.padding).build() else format)
                    }
                }
            }
        })
    }
    override fun read(input:ExtractorInput,seek:PositionHolder):Int {
        if(complete) return delegate.read(input,seek)
        if(rewinding) {
            if(input.position!=0L) { seek.position=0; return Extractor.RESULT_SEEK }
            complete=true; return delegate.read(input,seek)
        }
        if(length<0) {
            length=input.length
            if(length<8 && input.position==0L){complete=true;return delegate.read(input,seek)}
        }
        if(length<8 || input.length!=length || boxes>=1024) return finish(seek,null)
        if(input.position!=next) { seek.position=next; return Extractor.RESULT_SEEK }
        try {
            require(length-next>=8)
            val header=ByteArray(8); input.readFully(header,0,8)
            val n=Wave2AlacMp4Proof.u32(header,0); val kind=Wave2AlacMp4Proof.type(header,4)
            val head=if(n==1L) 16 else 8
            val size=when(n){0L->length-next;1L->ByteArray(8).let{input.readFully(it,0,8);Wave2AlacMp4Proof.u64(it,0)};else->n}
            require(size in head.toLong()..length-next)
            when(kind){
                "ftyp"->{require(next==0L && !sawFtyp);sawFtyp=true}
                "mdat"->{require(size>head);sawMdat=true}
                "moov"->{require(moov==null && size-head in 8..Wave2AlacMp4Proof.MAX_MOOV_BYTES.toLong());val b=ByteArray((size-head).toInt());input.readFully(b,0,b.size);moov=b}
                "free","skip","wide"->Unit
                else->return finish(seek,null)
            }
            boxes++;next+=size
            if(next==length) return finish(seek,if(sawFtyp && sawMdat) moov?.let(Wave2AacGaplessProof::parse) else null)
            if(input.position!=next){seek.position=next;return Extractor.RESULT_SEEK}
            return Extractor.RESULT_CONTINUE
        } catch(_:IllegalArgumentException){return finish(seek,null)} catch(_:EOFException){return finish(seek,null)}
    }
    override fun seek(position:Long,timeUs:Long) {
        // A genuine external seek before proof ends disables correction.
        if(!complete && (position!=0L || timeUs!=0L)){complete=true;proof=null;moov=null}
        delegate.seek(position,timeUs)
    }
    override fun release(){moov=null;proof=null;delegate.release()}
}
