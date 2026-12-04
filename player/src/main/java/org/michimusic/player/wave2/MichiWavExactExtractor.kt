package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import java.io.IOException

/** Opt-in exact CUE only. Scan bounded RIFF headers, then select actual PCM
 * through the existing single trim owner. The timeline remains in source time. */
@OptIn(UnstableApi::class)
internal class MichiWavExactExtractor(
    private val window: Wave2CueExactPcmWindow,
    private val confirm: (Wave2WavPcm.AudioInfo, Wave2CueExactPcmWindow.Bounds) -> Boolean,
    private val rawMarker: ((Int, Int, Int) -> String?)? = null,
    private val onExactFailure: (() -> Unit)? = null,
) : Extractor {
    private lateinit var output: ExtractorOutput
    private lateinit var track: TrackOutput
    private var info: Wave2WavPcm.AudioInfo? = null
    private var bounds: Wave2CueExactPcmWindow.Bounds? = null
    private var cursor: Wave2CueExactPcmWindow.Cursor? = null
    private var wantedUs = 0L
    private var nextFrame = 0L
    private var failed = false
    private var scanEnd = -1L
    private var scanPos = 0L
    private var layout: Wave2WavPcm.Layout? = null
    private var pendingGeometry: Wave2WavPcm.AudioInfo? = null
    private var chunks = 0
    private val pcm = ByteArray(8192)
    private fun reject(message: String): Nothing { failed = true; onExactFailure?.invoke(); throw IOException(message) }
    override fun sniff(input: ExtractorInput): Boolean {
        val b = ByteArray(12)
        return try { input.peekFully(b,0,12,true) && Wave2WavPcm.fourCc(b,0)=="RIFF" &&
            Wave2WavPcm.fourCc(b,8)=="WAVE" } finally { input.resetPeekPosition() }
    }
    override fun init(output: ExtractorOutput) { this.output=output; track=output.track(0,C.TRACK_TYPE_AUDIO) }
    override fun seek(position: Long, timeUs: Long) {
        if (failed) reject("Exact WAV is terminal")
        try {
            require(timeUs >= 0)
            wantedUs=timeUs
            if (position == 0L) {
                scanEnd=-1L; scanPos=0; layout=null; pendingGeometry=null; chunks=0; cursor=null; nextFrame=0
            } else {
                val i=requireNotNull(info); val b=requireNotNull(bounds)
                val rel=position-i.dataStart
                require(position >= i.dataStart && rel <= i.dataBytes && rel % i.bytesPerFrame == 0L)
                nextFrame=rel/i.bytesPerFrame
                cursor=Wave2CueExactPcmWindow.Cursor(b,timeUs)
                require(nextFrame <= maxOf(b.first,b.atOrAfter(timeUs)))
            }
        } catch (e: Exception) { reject("Invalid exact WAV seek: ${e.message}") }
    }
    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (failed) reject("Exact WAV is terminal")
        return try { readChecked(input,seekPosition) } catch (e: Exception) {
            failed=true; onExactFailure?.invoke()
            if (e is IOException) throw e
            throw IOException("Invalid exact WAV",e)
        }
    }
    private fun seekTo(holder: PositionHolder, position: Long): Int {
        holder.position=position; return Extractor.RESULT_SEEK
    }
    private fun readChecked(input: ExtractorInput, holder: PositionHolder): Int {
        if (cursor == null) return scan(input,holder,false)
        val i=requireNotNull(info); val c=requireNotNull(cursor)
        require(input.length == i.riffEnd)
        if (c.complete) return Extractor.RESULT_END_OF_INPUT
        require(nextFrame < i.declaredFrames)
        val expected=i.dataStart+nextFrame*i.bytesPerFrame
        if (input.position != expected) return seekTo(holder,expected)
        val frames=minOf(i.declaredFrames-nextFrame,(pcm.size/i.bytesPerFrame).toLong()).toInt()
        val size=frames*i.bytesPerFrame
        input.readFully(pcm,0,size)
        val slice=c.acceptAbsolute(nextFrame,size,i.bytesPerFrame)
        if (slice != null) {
            val selected=pcm.copyOfRange(slice.byteOffset,slice.byteOffset+slice.byteCount)
            track.sampleData(ParsableByteArray(selected),selected.size)
            track.sampleMetadata(slice.timeUs,C.BUFFER_FLAG_KEY_FRAME,selected.size,0,null)
        }
        nextFrame+=frames
        return Extractor.RESULT_CONTINUE
    }
    /** Seek across data and metadata instead of loading large chunks. Inspect
     * the full RIFF directory before publishing format or PCM; reject duplicate
     * fmt/data and malformed padding, including trailing chunks. */
    /** Only on a dedicated, uninitialized inspection instance. No format, PCM,
     * or occurrence callback is published by this method. */
    internal fun inspectStep(input: ExtractorInput, holder: PositionHolder): Int {
        check(!::output.isInitialized && !failed && info == null)
        return try { scan(input,holder,true) } catch (e: Exception) { failed=true; throw e }
    }
    internal fun inspectedGeometry(): Wave2RawCueGeometry.Wav? =
        if (!::output.isInitialized && !failed) info?.let { i -> bounds?.let { Wave2RawCueGeometry.Wav(i,it) } } else null

    private fun scan(input: ExtractorInput, holder: PositionHolder, inspectionOnly: Boolean): Int {
        if (scanEnd < 0) {
            require(input.position == 0L && input.length >= 12L)
            val h=ByteArray(12); input.readFully(h,0,12)
            require(Wave2WavPcm.fourCc(h,0)=="RIFF" && Wave2WavPcm.fourCc(h,8)=="WAVE")
            scanEnd=8L+Wave2WavPcm.u32(h,4)
            require(scanEnd == input.length && scanEnd >= 44L)
            scanPos=12L
        }
        require(input.length == scanEnd)
        if (scanPos == scanEnd) {
            val i=requireNotNull(pendingGeometry); val b=window.resolve(i.sampleRateHz,i.declaredFrames)
            require(info == null || info == i)
            if (inspectionOnly) { info=i; bounds=b; return Extractor.RESULT_END_OF_INPUT }
            require(confirm(i,b))
            info=i; bounds=b; cursor=Wave2CueExactPcmWindow.Cursor(b,wantedUs)
            nextFrame=maxOf(b.first,b.atOrAfter(wantedUs))
            publish(i,b)
            return Extractor.RESULT_CONTINUE
        }
        require(scanPos in 12L..(scanEnd-8L) && ++chunks <= 1024)
        if (input.position != scanPos) { chunks--; return seekTo(holder,scanPos) }
        val h=ByteArray(8); input.readFully(h,0,8)
        val size=Wave2WavPcm.u32(h,4); val start=input.position
        require(size+(size and 1L) <= scanEnd-start)
        scanPos=start+size+(size and 1L)
        when (Wave2WavPcm.fourCc(h,0)) {
            "fmt " -> {
                require(layout == null && pendingGeometry == null && size in setOf(16L,18L,40L))
                val body=ByteArray(size.toInt()); input.readFully(body,0,body.size)
                layout=Wave2WavPcm.parseFmt(body)
            }
            "LIST" -> {
                require(size >= 4)
                val type=ByteArray(4); input.readFully(type,0,4)
                require(Wave2WavPcm.fourCc(type,0)!="wavl")
            }
            "data" -> {
                require(pendingGeometry == null)
                pendingGeometry=Wave2WavPcm.geometry(requireNotNull(layout),start,size,scanEnd)
            }
        }
        return Extractor.RESULT_CONTINUE
    }
    private fun publish(i: Wave2WavPcm.AudioInfo,b: Wave2CueExactPcmWindow.Bounds) {
        val encoding=when(i.bitsPerSample) { 16 -> C.ENCODING_PCM_16BIT; 24 -> C.ENCODING_PCM_24BIT; 32 -> C.ENCODING_PCM_32BIT; else -> error("PCM bits") }
        track.format(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setSampleRate(i.sampleRateHz)
            .setChannelCount(i.channelCount).setPcmEncoding(encoding)
            .setAverageBitrate(i.sampleRateHz*i.bytesPerFrame*8)
            .apply { if (rawMarker != null) setCodecs(requireNotNull(rawMarker.invoke(i.sampleRateHz,i.channelCount,i.bitsPerSample))) }
            .build())
        output.seekMap(object: SeekMap {
            override fun isSeekable()=true
            override fun getDurationUs()=b.timestamp(b.total)
            override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
                val us=timeUs.coerceIn(0L,b.timestamp(b.total))
                val frame=b.atOrAfter(us).let { if(b.timestamp(it)>us) it-1 else it }.coerceIn(0L,b.total-1)
                return SeekMap.SeekPoints(SeekPoint(b.timestamp(frame),i.dataStart+frame*i.bytesPerFrame))
            }
        })
        output.endTracks()
    }
    override fun release()=Unit
}
