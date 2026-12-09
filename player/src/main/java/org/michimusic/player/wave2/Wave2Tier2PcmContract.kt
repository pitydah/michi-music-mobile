package org.michimusic.player.wave2

/** Exact integer PCM contract for the stopped-owner Tier2 path. Not an admission. */
object Wave2Tier2PcmContract {
    @JvmStatic fun nativeEncoding(encoding: Int, precision: Boolean): Boolean =
        encoding == 2 || (precision && encoding in setOf(21, 22))

    @JvmStatic fun channelMask(channels: Int): Int = when (channels) { 1 -> 4; 2 -> 12; else -> 0 }

    @JvmStatic fun sourceMatches(mime: String?, encoding: Int, rate: Int, channels: Int,
        profile: Tier2MixerProfileSpec, precision: Boolean): Boolean =
        mime == "audio/raw" && nativeEncoding(encoding, precision) && rate in 8_000..384_000 &&
            channelMask(channels) != 0 && profile.isBitPerfectBehavior && profile.channelIndexMask == 0 &&
            profile.encoding == encoding && profile.sampleRateHz == rate && profile.channelMask == channelMask(channels)

    /** No channel remapping: null or an exact identity map is admissible. */
    @JvmStatic fun nativePipeline(encoding: Int, rate: Int, channels: Int, channelMap: IntArray?): Boolean =
        nativeEncoding(encoding, true) && rate in 8_000..384_000 && channelMask(channels) != 0 &&
            (channelMap == null || channelMap.size == channels && channelMap.indices.all { channelMap[it] == it })
}
