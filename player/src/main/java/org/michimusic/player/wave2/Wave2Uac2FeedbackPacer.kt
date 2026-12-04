package org.michimusic.player.wave2

/**
 * UAC asynchronous feedback, *not* a proof of a clock or a played sample.
 * USB full speed uses 10.14 samples/1ms (three bytes); high/super speed use
 * 16.16 samples/125us (four bytes). The raw word must come from the claimed
 * feedback IN endpoint, never a UI preference or a descriptor claim.
 *
 * No SRC, invented silence, frame duplication or bit-depth conversion occurs.
 * The caller owns one ordered playback-thread session and must revoke this
 * state with its queue/device generation. Feedback older than 32ms of PCM
 * intervals is unusable, not silently replaced by the nominal rate.
 */
class Wave2Uac2FeedbackPacer(
    val nominalRateHz: Int,
    val bytesPerFrame: Int,
    val serviceIntervalMicros: Int,
    val maxPayloadBytes: Int,
    val usbSpeed: Int,
    /** Monotonic clock: wall-clock jumps must never make old USB feedback fresh. */
    private val monotonicNanos: () -> Long = System::nanoTime,
) {
    init {
        require(nominalRateHz in 8_000..384_000)
        require(bytesPerFrame in 2..32)
        require(serviceIntervalMicros in 125..16_000 && serviceIntervalMicros % 125 == 0)
        require(maxPayloadBytes in 1..3072)
    }
    val wordBytes: Int = if (usbSpeed == 2) 3 else if (usbSpeed in listOf(3, 5, 6)) 4
        else throw IllegalArgumentException("unsupported USB speed")
    private val fractionalBits = if (wordBytes == 3) 14 else 16
    private val referenceMicros = if (wordBytes == 3) 1000 else 125
    init { require(serviceIntervalMicros % referenceMicros == 0) }
    private val multiplier = (serviceIntervalMicros / referenceMicros).toLong()
    private val denominator = 1L shl fractionalBits
    private val stalePacketBudget = 32_000L / serviceIntervalMicros
    private var lastSequence = 0L
    private var raw = 0L
    private var remainder = 0L
    private var feedbackAtPacket = 0L
    private var feedbackAtNanos: Long? = null
    private val staleAfterNanos = 32_000_000L
    private var startedAtNanos = monotonicNanos()
    /** Start the budget at actual feedback arm, not stopped preparation. */
    internal fun arm() { check(lastSequence == 0L && packetNumber == 0L); startedAtNanos = monotonicNanos() }
    // Startup permits the first asynchronous IN completion; active streams have
    // a bounded recovery window. No nominal-rate fallback and no late resurrection.
    fun feedbackDeadlineExceeded(): Boolean {
        val last = feedbackAtNanos
        val age = monotonicNanos() - (last ?: startedAtNanos)
        return age < 0L || age >= if (last == null) 500_000_000L else 250_000_000L
    }
    var packetNumber = 0L
        private set
    val hasObservedFeedback: Boolean get() = lastSequence > 0L

    data class Packet(val number: Long, val frames: Int, val bytes: Int)

    /** Snapshot packs uint32 sequence in the high word and the device raw LE word in the low. */
    fun observe(snapshot: Long, observedAtNanos: Long = monotonicNanos()): Boolean {
        val age = monotonicNanos() - observedAtNanos
        if (age < 0L || age >= staleAfterNanos || observedAtNanos < startedAtNanos ||
            (feedbackAtNanos?.let { observedAtNanos < it } == true)) return false
        val seq = (snapshot ushr 32) and 0xffff_ffffL
        val sample = snapshot and 0xffff_ffffL
        if (seq == 0L || seq <= lastSequence || sample == 0L ||
            (wordBytes == 3 && sample > 0xff_ffffL)) return false
        // Protect against misdecoded, unstable or malicious feedback. Within 2%
        // of the negotiated nominal clock; never accept a unit/encoding mismatch.
        val measured = sample * 1_000_000L
        val expected = nominalRateHz.toLong() * referenceMicros * denominator
        if (measured < expected * 98L / 100L || measured > expected * 102L / 100L) return false
        raw = sample
        lastSequence = seq
        feedbackAtPacket = packetNumber
        feedbackAtNanos = observedAtNanos
        return true
    }

    /** A short PCM buffer, stale feedback or full ring cannot advance any clock state. */
    fun propose(availablePcmBytes: Int): Packet? {
        val observedAt = feedbackAtNanos ?: return null
        val ageNanos = monotonicNanos() - observedAt
        if (!hasObservedFeedback || availablePcmBytes < 0 ||
            packetNumber - feedbackAtPacket >= stalePacketBudget ||
            ageNanos < 0L || ageNanos >= staleAfterNanos) return null
        val sum = remainder + raw * multiplier
        val frames = (sum / denominator).toInt()
        val bytes = frames * bytesPerFrame
        if (frames <= 0 || bytes > maxPayloadBytes || bytes > availablePcmBytes) return null
        return Packet(packetNumber, frames, bytes)
    }

    /** Preview consecutive service intervals without advancing phase. */
    fun previewBatch(available: Int, limit: Int, terminal: Boolean): List<Packet> {
        if (available <= 0 || limit !in 1..8 || propose(Int.MAX_VALUE) == null) return emptyList()
        var phase = remainder
        var left = available
        val packets = ArrayList<Packet>(limit)
        repeat(limit) {
            if (left == 0 || packetNumber > Long.MAX_VALUE - it || packetNumber - feedbackAtPacket + it >= stalePacketBudget) return packets
            val sum = phase + raw * multiplier
            val frames = (sum / denominator).toInt()
            val bytes = frames * bytesPerFrame
            if (frames <= 0 || bytes > maxPayloadBytes || (bytes > left && !terminal)) return packets
            packets += Packet(packetNumber + it, frames, bytes)
            left -= minOf(left, bytes)
            phase = sum % denominator
        }
        return packets
    }

    /** Commit the already-previewed batch atomically after successful transport acceptance.
     * Freshness was checked before submit; a syscall crossing the deadline cannot undo ownership. */
    fun commitBatch(packets: List<Packet>): Boolean {
        if (packets.isEmpty() || packets.size > 8 || packetNumber > Long.MAX_VALUE - packets.size) return false
        var phase = remainder
        for ((i, packet) in packets.withIndex()) {
            val sum = phase + raw * multiplier
            val frames = (sum / denominator).toInt()
            if (packet != Packet(packetNumber + i, frames, frames * bytesPerFrame) ||
                frames <= 0 || packet.bytes > maxPayloadBytes) return false
            phase = sum % denominator
        }
        remainder = phase
        packetNumber += packets.size
        return true
    }
    fun commit(packet: Packet): Boolean = commitBatch(listOf(packet))

    /** Compatibility helper for immediate, guaranteed packet acceptance. */
    fun next(availablePcmBytes: Int): Packet? = propose(availablePcmBytes)?.also { commit(it) }
}

/** An exact PCM input contract for a future Media3 sink; not decoder inference. */
data class Wave2UsbPcmInputContract(
    val sampleRateHz: Int,
    val channelCount: Int,
    val encoding: Encoding,
    val processorCount: Int,
    val playbackSpeedNumerator: Int = 1,
    val playbackSpeedDenominator: Int = 1,
    // Frames discarded by the single Precision Sink trim owner; never by USB.
    val encoderDelay: Int = 0,
    val encoderPadding: Int = 0,
) {
    val hasTrim: Boolean get() = encoderDelay != 0 || encoderPadding != 0
    val validTrim: Boolean get() = encoderDelay in 0..65_536 && encoderPadding in 0..65_536
    enum class Encoding(val storageBytes: Int, val validBits: Int, val media3Encoding: Int) {
        SIGNED_16_LE(2, 16, 2), SIGNED_24_LE_PACKED(3, 24, 21), SIGNED_32_LE(4, 32, 22),
        // PCM32 container with proven native MSB layout, never generic decoder PCM32.
        NATIVE_16_IN_32_LE(4, 16, 22), NATIVE_24_IN_32_LE(4, 24, 22),
        FLOAT_32_LE(4, 32, 4), UNKNOWN(0, 0, 0);
        val nativePaddingBytes: Int get() = when (this) {
            NATIVE_16_IN_32_LE -> 2
            NATIVE_24_IN_32_LE -> 1
            else -> 0
        }
    }
}

/** Fail-closed, never calls a resampler, creates PCM or asserts bit-perfect. */
object Wave2UsbPcmDirectGate {
    /** Only descriptor-confirmed native width or 24 valid MSBs in a 32-bit subslot. */
    fun wireLayoutMatches(encoding: Wave2UsbPcmInputContract.Encoding, subslot: Int, bits: Int): Boolean =
        bits == encoding.validBits && when (encoding) {
            Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE, Wave2UsbPcmInputContract.Encoding.NATIVE_16_IN_32_LE -> subslot == 2
            Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE -> subslot == 3 || subslot == 4
            Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE -> subslot == 4
            else -> false
        }

    /** Verify all source padding before admission, even for direct 24-in-32 wire.
     * Zero padding is a necessary invariant of the already established native
     * provenance, never a way to infer that provenance from arbitrary PCM. */
    fun validPadding(encoding: Wave2UsbPcmInputContract.Encoding, bytes: ByteArray, offset: Int, length: Int): Boolean {
        val width = encoding.storageBytes
        if (width <= 0 || offset < 0 || length < 0 || offset > bytes.size || length > bytes.size-offset ||
            offset % width != 0 || length % width != 0) return false
        val padding = encoding.nativePaddingBytes
        if (padding == 0) return true
        var at = offset
        while (at < offset+length) {
            for (b in 0 until padding) if (bytes[at+b] != 0.toByte()) return false
            at += width
        }
        return true
    }

    /** Domain-separated provenance required for narrower integer data in PCM32. */
    fun signatureMatchesEncoding(signature: String?, encoding: Wave2UsbPcmInputContract.Encoding): Boolean {
        if (signature?.startsWith("rawcue:") == true) {
            return encoding in setOf(Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE) &&
                signature.matches(Regex("rawcue:(wav|aiff):${encoding.validBits}:[0-9a-f]{64}"))
        }
        if (signature?.startsWith("native:") == true) {
            return signature.matches(Regex("native:(flac|alac):${encoding.validBits}:[0-9a-f]{64}")) &&
                (encoding.nativePaddingBytes > 0 || encoding == Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE)
        }
        // Raw PCM32 is an explicit source representation. Compressed stock decoder
        // PCM32 is not an attestation of valid depth/alignment. Keep native32 as
        // the authenticated path and never derive valid bits from zero padding.
        return encoding.nativePaddingBytes == 0 && (signature == null ||
            (encoding != Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE && signature.matches(Regex("[0-9a-f]{64}"))))
    }

    /** Convert only a complete wire-frame count, never credit padding bytes to Media3. */
    fun sourceByteCount(wireBytes: Long, sourceFrameBytes: Int, wireFrameBytes: Int): Long? {
        if (wireBytes < 0L || sourceFrameBytes <= 0 || wireFrameBytes <= 0 ||
            wireBytes % wireFrameBytes != 0L) return null
        val frames = wireBytes / wireFrameBytes
        return if (frames > Long.MAX_VALUE / sourceFrameBytes) null else frames * sourceFrameBytes
    }

    fun matches(source: Wave2UsbPcmInputContract, request: Wave2UsbExclusiveRequest): Boolean =
        source.sampleRateHz == request.sampleRateHz &&
        source.channelCount == request.channels &&
        source.encoding != Wave2UsbPcmInputContract.Encoding.FLOAT_32_LE &&
        source.encoding != Wave2UsbPcmInputContract.Encoding.UNKNOWN &&
        wireLayoutMatches(source.encoding, request.subslotBytes, request.validBits) &&
        source.processorCount == 0 && source.validTrim &&
        source.playbackSpeedNumerator == 1 && source.playbackSpeedDenominator == 1 &&
        request.localPlaybackAuthority && request.userConsented
}

/** Initial offers require observed integer PCM. Explicit stopped reentry may instead
 * propose a declared lossless width for the NEW occurrence. That proposal is never
 * a decoder observation or permission: the new renderer must confirm the input
 * signature, period and actual integer PCM configuration before any write. */
internal class Wave2UsbCompressedSelection private constructor(
    val signature: String, val source: Wave2UsbPcmInputContract, val observedAtMs: Long?,
) {
    val nativeProjection: Boolean get() = signature.startsWith("native:")
    val rawExact: Boolean get() = signature.startsWith("rawcue:")
    val metadataOnly: Boolean get() = observedAtMs == null
    fun fresh(now: Long): Boolean = observedAtMs?.let { now >= it && now - it <= 30_000L } == true
    companion object {
        private fun nativeSource(signature: String?, bits: Int, rate: Int, channels: Int, delay: Int, padding: Int): Wave2UsbPcmInputContract? {
            if (signature == null || !signature.startsWith("native:") || rate !in 8000..384000 || channels !in 1..2) return null
            val encoding = when(bits) {
                16 -> Wave2UsbPcmInputContract.Encoding.NATIVE_16_IN_32_LE
                24 -> Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE
                32 -> Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE
                else -> return null
            }
            return if (Wave2UsbPcmDirectGate.signatureMatchesEncoding(signature, encoding))
                Wave2UsbPcmInputContract(rate,channels,encoding,0,encoderDelay=delay,encoderPadding=padding).takeIf { it.validTrim } else null
        }
        fun declaredNativeForReentry(signature: String?, bits: Int, rate: Int, channels: Int, delay: Int = 0, padding: Int = 0): Wave2UsbCompressedSelection? =
            nativeSource(signature,bits,rate,channels,delay,padding)?.let { Wave2UsbCompressedSelection(requireNotNull(signature),it,null) }
        fun observedNative(signature: String?, rendererSignature: String?, bits: Int, rate: Int, channels: Int,
            observedRate: Int, observedChannels: Int, observedEncoding: Int, frames: Int,
            observedAtMs: Long, now: Long, delay: Int = 0, padding: Int = 0): Wave2UsbCompressedSelection? {
            if (signature != rendererSignature || observedEncoding != 22 || rate != observedRate || channels != observedChannels ||
                frames <= 0 || observedAtMs < 0 || now < observedAtMs || now-observedAtMs > 500L) return null
            return nativeSource(signature,bits,rate,channels,delay,padding)?.let { Wave2UsbCompressedSelection(requireNotNull(signature),it,observedAtMs) }
        }
        fun observedRawExact(signature: String?, rendererSignature: String?, rate: Int, channels: Int,
            observedRate: Int, observedChannels: Int, observedEncoding: Int, frames: Int,
            observedAtMs: Long, now: Long, delay: Int = 0, padding: Int = 0): Wave2UsbCompressedSelection? {
            if (signature == null || !signature.startsWith("rawcue:") || signature != rendererSignature ||
                rate != observedRate || channels != observedChannels || frames <= 0 || observedAtMs < 0 ||
                now < observedAtMs || now-observedAtMs > 500L || delay != 0 || padding != 0) return null
            val source = Wave2UsbReentryProfile.integerSource(rate,channels,observedEncoding) ?: return null
            return if (Wave2UsbPcmDirectGate.signatureMatchesEncoding(signature,source.encoding))
                Wave2UsbCompressedSelection(signature,source,observedAtMs) else null
        }
        fun declaredRawExactForReentry(signature: String?, bits: Int, rate: Int, channels: Int): Wave2UsbCompressedSelection? {
            if (signature == null || !signature.startsWith("rawcue:")) return null
            val encoding = when(bits) { 16 -> 2; 24 -> 21; 32 -> 22; else -> return null }
            val source = Wave2UsbReentryProfile.integerSource(rate,channels,encoding) ?: return null
            return if (Wave2UsbPcmDirectGate.signatureMatchesEncoding(signature,source.encoding))
                Wave2UsbCompressedSelection(signature,source,null) else null
        }
        /** For explicit stopped reentry only. Do not manufacture frames or a timestamp. */
        fun declaredForReentry(signature: String?, declaredBits: Int, rate: Int,
            channels: Int, delay: Int = 0, padding: Int = 0): Wave2UsbCompressedSelection? {
            if (signature == null || !signature.matches(Regex("[0-9a-f]{64}"))) return null
            val encoding = when (declaredBits) {
                16 -> 2
                24 -> 21
                else -> return null // stock PCM32 has no valid-bit/alignment attestation
            }
            val source = Wave2UsbReentryProfile.integerSource(rate, channels, encoding, delay, padding) ?: return null
            return Wave2UsbCompressedSelection(signature, source, null)
        }
        fun observed(signature: String?, rendererSignature: String?, declaredBits: Int,
            rate: Int, channels: Int, observedRate: Int, observedChannels: Int,
            observedEncoding: Int, frames: Int, observedAtMs: Long, now: Long, delay: Int = 0, padding: Int = 0): Wave2UsbCompressedSelection? {
            if (signature == null || signature != rendererSignature || !signature.matches(Regex("[0-9a-f]{64}")) ||
                rate !in 8000..384000 || channels !in 1..2 || rate != observedRate || channels != observedChannels ||
                frames <= 0 || observedAtMs < 0 || now < observedAtMs || now - observedAtMs > 500L) return null
            val encoding = Wave2UsbPcmInputContract.Encoding.entries.singleOrNull {
                it.media3Encoding == observedEncoding && it.validBits == declaredBits &&
                    it in setOf(Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE,
                        Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED)
            } ?: return null
            val source = Wave2UsbPcmInputContract(rate, channels, encoding, 0, encoderDelay=delay, encoderPadding=padding)
            return if (source.validTrim) Wave2UsbCompressedSelection(signature, source, observedAtMs) else null
        }
    }
}

/** One transaction's target profile. It is never shared across occurrence changes.
 * An observed same-item profile may be retained as a configuration only; a new
 * occurrence must obtain its own metadata proposal and a fresh USB admission. */
internal data class Wave2UsbReentryProfile(val source: Wave2UsbPcmInputContract,
    val compressedSelection: Wave2UsbCompressedSelection?) {
    fun matches(candidateSource: Wave2UsbPcmInputContract,
        candidateSelection: Wave2UsbCompressedSelection?): Boolean =
        source == candidateSource && compressedSelection === candidateSelection &&
            (compressedSelection == null || compressedSelection.source == source)
    companion object {
        fun integerSource(rate: Int, channels: Int, encoding: Int, delay: Int = 0, padding: Int = 0): Wave2UsbPcmInputContract? {
            if (rate !in 8000..384000 || channels !in 1..2) return null
            val width = when (encoding) {
                2 -> Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE
                21 -> Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED
                22 -> Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE
                else -> return null
            }
            return Wave2UsbPcmInputContract(rate, channels, width, 0, encoderDelay=delay, encoderPadding=padding).takeIf { it.validTrim }
        }
        fun raw(rate: Int, channels: Int, encoding: Int, delay: Int = 0, padding: Int = 0): Wave2UsbReentryProfile? =
            integerSource(rate, channels, encoding, delay, padding)?.let { Wave2UsbReentryProfile(it, null) }
        fun exactRaw(signature: String?, bits: Int, rate: Int, channels: Int): Wave2UsbReentryProfile? =
            Wave2UsbCompressedSelection.declaredRawExactForReentry(signature,bits,rate,channels)?.let {
                Wave2UsbReentryProfile(it.source,it)
            }
        fun nativeLossless(signature: String?, bits: Int, rate: Int, channels: Int, delay: Int = 0, padding: Int = 0): Wave2UsbReentryProfile? =
            Wave2UsbCompressedSelection.declaredNativeForReentry(signature,bits,rate,channels,delay,padding)?.let {
                Wave2UsbReentryProfile(it.source,it)
            }
        fun lossless(signature: String?, bits: Int, rate: Int, channels: Int, delay: Int = 0, padding: Int = 0): Wave2UsbReentryProfile? =
            Wave2UsbCompressedSelection.declaredForReentry(signature, bits, rate, channels, delay, padding)?.let {
                Wave2UsbReentryProfile(it.source, it)
            }
    }
}
