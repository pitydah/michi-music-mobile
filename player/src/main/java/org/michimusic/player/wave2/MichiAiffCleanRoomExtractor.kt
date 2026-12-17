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

/** One Media3 extractor; NOT a decoder. Only uncompressed signed integer AIFF/AIFF-C. */
@OptIn(UnstableApi::class)
class MichiAiffCleanRoomExtractor internal constructor(
    private val exactCue: Wave2CueExactPcmWindow?,
    private val confirmExactCue: ((Wave2AiffPcm.AudioInfo, Wave2CueExactPcmWindow.Bounds) -> Boolean)?,
    private val rawMarker: ((Int, Int, Int) -> String?)? = null,
    private val confirmGeometry: ((Wave2RawCueGeometry.Aiff) -> Boolean)? = null,
    private val onExactFailure: (() -> Unit)? = null,
) : Extractor {
    constructor() : this(null, null)
    private var exactGeometry: Wave2RawCueGeometry.Aiff? = null
    private var exactDirectory = Wave2AiffExactDirectory()
    private var inspectionGeometry: Wave2RawCueGeometry.Aiff? = null
    private var exactCursor: Wave2CueExactPcmWindow.Cursor? = null
    private var requestedSeekUs = 0L
    private var exactFailed = false
    private fun rejectExact(message: String): Nothing {
        invalidateExact()
        throw IOException(message)
    }
    private fun invalidateExact() {
        if (!exactFailed) { exactFailed = true; onExactFailure?.invoke() }
    }
    private fun exactCursorFor(bounds: Wave2CueExactPcmWindow.Bounds, timeUs: Long) =
        try { Wave2CueExactPcmWindow.Cursor(bounds, timeUs) }
        catch (_: IllegalArgumentException) { rejectExact("Invalid exact AIFF CUE seek") }
    private lateinit var extractorOutput: ExtractorOutput
    private lateinit var trackOutput: TrackOutput
    private var audio: Wave2AiffPcm.AudioInfo? = null
    private var dataStart: Long = -1L
    private var framesRead: Long = 0L
    private val dataChunk = ByteArray(8192)

    override fun sniff(input: ExtractorInput): Boolean {
        val header = ByteArray(12)
        return try {
            input.peekFully(header, 0, 12, true) &&
                Wave2AiffPcm.fourCc(header, 0) == "FORM" &&
                Wave2AiffPcm.fourCc(header, 8) in setOf("AIFF", "AIFC")
        } finally {
            input.resetPeekPosition()
        }
    }

    override fun init(output: ExtractorOutput) {
        extractorOutput = output
        trackOutput = output.track(0, C.TRACK_TYPE_AUDIO)
    }

    override fun seek(position: Long, timeUs: Long) {
        if (exactFailed) rejectExact("Exact AIFF CUE is terminal")
        if (exactCue != null) {
            requestedSeekUs = timeUs
            exactCursor = exactGeometry?.let { exactCursorFor(it.bounds, timeUs) }
        }
        if (position == 0L) {
            exactDirectory = Wave2AiffExactDirectory()
            exactCursor = null
            audio = null
            dataStart = -1L
            framesRead = 0L
        } else {
            val info = audio ?: run {
                if (exactCue != null) rejectExact("Exact AIFF CUE seek before header")
                return
            }
            if (exactCue != null && (position < dataStart ||
                    (position - dataStart) % info.inputBytesPerFrame != 0L ||
                    (position - dataStart) / info.inputBytesPerFrame > info.declaredFrames))
                rejectExact("Unaligned or out-of-range exact AIFF CUE seek")
            framesRead = ((position - dataStart).coerceAtLeast(0L) / info.inputBytesPerFrame)
                .coerceIn(0L, info.declaredFrames)
        }
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int = try {
        readChecked(input,seekPosition)
    } catch (e: Exception) {
        if (exactCue != null) invalidateExact()
        throw e
    }
    private fun readChecked(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (exactFailed) rejectExact("Exact AIFF CUE is terminal")
        if (audio == null) {
            if (exactCue != null) return scanExact(input, seekPosition, false)
            parseHeader(input)
            return Extractor.RESULT_CONTINUE
        }
        if (exactCue != null && input.length != exactGeometry?.fileLength)
            rejectExact("AIFF length changed within CUE occurrence")
        val info = checkNotNull(audio)
        val cursor = exactCursor
        if (cursor?.complete == true) return Extractor.RESULT_END_OF_INPUT
        if (framesRead >= info.declaredFrames) {
            if (cursor != null) rejectExact("AIFF EOF before exact CUE window")
            return Extractor.RESULT_END_OF_INPUT
        }
        val expected = dataStart + framesRead * info.inputBytesPerFrame
        if (input.position != expected) {
            seekPosition.position = expected
            return Extractor.RESULT_SEEK
        }
        val maxFrames = dataChunk.size / info.inputBytesPerFrame
        val frames = minOf(info.declaredFrames - framesRead, maxFrames.toLong()).toInt()
        val byteCount = frames * info.inputBytesPerFrame
        if (!input.readFully(dataChunk, 0, byteCount, true)) throw IOException("Truncated SSND PCM")
        val pcm = Wave2AiffPcm.toLittleEndianPcm(dataChunk, byteCount, info)
        if (cursor == null) {
            trackOutput.sampleData(ParsableByteArray(pcm), pcm.size)
            trackOutput.sampleMetadata(framesRead * 1_000_000L / info.sampleRateHz,
                C.BUFFER_FLAG_KEY_FRAME, pcm.size, 0, null)
        } else {
            // SSND byte offset and COMM geometry are the authoritative absolute
            // sample index. Convert endianness before the single window trim.
            val slice = try { cursor.acceptAbsolute(framesRead, pcm.size, info.outputBytesPerFrame) }
                catch (_: IllegalArgumentException) { rejectExact("Discontinuous exact AIFF CUE PCM") }
            if (slice != null) {
                val selected = pcm.copyOfRange(slice.byteOffset, slice.byteOffset + slice.byteCount)
                try {
                    trackOutput.sampleData(ParsableByteArray(selected), selected.size)
                    trackOutput.sampleMetadata(slice.timeUs, C.BUFFER_FLAG_KEY_FRAME, selected.size, 0, null)
                } catch (e: Exception) {
                    invalidateExact() // PCM publication cannot be retried after a partial commit.
                    throw e
                }
            }
        }
        framesRead += frames
        return Extractor.RESULT_CONTINUE
    }

    override fun release() = Unit

    internal fun inspectStep(input: ExtractorInput, holder: PositionHolder): Int {
        check(!::extractorOutput.isInitialized && exactCue != null && !exactFailed && audio == null)
        return try { scanExact(input, holder, true) }
        catch (e: Exception) { invalidateExact(); throw e }
    }
    internal fun inspectedGeometry(): Wave2RawCueGeometry.Aiff? =
        if (!::extractorOutput.isInitialized && !exactFailed) inspectionGeometry else null

    private fun scanExact(input: ExtractorInput, holder: PositionHolder, inspectionOnly: Boolean): Int {
        val step = try {
            exactDirectory.step(input.position, input.length) { n ->
                ByteArray(n).also { input.readFully(it, 0, n) }
            }
        } catch (e: IllegalArgumentException) {
            rejectExact(e.message ?: "Invalid exact AIFF directory")
        }
        if (step is Wave2AiffExactDirectory.Step.Seek) {
            holder.position = step.position
            return Extractor.RESULT_SEEK
        }
        val parsed = (step as Wave2AiffExactDirectory.Step.Done).geometry
        val info = parsed.info
        val bounds = try {
            requireNotNull(exactCue).resolve(info.sampleRateHz, info.declaredFrames)
        } catch (e: IllegalArgumentException) {
            rejectExact("Invalid exact AIFF CUE bounds")
        }
        val full = Wave2RawCueGeometry.Aiff(info, bounds, parsed.dataStart, parsed.formEnd, input.length)
        if (!full.validFor(exactCue)) rejectExact("Invalid exact AIFF CUE geometry")
        if (inspectionOnly) {
            inspectionGeometry = full
            return Extractor.RESULT_END_OF_INPUT
        }
        if (exactGeometry != null && exactGeometry != full) rejectExact("AIFF geometry changed within CUE occurrence")
        if (confirmGeometry != null && !confirmGeometry.invoke(full)) rejectExact("AIFF CUE preflight mismatch")
        if (confirmExactCue != null && !confirmExactCue.invoke(info, bounds)) rejectExact("AIFF CUE occurrence proof rejected")
        exactGeometry = full
        exactCursor = exactCursorFor(bounds, requestedSeekUs)
        framesRead = maxOf(bounds.first, bounds.atOrAfter(requestedSeekUs))
        dataStart = parsed.dataStart
        audio = info
        publishFormat(info)
        return Extractor.RESULT_CONTINUE
    }

    // Non-exact AIFF retains the existing streaming policy.
    private fun parseHeader(input: ExtractorInput) {
        if (input.position != 0L) throw IOException("AIFF parser requires FORM at start")
        val form = ByteArray(12)
        input.readFully(form, 0, form.size)
        if (Wave2AiffPcm.fourCc(form, 0) != "FORM") throw IOException("Not an AIFF FORM")
        val kind = Wave2AiffPcm.fourCc(form, 8)
        if (kind !in setOf("AIFF", "AIFC")) throw IOException("Unsupported AIFF FORM type")
        val formEnd = 8L + Wave2AiffPcm.u32(form, 4)
        if (formEnd < 12L || (input.length >= 0L && formEnd > input.length)) {
            throw IOException("Invalid FORM bounds")
        }
        var scanned = 12L
        var chunks = 0
        var comm: Wave2AiffPcm.AudioInfo? = null
        while (scanned + 8L <= formEnd && chunks++ < 256) {
            val chunkHeader = ByteArray(8)
            input.readFully(chunkHeader, 0, 8)
            scanned += 8
            val id = Wave2AiffPcm.fourCc(chunkHeader, 0)
            val declared = Wave2AiffPcm.u32(chunkHeader, 4)
            val pad = declared and 1L
            if (declared + pad > formEnd - scanned) throw IOException("Chunk exceeds FORM")
            when (id) {
                "COMM" -> {
                    if (comm != null || declared < (if (kind == "AIFC") 22 else 18)) {
                        throw IOException("Invalid or duplicate COMM")
                    }
                    val headerLength = if (kind == "AIFC") 22 else 18
                    val body = ByteArray(headerLength)
                    input.readFully(body, 0, headerLength)
                    comm = try {
                        Wave2AiffPcm.parseComm(body, kind == "AIFC")
                    } catch (e: IllegalArgumentException) {
                        throw IOException("AIFF COMM unsupported or corrupt", e)
                    }
                    skipBounded(input, declared + pad - headerLength)
                    scanned += declared + pad
                }
                "SSND" -> {
                    val info = comm ?: throw IOException("COMM must precede SSND")
                    if (declared < 8L) throw IOException("Invalid SSND")
                    val prefix = ByteArray(8)
                    input.readFully(prefix, 0, 8)
                    val offset = Wave2AiffPcm.u32(prefix, 0)
                    val blockSize = Wave2AiffPcm.u32(prefix, 4)
                    if (blockSize != 0L || offset > declared - 8L || offset > 8L * 1024 * 1024) {
                        throw IOException("Unsupported SSND offset/block structure")
                    }
                    if (declared - 8L - offset < info.declaredPcmBytes) {
                        throw IOException("Truncated SSND declared audio")
                    }
                    skipBounded(input, offset)
                    dataStart = input.position
                    audio = info
                    publishFormat(info)
                    return
                }
                else -> {
                    skipBounded(input, declared + pad)
                    scanned += declared + pad
                }
            }
            if (scanned > 8L * 1024 * 1024) throw IOException("AIFF header exceeds scan budget")
        }
        throw IOException("Missing AIFF COMM/SSND")
    }

    private fun skipBounded(input: ExtractorInput, bytes: Long) {
        if (bytes < 0L || bytes > 8L * 1024 * 1024) throw IOException("Chunk exceeds safe scan limit")
        input.skipFully(bytes.toInt())
    }

    private fun publishFormat(info: Wave2AiffPcm.AudioInfo) {
        val encoding = when (info.outputBitsPerSample) {
            16 -> C.ENCODING_PCM_16BIT
            24 -> C.ENCODING_PCM_24BIT
            32 -> C.ENCODING_PCM_32BIT
            else -> throw IOException("Unsupported PCM output encoding")
        }
        trackOutput.format(
            Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setSampleRate(info.sampleRateHz)
                .setChannelCount(info.channelCount)
                .setPcmEncoding(encoding)
                .setAverageBitrate(info.sampleRateHz * info.outputBytesPerFrame * 8)
                .apply { if (rawMarker != null) setCodecs(requireNotNull(rawMarker.invoke(info.sampleRateHz,info.channelCount,info.outputBitsPerSample))) }
                .build()
        )
        val start = dataStart
        extractorOutput.seekMap(object : SeekMap {
            override fun isSeekable() = true
            override fun getDurationUs() = info.durationUs
            override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
                val frame = Wave2AiffPcm.seekFrame(timeUs, info)
                val point = SeekPoint(frame * 1_000_000L / info.sampleRateHz,
                    start + frame * info.inputBytesPerFrame)
                return SeekMap.SeekPoints(point)
            }
        })
        extractorOutput.endTracks()
    }
}
