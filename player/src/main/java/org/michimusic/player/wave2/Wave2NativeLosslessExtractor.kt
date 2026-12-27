package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import java.io.EOFException

/**
 * In-memory Metadata.Entry preserving canonical RFC 9639 STREAMINFO bytes across
 * native lossless PCM32 projection without altering initializationData (ST-AUD01).
 */
@OptIn(UnstableApi::class)
class Wave2NativeFlacStreamInfoEntry(
    val streamInfo: ByteArray,
    val bitsPerSample: Int,
) : Metadata.Entry {
    fun streamInfoCopy(): ByteArray = streamInfo.copyOf()
}

/** Optional native lossless candidate. One extractor, one sample queue, one existing renderer.
 * Experimental raw projection: USB admission additionally requires an exact native marker,
 * production safety gate, renderer epoch and validation of every padding byte. */
@OptIn(UnstableApi::class)
internal object Wave2NativeLossless {
    const val PROJECTED_CODEC = "michi-native-lossless/"
    val available: Boolean by lazy {
        try { System.loadLibrary("michi_wave2_lossless"); abi() == 1 }
        catch (_: LinkageError) { false }
        catch (_: SecurityException) { false }
    }
    private external fun abi(): Int
    external fun open(codec: Int, initialization: ByteArray, rate: Int, channels: Int, bits: Int, frames: Int): Long
    external fun decode(handle: Long, data: ByteArray, size: Int): ByteArray?
    external fun flush(handle: Long): Boolean
    external fun close(handle: Long)

    data class Contract(val codec: Int, val init: ByteArray, val rate: Int, val channels: Int,
                        val bits: Int, val maxFrames: Int, val name: String) {
        /** ByteArray equality in data classes is referential; a demuxer may
         * re-announce a byte-identical cookie after a seek or metadata update. */
        fun sameDecoder(other: Contract): Boolean = codec == other.codec && rate == other.rate &&
            channels == other.channels && bits == other.bits && maxFrames == other.maxFrames &&
            name == other.name && init.contentEquals(other.init)
    }
    /** The same configuration digest is computed before opening a decoder and
     * after the actual projected Format reaches Media3. Invalid trim or unsupported width stays
     * unsupported in USB, but the ordinary experimental PCM32 route is unchanged. */
    fun projectionMarker(format: Format, c: Contract): String? =
        Wave2RendererStreamEpoch.nativeProjectionMarker(c.name, c.bits,
            Wave2RendererStreamEpoch.losslessSourceSignature(format.sampleMimeType,
                format.initializationData, c.rate, c.channels, format.encoderDelay,
                format.encoderPadding, format.drmInitData == null && format.cryptoType == C.CRYPTO_TYPE_NONE), c.rate, c.channels, format.encoderDelay, format.encoderPadding)
    fun projectedSignature(format: Format): String? = Wave2RendererStreamEpoch.nativeProjectionSignature(
        format.sampleMimeType, format.codecs, format.pcmEncoding, format.sampleRate, format.channelCount,
        format.encoderDelay, format.encoderPadding, format.drmInitData == null && format.cryptoType == C.CRYPTO_TYPE_NONE,
        format.initializationData.isEmpty())
    fun declaredProjectionSignature(format: Format, c: Contract): String? =
        Wave2RendererStreamEpoch.nativeProjectionSignature(MimeTypes.AUDIO_RAW, projectionMarker(format,c),
            C.ENCODING_PCM_32BIT, c.rate,c.channels,format.encoderDelay,format.encoderPadding,true,true)
    fun contract(format: Format): Contract? {
        if (format.drmInitData != null || format.cryptoType != C.CRYPTO_TYPE_NONE ||
            format.channelCount !in 1..2 || format.sampleRate !in 8000..384000 ||
            format.initializationData.size != 1) return null
        val raw = format.initializationData[0]
        if (format.sampleMimeType == MimeTypes.AUDIO_ALAC) {
            val a = Wave2AlacMagicCookieValidator.extractAndValidate(raw) ?: return null
            if (a.sampleRateHz != format.sampleRate || a.channelCount != format.channelCount) return null
            val atom = java.nio.ByteBuffer.allocate(36).putInt(36).putInt(0x616c6163).putInt(0)
                .put(a.config24Bytes).array()
            return Contract(1, atom, a.sampleRateHz, a.channelCount, a.bitDepth, a.frameLength, "alac")
        }
        if (format.sampleMimeType != MimeTypes.AUDIO_FLAC) return null
        // STREAMINFO alone, or the exact Media3 fLaC + STREAMINFO initialization block.
        val info = when {
            raw.size == 34 -> raw.copyOf()
            raw.size == 42 && raw.copyOfRange(0,4).contentEquals(byteArrayOf(102,76,97,67)) &&
                (raw[4].toInt() and 127) == 0 && raw[5] == 0.toByte() && raw[6] == 0.toByte() && raw[7] == 34.toByte() -> raw.copyOfRange(8,42)
            else -> return null
        }
        fun u(i: Int) = info[i].toInt() and 255
        val min = (u(0) shl 8) or u(1)
        val max = (u(2) shl 8) or u(3)
        val rate = (u(10) shl 12) or (u(11) shl 4) or (u(12) shr 4)
        val channels = ((u(12) shr 1) and 7) + 1
        val bits = (((u(12) and 1) shl 4) or (u(13) shr 4)) + 1
        if (min !in 16..65535 || max !in min..65535 || rate != format.sampleRate ||
            channels != format.channelCount || bits !in 4..32) return null
        return Contract(2, info, rate, channels, bits, max, "flac")
    }
}

/** Native calls are injectable only within the player module for deterministic host tests.
 * The default port remains the single JNI decoder per track. */
internal interface Wave2NativeDecoderPort {
    fun open(c: Wave2NativeLossless.Contract): Long
    fun decode(handle: Long, data: ByteArray, size: Int): ByteArray?
    fun flush(handle: Long): Boolean
    fun close(handle: Long)
}
private object Wave2JniDecoderPort : Wave2NativeDecoderPort {
    override fun open(c: Wave2NativeLossless.Contract) = Wave2NativeLossless.open(c.codec,c.init,c.rate,c.channels,c.bits,c.maxFrames)
    override fun decode(handle: Long, data: ByteArray, size: Int) = Wave2NativeLossless.decode(handle,data,size)
    override fun flush(handle: Long) = Wave2NativeLossless.flush(handle)
    override fun close(handle: Long) = Wave2NativeLossless.close(handle)
}

@OptIn(UnstableApi::class)
internal class Wave2NativeLosslessExtractor(
    private val delegate: Extractor,
    private val decoder: Wave2NativeDecoderPort = Wave2JniDecoderPort,
    private val exactCue: Wave2CueExactPcmWindow? = null,
    private val confirmExactCue: ((String, Wave2CueExactPcmWindow.Bounds) -> Boolean)? = null,
    // Test injection; production ALAC exact uses same-input MP4 preflight.
    // Never auto-enable exact ALAC from the format's sampleRate or file extension.
    private val exactAlacTiming: Wave2AlacExactTiming? = null,
    private val confirmAlacMetadata: ((String) -> Boolean)? = null,
) : Extractor {
    init {
        require(exactAlacTiming == null || exactCue != null)
        require(confirmAlacMetadata == null || (exactCue != null && exactAlacTiming == null))
    }
    private val alacPreflight = confirmAlacMetadata?.let { Wave2AlacMp4Preflight() }
    private var alacProof: Wave2AlacMp4Proof? = null
    private val tracks = mutableMapOf<Int, NativeTrack>()
    private var terminal = false
    private var released = false
    private var initialized = false
    private var requestedSeekUs = 0L
    private fun requireLive() {
        if (terminal || released) throw ParserException.createForMalformedContainer("Native lossless extractor unavailable", null)
    }
    override fun sniff(input: ExtractorInput) = delegate.sniff(input)
    override fun getSniffFailureDetails() = delegate.sniffFailureDetails
    override fun getUnderlyingImplementation() = delegate.underlyingImplementation
    @Synchronized override fun init(output: ExtractorOutput) {
        requireLive()
        check(!initialized) { "Extractor already initialized" }
        initialized = true
        try { delegate.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = if (type == C.TRACK_TYPE_AUDIO) {
                if (exactCue != null && tracks.isNotEmpty() && id !in tracks)
                    throw ParserException.createForMalformedContainer("Multiple audio tracks in exact PCM CUE", null)
                if (alacPreflight != null && alacProof == null)
                    throw ParserException.createForMalformedContainer("ALAC format before source proof",null)
                tracks.getOrPut(id) { NativeTrack(output.track(id, type), decoder, exactCue, requestedSeekUs,
                    confirmExactCue, alacProof?.timing ?: exactAlacTiming, alacProof) }
            } else output.track(id, type)
            override fun endTracks() = output.endTracks()
            override fun seekMap(seekMap: SeekMap) = output.seekMap(seekMap)
        }) } catch (e: Exception) { terminal = true; throw e }
        catch (e: LinkageError) { terminal = true; throw e }
    }
    @Synchronized override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        requireLive()
        check(initialized) { "Extractor not initialized" }
        return try {
            if (alacPreflight != null && alacProof == null) {
                val result = alacPreflight.step(input,seekPosition)
                if (result != null) return result
                val proof = requireNotNull(alacPreflight.proof)
                if (confirmAlacMetadata?.invoke(proof.metadataDigest) != true)
                    throw ParserException.createForMalformedContainer("ALAC metadata changed for occurrence",null)
                alacProof=proof
            }
            tracks.values.forEach { it.checkHealthy() }
            // A finite exact CUE window is its own source EOS. Do not load
            // the rest of a physical album just to discover EOF.
            if (exactCue?.endCd != null && tracks.size == 1 && tracks.values.single().exactComplete()) {
                tracks.values.single().checkEnd()
                return Extractor.RESULT_END_OF_INPUT
            }
            val result = delegate.read(input, seekPosition)
            tracks.values.forEach { it.checkHealthy() }
            if (result == Extractor.RESULT_END_OF_INPUT) {
                if (exactCue != null && tracks.size != 1)
                    throw ParserException.createForMalformedContainer("Missing exact PCM CUE audio track", null)
                tracks.values.forEach { it.checkEnd() }
            }
            result
        } catch (e: ParserException) {
            // A malformed packet or failed PCM publication is not retryable.
            // Ordinary upstream IOExceptions remain retryable under Media3.
            terminal = true
            throw e
        } catch (e: LinkageError) { terminal = true; throw e }
    }
    @Synchronized override fun seek(position: Long, timeUs: Long) {
        requireLive()
        check(initialized) { "Extractor not initialized" }
        try {
            if (alacPreflight != null && alacProof == null && (position != 0L || timeUs != 0L))
                throw ParserException.createForMalformedContainer("ALAC seek before source proof",null)
            requestedSeekUs = timeUs
            tracks.values.forEach { it.reset(timeUs) }
            delegate.seek(position, timeUs)
        } catch (e: Exception) { terminal = true; throw e }
        catch (e: LinkageError) { terminal = true; throw e }
    }
    @Synchronized override fun release() {
        if (released) return
        released = true
        // Try every owned release even if another track or the delegate throws.
        // Preserve the first failure; never retry a potentially freed handle.
        var failure: Throwable? = null
        fun cleanup(action: () -> Unit) {
            try { action() } catch (e: Exception) {
                if (failure == null) failure = e else if (failure !== e) failure!!.addSuppressed(e)
            } catch (e: LinkageError) {
                if (failure == null) failure = e else if (failure !== e) failure!!.addSuppressed(e)
            }
        }
        cleanup { delegate.release() }
        try { tracks.values.forEach { track -> cleanup { track.release() } } }
        finally { tracks.clear() }
        failure?.let { throw it }
    }
    private class NativeTrack(private val target: TrackOutput, private val decoder: Wave2NativeDecoderPort,
        private val exactCue: Wave2CueExactPcmWindow?, initialSeekUs: Long,
        private val confirmExactCue: ((String, Wave2CueExactPcmWindow.Bounds) -> Boolean)?,
        private val exactAlacTiming: Wave2AlacExactTiming?,
        private val alacProof: Wave2AlacMp4Proof?) : TrackOutput {
        private var requestedSeekUs = initialSeekUs
        private var exactBounds: Wave2CueExactPcmWindow.Bounds? = null
        private var exactCursor: Wave2CueExactPcmWindow.Cursor? = null
        fun exactComplete() = exactCursor?.complete == true
        private fun newExactCursor(bounds: Wave2CueExactPcmWindow.Bounds, seekUs: Long) =
            try { Wave2CueExactPcmWindow.Cursor(bounds, seekUs) }
            catch (_: IllegalArgumentException) { reject("invalid exact CUE seek") }
        private var handle = 0L
        private var nativeContract: Wave2NativeLossless.Contract? = null
        private var eligibleNativePaddingBytes = 0
        private var configured: Format? = null
        private var failed = false
        private var staged = ByteArray(0)
        private var used = 0
        private var stockDataBeforeFormat = false
        private fun reject(reason: String): Nothing {
            failed = true
            throw ParserException.createForMalformedContainer("Native lossless: $reason", null)
        }
        private inline fun <T> mutation(action: () -> T): T {
            if (failed) reject("terminal")
            try { return action() } catch (e: Exception) { failed = true; throw e }
            catch (e: LinkageError) { failed = true; throw e }
        }
        override fun durationUs(durationUs: Long) = mutation { target.durationUs(durationUs) }
        override fun format(format: Format) {
            if (failed) reject("terminal")
            if (configured == format) return
            if (format.encoderDelay < 0 || format.encoderPadding < 0) reject("negative trim")
            if (used != 0) reject("format changed with pending packet")
            val c = Wave2NativeLossless.contract(format)
            if (handle != 0L) {
                // Accept only metadata changes on the exact same decoder. Never
                // re-open or flush while the demuxer is publishing a format.
                val active = nativeContract ?: reject("missing decoder contract")
                if (c == null || !active.sameDecoder(c)) reject("mid-stream native decoder change")
                val previous = configured ?: reject("missing original format")
                if (previous.encoderDelay != format.encoderDelay || previous.encoderPadding != format.encoderPadding)
                    reject("mid-stream native trim change")
                // The projected PCM shape and trim are unchanged. Do not cause
                // a redundant downstream decoder/sink configure for metadata-only
                // announcements (which could reset an active gapless pipeline).
                configured = format
                return
            }
            if (exactCue != null) {
                if (c == null || c.bits !in setOf(16,24,32) ||
                    format.encoderDelay != 0 || format.encoderPadding != 0 ||
                    Wave2NativeLossless.projectionMarker(format,c) == null) reject("unverified exact PCM CUE format")
                val total = when (c.codec) {
                    2 -> {
                        if (exactAlacTiming != null) reject("ALAC timing supplied for FLAC")
                        // FLAC STREAMINFO total samples: low 4 bits of byte 13 + bytes 14..17.
                        var frames = (c.init[13].toInt() and 15).toLong()
                        for (i in 14..17) frames = (frames shl 8) or (c.init[i].toLong() and 255L)
                        frames
                    }
                    1 -> {
                        val timing = exactAlacTiming ?: reject("missing verified ALAC sample table")
                        if (timing.rate != c.rate || timing.maxPacketFrames != c.maxFrames ||
                            (alacProof != null && !alacProof.matchesCookie(format.initializationData.single())))
                            reject("ALAC timing disagrees with decoder cookie")
                        timing.totalFrames
                    }
                    else -> reject("unsupported exact CUE codec")
                }
                val bounds = try { exactCue.resolve(c.rate,total) }
                    catch (_: IllegalArgumentException) { reject("CUE outside exact source geometry") }
                val signature = Wave2NativeLossless.declaredProjectionSignature(format,c)
                    ?: reject("missing exact PCM CUE signature")
                if (confirmExactCue != null && !confirmExactCue.invoke(signature,bounds))
                    reject("exact PCM CUE format changed for occurrence")
                exactBounds = bounds
                exactCursor = newExactCursor(bounds,requestedSeekUs)
            }
            if (c == null) { mutation { target.format(format) }; configured = format; return }
            if (configured != null || stockDataBeforeFormat) reject("compressed format changed after passthrough")
            handle = mutation { decoder.open(c) }
            if (handle == 0L) reject("decoder initialization failed")
            nativeContract = c
            publishProjectedFormat(format, c)
        }
        private fun publishProjectedFormat(format: Format, c: Wave2NativeLossless.Contract) {
            // Encoder delay/padding belong to the renderer/sink, not a second
            // trim inside the decoder. Native format changes within one track are
            // restricted above to the exact same decoder and trim contract.
            val marker = Wave2NativeLossless.projectionMarker(format,c)
            eligibleNativePaddingBytes = if (marker != null) (32-c.bits)/8 else 0
            val projectedMetadata = if (c.codec == 2 && format.initializationData.size == 1) {
                val entry = Wave2NativeFlacStreamInfoEntry(c.init.copyOf(), c.bits)
                format.metadata?.copyWithAppendedEntries(entry) ?: Metadata(entry)
            } else format.metadata
            mutation { target.format(format.buildUpon().setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setCodecs(marker ?: (Wave2NativeLossless.PROJECTED_CODEC + c.name + "/" + c.bits))
                .setInitializationData(emptyList()).setMetadata(projectedMetadata).setPcmEncoding(C.ENCODING_PCM_32BIT)
                .setMaxInputSize(c.maxFrames * c.channels * 4).build())
                configured = format
            }
        }
        private fun reserve(length: Int) {
            if (failed || length < 0 || length > MAX_PACKET_BYTES - used) reject("packet bound")
            if (used + length > staged.size) staged = staged.copyOf(maxOf(used + length, minOf(MAX_PACKET_BYTES, maxOf(4096,staged.size * 2))))
        }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            if (failed) reject("terminal")
            if (handle == 0L) {
                if (exactCue != null) reject("exact CUE data before native format")
                // Stock extractors can stage before format. Never mix those bytes
                // with a later native PCM projection in the same TrackOutput.
                if (configured == null && length > 0) stockDataBeforeFormat = true
                return target.sampleData(input,length,allowEndOfInput,sampleDataPart)
            }
            if (sampleDataPart != TrackOutput.SAMPLE_DATA_PART_MAIN) reject("non-main sample data")
            // Limit individual reads; extractor can request more via subsequent reads.
            if (length < 0) reject("negative packet read")
            val count = minOf(length, 64 * 1024)
            reserve(count)
            if (count == 0) return 0
            val got = input.read(staged,used,count)
            if (got == C.RESULT_END_OF_INPUT && !allowEndOfInput) throw EOFException()
            if (got < C.RESULT_END_OF_INPUT || got > count) reject("invalid reader count")
            if (got > 0) used += got
            return got
        }
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            if (failed) reject("terminal")
            if (handle == 0L) {
                if (exactCue != null) reject("exact CUE data before native format")
                if (configured == null && length > 0) stockDataBeforeFormat = true
                target.sampleData(data,length,sampleDataPart); return
            }
            if (sampleDataPart != TrackOutput.SAMPLE_DATA_PART_MAIN) reject("non-main sample data")
            if (length < 0 || length > data.bytesLeft()) reject("invalid packet read length")
            reserve(length); data.readBytes(staged,used,length); used += length
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            if (failed) reject("terminal")
            if (handle == 0L) {
                if (exactCue != null) reject("exact CUE metadata before native format")
                if (configured == null) stockDataBeforeFormat = true
                target.sampleMetadata(timeUs,flags,size,offset,cryptoData); return
            }
            val c = nativeContract ?: reject("missing decoder contract")
            if (cryptoData != null || flags and C.BUFFER_FLAG_ENCRYPTED != 0 || size <= 0 || offset < 0 ||
                size > used || offset != used - size) reject("invalid packet boundary")
            if (alacProof != null) {
                try { alacProof.checkCompressedPacket(timeUs,size) }
                catch (_: IllegalArgumentException) { reject("ALAC compressed packet disagrees with sample table") }
            }
            val pcm = mutation { decoder.decode(handle,staged,size) } ?: reject("native decode failed")
            if (pcm.isEmpty() || pcm.size % (4*c.channels) != 0 || pcm.size > c.maxFrames*c.channels*4)
                reject("invalid PCM size")
            // The v2 marker promises MSB-aligned integer PCM32. Enforce that
            // promise on every actual packet before publishing anything, including
            // a decoder/JNI regression. Legacy non-USB projections remain unchanged.
            if (eligibleNativePaddingBytes > 0) {
                val paddingBytes = eligibleNativePaddingBytes
                var at = 0
                while (at < pcm.size) {
                    for (b in 0 until paddingBytes) if (pcm[at+b] != 0.toByte()) reject("invalid native PCM alignment")
                    at += 4
                }
            }
            // Decode before committing either PCM bytes or metadata. Keep next packet's lookahead.
            // Once decode has consumed the packet, a sink exception cannot be retried safely.
            // Retain a terminal state until release rather than duplicating PCM on a retry.
            val cursor = exactCursor
            if (cursor == null) mutation {
                target.sampleData(ParsableByteArray(pcm),pcm.size)
                target.sampleMetadata(timeUs,flags,pcm.size,0,null)
            } else {
                val slice = try {
                    if (c.codec == 1) {
                        val timing = exactAlacTiming ?: reject("missing ALAC packet proof")
                        val first = timing.exactPacketStart(timeUs, pcm.size / (4*c.channels))
                        cursor.acceptAbsolute(first,pcm.size,4*c.channels)
                    } else cursor.accept(timeUs,pcm.size,4*c.channels)
                } catch (_: IllegalArgumentException) { reject("non-contiguous or ambiguous exact CUE packet") }
                if (slice != null) mutation {
                    val selected = pcm.copyOfRange(slice.byteOffset,slice.byteOffset+slice.byteCount)
                    target.sampleData(ParsableByteArray(selected),selected.size)
                    target.sampleMetadata(slice.timeUs,flags,selected.size,0,null)
                }
            }
            if (offset > 0) staged.copyInto(staged,0,size,used)
            used = offset
        }
        fun reset(timeUs: Long) {
            requestedSeekUs = timeUs
            exactCursor = exactBounds?.let { newExactCursor(it,timeUs) }
            used = 0
            if (failed) reject("seek after terminal decoder failure")
            if (handle != 0L && !mutation { decoder.flush(handle) }) reject("native flush failed")
        }
        fun checkHealthy() { if (failed) reject("terminal track failure") }
        fun checkEnd() {
            if (failed) reject("terminal track failure")
            if (exactCue != null) {
                val cursor = exactCursor ?: reject("missing exact CUE format")
                if (!cursor.complete) reject("truncated exact PCM CUE window")
                // Only a bounded non-final clip can drop source lookahead.
                if (exactCue.endCd == null && used != 0) reject("incomplete final physical lossless packet")
                used = 0
            } else if (used != 0) reject("incomplete final packet")
        }
        fun release() {
            val old = handle
            handle = 0; staged = ByteArray(0); used = 0; failed = true
            if (old != 0L) decoder.close(old)
        }
        companion object { private const val MAX_PACKET_BYTES = 4 * 1024 * 1024 }
    }
}
