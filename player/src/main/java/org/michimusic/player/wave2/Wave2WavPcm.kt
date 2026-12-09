package org.michimusic.player.wave2

/** Strict, bounded RIFF/WAVE PCM geometry for the exact CUE path. No codec or
 * bit depth is inferred from the filename. RF64/RIFX, float and compressed WAV
 * remain outside this path. */
internal object Wave2WavPcm {
    data class AudioInfo(val channelCount: Int, val sampleRateHz: Int,
        val bitsPerSample: Int, val dataStart: Long, val dataBytes: Long,
        val riffEnd: Long, val channelMask: Long) {
        val bytesPerFrame: Int get() = channelCount * (bitsPerSample / 8)
        val declaredFrames: Long get() = dataBytes / bytesPerFrame
    }
    data class Layout(val channels: Int, val rate: Int, val bits: Int, val mask: Long) {
        val frameBytes: Int get() = channels * (bits / 8)
    }
    fun fourCc(b: ByteArray, offset: Int) = String(b, offset, 4, Charsets.US_ASCII)
    fun u16(b: ByteArray, offset: Int): Int = (b[offset].toInt() and 255) or
        ((b[offset + 1].toInt() and 255) shl 8)
    fun u32(b: ByteArray, offset: Int): Long = u16(b, offset).toLong() or
        (u16(b, offset + 2).toLong() shl 16)
    private val pcmGuid = byteArrayOf(1,0,0,0,0,0,16,0,128.toByte(),0,0,170.toByte(),0,56,155.toByte(),113)

    fun parseFmt(b: ByteArray): Layout {
        require(b.size in setOf(16, 18, 40))
        val tag = u16(b, 0)
        val channels = u16(b, 2)
        val rate = u32(b, 4)
        val bits = u16(b, 14)
        require(channels in 1..2 && bits in setOf(16,24,32))
        require(rate in 8000L..384000L && rate % 75L == 0L)
        val frameBytes = channels * (bits / 8)
        require(u16(b,12) == frameBytes && u32(b,8) == rate * frameBytes)
        val mask = when (tag) {
            1 -> { require(b.size == 16 || (b.size == 18 && u16(b,16) == 0)); 0L }
            0xfffe -> {
                require(b.size == 40 && u16(b,16) == 22 && u16(b,18) == bits)
                require(b.copyOfRange(24,40).contentEquals(pcmGuid))
                u32(b,20).also { require(it == 0L || it == if (channels == 1) 4L else 3L) }
            }
            else -> error("Non-integer PCM WAV")
        }
        return Layout(channels,rate.toInt(),bits,mask)
    }
    fun geometry(layout: Layout, start: Long, size: Long, riffEnd: Long): AudioInfo {
        require(layout.channels in 1..2 && layout.bits in setOf(16,24,32))
        require(layout.rate in 8000..384000 && layout.rate % 75 == 0)
        require(layout.mask == 0L || layout.mask == if (layout.channels == 1) 4L else 3L)
        require(start >= 44 && size > 0 && size % layout.frameBytes == 0L)
        require(riffEnd in start..(0xffffffffL + 8L))
        require(size <= riffEnd - start && size + (size and 1L) <= riffEnd - start)
        val frames = size / layout.frameBytes
        require(frames <= layout.rate.toLong() * 86400L)
        return AudioInfo(layout.channels,layout.rate,layout.bits,start,size,riffEnd,layout.mask)
    }
}
