package org.michimusic.player.wave2

/** Metadata-only proposal. It is not a PCM observation or a transport grant. */
internal sealed interface Wave2RawCueGeometry {
    val bounds: Wave2CueExactPcmWindow.Bounds
    val channels: Int
    val bits: Int
    val kind: String
    fun validFor(window: Wave2CueExactPcmWindow): Boolean = runCatching {
        require(channels in 1..2 && bits in setOf(16,24,32))
        when (this) {
            is Wav -> {
                val layout = Wave2WavPcm.Layout(info.channelCount,info.sampleRateHz,info.bitsPerSample,info.channelMask)
                require(Wave2WavPcm.geometry(layout,info.dataStart,info.dataBytes,info.riffEnd)==info)
                require(window.resolve(info.sampleRateHz,info.declaredFrames)==bounds)
            }
            is Aiff -> {
                require(info.bitsPerSample in setOf(16,24,32) && info.compressionFourCc in setOf("NONE","twos","sowt"))
                require(info.inputLittleEndian == (info.compressionFourCc=="sowt"))
                require(window.resolve(info.sampleRateHz,info.declaredFrames)==bounds)
                require(dataStart >= 54 && formEnd in dataStart..(0xffffffffL+8L) && fileLength >= formEnd)
                require(info.declaredPcmBytes <= formEnd-dataStart)
            }
        }
        true
    }.getOrDefault(false)
    data class Wav(val info: Wave2WavPcm.AudioInfo, override val bounds: Wave2CueExactPcmWindow.Bounds) : Wave2RawCueGeometry {
        override val channels get() = info.channelCount
        override val bits get() = info.bitsPerSample
        override val kind get() = "wav"
    }
    data class Aiff(val info: Wave2AiffPcm.AudioInfo, override val bounds: Wave2CueExactPcmWindow.Bounds,
        val dataStart: Long, val formEnd: Long, val fileLength: Long) : Wave2RawCueGeometry {
        override val channels get() = info.channelCount
        override val bits get() = info.outputBitsPerSample
        override val kind get() = "aiff"
    }
}
