package org.michimusic.player.wave2

import java.nio.ByteBuffer
import java.security.MessageDigest

enum class BitExactReceiptVerdict {
    BIT_IDENTICAL_TO_DISPATCH_BOUNDARY,
    NOT_BIT_IDENTICAL,
    PARTIAL_CAPTURE_MATCH,
    INCOMPLETE_OR_ABORTED,
}

data class BitExactCaptureReceipt(
    val formatDescription: String,
    val outputSlotBitDepth: Int,
    val sourceBitDepth: Int,
    val sampleRateHz: Int,
    val channelCount: Int,
    val captureBytes: Long,
    val sourceBytes: Long,
    val captureSha256: String,
    val sourceSha256: String,
    val flacEmbeddedMd5Verified: Boolean?,
    val hadRecentMedia3FlushRampRisk: Boolean,
    val verdict: BitExactReceiptVerdict,
) {
    fun toReproducibleFfmpegCommand(filenamePlaceholder: String = "track.flac"): String {
        val fmt = when (outputSlotBitDepth) { 16 -> "s16le"; 24 -> "s24le"; 32 -> "s32le"; else -> "s16le" }
        return if (verdict == BitExactReceiptVerdict.PARTIAL_CAPTURE_MATCH) {
            "ffmpeg -i $filenamePlaceholder -f $fmt - | head -c $sourceBytes | sha256sum"
        } else {
            "ffmpeg -i $filenamePlaceholder -f $fmt - | sha256sum"
        }
    }
}

class Wave2StreamingPcmHasher(private val slotBitDepth: Int) {
    private val digest = MessageDigest.getInstance("SHA-256")
    private var totalBytes = 0L
    private var scratch = ByteArray(4096)

    @Synchronized
    fun updateFromBuffer(buffer: ByteBuffer) {
        val dup = buffer.duplicate()
        while (dup.hasRemaining()) {
            val chunk = dup.remaining().coerceAtMost(scratch.size)
            dup.get(scratch, 0, chunk)
            digest.update(scratch, 0, chunk)
            totalBytes += chunk.toLong()
        }
    }

    @Synchronized
    fun update16BitInto24BitSlot(pcm16Le: ByteArray, length: Int = pcm16Le.size) {
        require(slotBitDepth == 24 && length % 2 == 0)
        val needed = (length / 2) * 3
        if (scratch.size < needed) scratch = ByteArray(needed)
        var outIdx = 0
        var inIdx = 0
        while (inIdx < length) {
            scratch[outIdx++] = 0x00
            scratch[outIdx++] = pcm16Le[inIdx++]
            scratch[outIdx++] = pcm16Le[inIdx++]
        }
        digest.update(scratch, 0, outIdx)
        totalBytes += outIdx.toLong()
    }

    @Synchronized
    fun finish(): Pair<Long, String> =
        totalBytes to digest.digest().joinToString("") { "%02x".format(it) }
}
