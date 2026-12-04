package org.michimusic.player.wave2

/** Exact ALAC packet timing from the selected, unfragmented MP4 track's stts.
 * This is a bounded parser for the stts FULL BOX PAYLOAD (not an MP4 reader).
 * The container adapter must obtain every argument from the same track,
 * and reject fragmented files, edit lists and composition offsets. A matching
 * sample rate alone is not proof of an absolute PCM packet position. */
internal class Wave2AlacExactTiming private constructor(
    val rate: Int, val maxPacketFrames: Int, val totalFrames: Long,
    private val runEnds: LongArray, private val runDeltas: IntArray,
    private val packetEnds: LongArray,
) {
    data class Packet(val index: Long, val start: Long, val frames: Int)

    /** Called before publishing decoded PCM. Media3 extractor timestamps are
     * source-relative here: no BaseRenderer streamOffsetUs has been added. */
    fun exactPacketStart(timeUs: Long, decodedFrames: Int): Long {
        val packet = packetAt(timeUs)
        require(decodedFrames == packet.frames) { "ALAC packet geometry disagrees with stts" }
        return packet.start
    }

    fun packetAt(timeUs: Long): Packet {
        require(timeUs in 0..86_400_000_000L)
        val first = (timeUs * rate + 999_999L) / 1_000_000L
        require(first < totalFrames && first * 1_000_000L / rate == timeUs)
        var lo = 0
        var hi = runEnds.lastIndex
        while (lo < hi) {
            val mid = lo + (hi - lo) / 2
            if (first < runEnds[mid]) hi = mid else lo = mid + 1
        }
        val runStart = if (lo == 0) 0L else runEnds[lo - 1]
        val delta = runDeltas[lo]
        require((first - runStart) % delta == 0L && delta.toLong() <= totalFrames-first) {
            "ALAC packet geometry disagrees with stts"
        }
        val firstPacket=if(lo==0) 0L else packetEnds[lo-1]
        return Packet(firstPacket+(first-runStart)/delta,first,delta)
    }

    companion object {
        private const val MAX_RUNS = 65_536
        private fun u32(b: ByteArray, p: Int): Long =
            ((b[p].toLong() and 255L) shl 24) or ((b[p + 1].toLong() and 255L) shl 16) or
                ((b[p + 2].toLong() and 255L) shl 8) or (b[p + 3].toLong() and 255L)

        fun fromSttsPayload(payload: ByteArray, rate: Int, mediaTimescale: Long,
            mediaDurationTicks: Long, sampleCount: Long, maxPacketFrames: Int,
            singleUnfragmentedAudioTrack: Boolean, hasEditList: Boolean,
            hasCompositionOffsets: Boolean): Wave2AlacExactTiming {
            require(singleUnfragmentedAudioTrack && !hasEditList && !hasCompositionOffsets)
            require(rate in 8_000..384_000 && rate % 75 == 0 && mediaTimescale == rate.toLong())
            require(maxPacketFrames in 1..65_536 && mediaDurationTicks in 1..rate.toLong() * 86_400L)
            require(sampleCount in 1..mediaDurationTicks && payload.size in 16..(8 + MAX_RUNS * 8))
            require(u32(payload, 0) == 0L) // version 0, flags 0
            val runs = u32(payload, 4)
            require(runs in 1..MAX_RUNS.toLong() && payload.size.toLong() == 8 + runs * 8)
            val ends = LongArray(runs.toInt())
            val deltas = IntArray(runs.toInt())
            val packetEnds = LongArray(runs.toInt())
            var frames = 0L
            var packets = 0L
            for (i in ends.indices) {
                val count = u32(payload, 8 + i * 8)
                val delta = u32(payload, 12 + i * 8)
                require(count in 1..(sampleCount - packets) && delta in 1..maxPacketFrames.toLong())
                // Bound before multiplication; stts can contain malicious u32 counts.
                require(count <= (mediaDurationTicks - frames) / delta)
                packets += count
                frames += count * delta
                ends[i] = frames
                packetEnds[i] = packets
                deltas[i] = delta.toInt()
            }
            require(packets == sampleCount && frames == mediaDurationTicks)
            return Wave2AlacExactTiming(rate, maxPacketFrames, frames, ends, deltas, packetEnds)
        }
    }
}
