package org.michimusic.player.wave2

/** The CUE boundary is a CD frame (1/75 s), never a rounded library duration.
 * A null end resolves to the independently verified physical PCM frame count.
 * This path is intentionally limited to rates exactly divisible by 75. */
internal data class Wave2CueExactPcmWindow(val startCd: Long, val endCd: Long?) {
    init {
        require(startCd in 0..6_480_000L)
        require(endCd == null || endCd in (startCd + 1)..6_480_000L)
    }
    companion object {
        /** The legacy projection uses floor(CD frames * 1000 / 75).
         * At 75 Hz it is injective: reconstruct only an exact round trip.
         * The service has already verified these clip bounds and the owner. */
        fun fromVerifiedMillis(startMs: Long, endMs: Long, ownerDurationMs: Long): Wave2CueExactPcmWindow? {
            if (ownerDurationMs !in 1..86_400_000L || startMs < 0 || endMs <= startMs || endMs > ownerDurationMs) return null
            fun cd(ms: Long): Long? {
                val frame = (ms * 75L + 999L) / 1000L
                return frame.takeIf { it * 1000L / 75L == ms }
            }
            val start = cd(startMs) ?: return null
            // End of the last clip is independently constrained by the owned
            // file's duration. Actual total frames are resolved from the trusted source geometry.
            val end = if (endMs == ownerDurationMs) null else cd(endMs) ?: return null
            return runCatching { Wave2CueExactPcmWindow(start,end) }.getOrNull()
        }
    }
    val startUs: Long get() = startCd * 1_000_000L / 75L
    val endUs: Long? get() = endCd?.let { it * 1_000_000L / 75L }

    fun resolve(rate: Int, totalFrames: Long): Bounds {
        require(rate in 8_000..384_000 && rate % 75 == 0)
        require(totalFrames in 1..(rate.toLong() * 86_400L))
        val first = startCd * (rate / 75)
        val last = endCd?.times(rate / 75) ?: totalFrames
        require(first < last && last <= totalFrames)
        return Bounds(rate, first, last, totalFrames)
    }

    data class Bounds(val rate: Int, val first: Long, val end: Long, val total: Long) {
        init {
            require(rate in 8_000..384_000 && rate % 75 == 0)
            require(total in 1..(rate.toLong() * 86_400L) && first in 0 until end && end <= total)
        }
        fun timestamp(frame: Long): Long {
            require(frame in 0..total)
            return frame * 1_000_000L / rate
        }
        /** Invert floor(frame * 1e6 / rate) at these rates, or find the
         * first sample not earlier than a requested microsecond position. */
        fun atOrAfter(timeUs: Long): Long {
            require(timeUs in 0..86_400_000_000L)
            return (timeUs * rate + 999_999L) / 1_000_000L
        }
    }

    /** One extractor-load epoch. A seek constructs a new cursor; no sample
     * credit is inherited. Gaps, overlaps and non-canonical source timestamps
     * are errors, not guessed positions. All source frames are interleaved. */
    class Cursor(private val b: Bounds, seekUs: Long) {
        private val wanted = maxOf(b.first, b.atOrAfter(seekUs))
        private var nextSource: Long? = null
        private var nextOutput = wanted
        init { require(wanted <= b.end) }
        val complete: Boolean get() = nextOutput == b.end
        data class Slice(val byteOffset: Int, val byteCount: Int, val timeUs: Long)
        fun accept(timeUs: Long, bytes: Int, frameBytes: Int): Slice? {
            val first = b.atOrAfter(timeUs)
            require(first <= b.total && b.timestamp(first) == timeUs)
            return acceptAbsolute(first, bytes, frameBytes)
        }
        /** For a raw extractor the byte offset/geometry is authoritative. Never
         * infer source position from a renderer timestamp or a nominal packet size.
         * Supports mono/stereo PCM16, packed PCM24 and PCM32. */
        fun acceptAbsolute(first: Long, bytes: Int, frameBytes: Int): Slice? {
            require(frameBytes in setOf(2, 3, 4, 6, 8) && bytes > 0 && bytes % frameBytes == 0)
            val count = bytes / frameBytes
            require(first in 0 until b.total && count.toLong() <= b.total - first)
            val last = first + count
            require(nextSource?.let { it == first } ?: (first <= wanted))
            nextSource = last
            if (complete || last <= wanted) return null
            val from = maxOf(first, wanted)
            val until = minOf(last, b.end)
            require(from == nextOutput && until > from)
            nextOutput = until
            return Slice(((from - first) * frameBytes).toInt(), ((until - from) * frameBytes).toInt(), b.timestamp(from))
        }
        fun requireComplete() { check(complete) { "CUE source ended before the exact window was delivered" } }
    }
}
