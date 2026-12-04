package org.michimusic.player.wave2

/**
 * R16: deterministic PCM track-boundary coordinator for explicit gapless planning.
 *
 * Decoders can report encoder priming and trailing padding independently for
 * each occurrence.  They must be trimmed BEFORE optional SRC, never treated as
 * literal silent samples and never trimmed twice (Media3's built-in trimming
 * must be disabled/verified before using this alternate path).
 *
 * Not installed in MichiPlaybackService: the active Media3 decoder already
 * owns its own gapless trimming.  This is an opt-in future replacement path,
 * with explicit provenance, not a second audio output or a bit-perfect claim.
 */
class Wave2GaplessPcmStitcher(
    val sampleRateHz: Int,
    val channels: Int,
    val targetRateHz: Int = sampleRateHz,
) {
    init {
        require(sampleRateHz in 8_000..192_000 && targetRateHz in 8_000..192_000)
        require(channels in 1..8)
    }

    data class Track(
        val occurrenceId: String,
        val sampleRateHz: Int,
        val channels: Int,
        val encoderDelayFrames: Int,
        val encoderPaddingFrames: Int,
        /** Explicit decoder contract: already-trimmed Media3 PCM MUST be rejected. */
        val containsUntrimmedCodecPriming: Boolean,
    )

    private val src = if (sampleRateHz == targetRateHz) null else
        Wave2SincPcmResampler(sampleRateHz, targetRateHz, channels)
    private var active: Track? = null
    private val seenOccurrences = HashSet<String>()
    private var receivedFrames = 0L
    private var delayLeft = 0L
    private var tail = FloatArray(0)
    private var tailCount = 0
    private var tailHead = 0
    private var closed = false
    private var trackCount = 0L
    private var totalKeptFrames = 0L
    private var rejected = false

    val tracksCompleted: Long get() = trackCount
    val keptInputFrames: Long get() = totalKeptFrames
    val isClosed: Boolean get() = closed
    val isFaulted: Boolean get() = rejected

    /** A different sample format requires a NEW coordinator and SRC epoch. */
    fun beginTrack(track: Track) {
        check(!closed && !rejected && active == null) { "gapless epoch is closed, faulted, or busy" }
        require(track.occurrenceId.isNotBlank() && track.occurrenceId !in seenOccurrences) {
            "track occurrence must be nonblank and distinct from the previous occurrence"
        }
        require(track.sampleRateHz == sampleRateHz && track.channels == channels) {
            "gapless boundary cannot cross PCM format changes"
        }
        require(track.containsUntrimmedCodecPriming) {
            "already-trimmed PCM must not be trimmed a second time"
        }
        require(track.encoderDelayFrames in 0..8192 && track.encoderPaddingFrames in 0..8192) {
            "untrusted codec trimming metadata"
        }
        seenOccurrences.add(track.occurrenceId)
        active = track
        receivedFrames = 0L
        delayLeft = track.encoderDelayFrames.toLong()
        tailCount = 0
        tailHead = 0
        tail = FloatArray(track.encoderPaddingFrames * channels)
    }

    /** Streams only complete interleaved PCM frames; retains at most 8192 tail frames. */
    fun push(pcm: FloatArray): FloatArray {
        check(!closed && !rejected) { "gapless epoch unavailable" }
        check(active != null) { "beginTrack required" }
        require(pcm.size % channels == 0 && pcm.all { it.isFinite() }) {
            "invalid interleaved PCM"
        }
        val padding = active!!.encoderPaddingFrames
        val kept = FloatArray(pcm.size)
        var used = 0
        var offset = 0
        while (offset < pcm.size) {
            receivedFrames++
            if (delayLeft > 0L) {
                delayLeft--
            } else if (padding == 0) {
                for (channel in 0 until channels) kept[used++] = pcm[offset + channel]
            } else if (tailCount < padding) {
                val at = ((tailHead + tailCount) % padding) * channels
                for (channel in 0 until channels) tail[at + channel] = pcm[offset + channel]
                tailCount++
            } else {
                val at = tailHead * channels
                for (channel in 0 until channels) {
                    kept[used++] = tail[at + channel]
                    tail[at + channel] = pcm[offset + channel]
                }
                tailHead = (tailHead + 1) % padding
            }
            offset += channels
        }
        totalKeptFrames += used / channels
        return convert(kept.copyOf(used), finish = false)
    }

    /** Discards the final encoder padding; does NOT flush SRC between tracks. */
    fun endTrack(): Boolean {
        val track = active ?: return false
        if (closed || rejected) return false
        // A corrupt truncated frame stream may never have supplied all priming
        // and padding; no gapless evidence may be committed for that occurrence.
        if (receivedFrames <= track.encoderDelayFrames.toLong() + track.encoderPaddingFrames) {
            rejected = true
            active = null
            return false
        }
        active = null
        tail = FloatArray(0)
        tailCount = 0
        tailHead = 0
        trackCount++
        return true
    }

    /** Returns the SRC filter tail only once at the END of the full album. */
    fun finishStream(): FloatArray {
        check(!closed && !rejected && active == null && trackCount > 0L) {
            "cannot finish a partial or invalid gapless epoch"
        }
        closed = true
        return convert(floatArrayOf(), finish = true)
    }

    /** Seek and format changes must start a NEW instance, never reuse the old ring. */
    fun abort() {
        rejected = true
        closed = true
        active = null
        tail.fill(0f)
        tail = FloatArray(0)
    }

    private fun convert(pcm: FloatArray, finish: Boolean): FloatArray =
        src?.process(pcm, endOfStream = finish) ?: pcm
}
