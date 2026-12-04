package org.michimusic.player.wave2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class Wave2AiffPcmTest {
    private fun comm(bits: Int = 16, channels: Int = 1, frames: Long = 1,
                     rate: ByteArray = byteArrayOf(0x40, 0x0E, 0xAC.toByte(), 0x44, 0, 0, 0, 0, 0, 0),
                     compression: String? = null): ByteArray =
        byteArrayOf((channels ushr 8).toByte(), channels.toByte()) +
            byteArrayOf((frames ushr 24).toByte(), (frames ushr 16).toByte(),
                (frames ushr 8).toByte(), frames.toByte()) +
            byteArrayOf((bits ushr 8).toByte(), bits.toByte()) + rate +
            (compression?.toByteArray(Charsets.US_ASCII) ?: byteArrayOf())

    @Test fun aiffBigEndian24ToLittleEndian() {
        val info = Wave2AiffPcm.parseComm(comm(bits = 24), false)
        assertArrayEquals(byteArrayOf(0x56, 0x34, 0x12),
            Wave2AiffPcm.toLittleEndianPcm(byteArrayOf(0x12, 0x34, 0x56), 3, info))
    }

    @Test fun aifcSowtDoesNotSwap() {
        val info = Wave2AiffPcm.parseComm(comm(bits = 16, compression = "sowt"), true)
        assertArrayEquals(byteArrayOf(0x34, 0x12),
            Wave2AiffPcm.toLittleEndianPcm(byteArrayOf(0x34, 0x12), 2, info))
    }

    @Test fun signedEightBitWidensToSignedPcm16() {
        val info = Wave2AiffPcm.parseComm(comm(bits = 8, frames = 2), false)
        assertEquals(16, info.outputBitsPerSample)
        assertArrayEquals(byteArrayOf(0, -128, 0, 127),
            Wave2AiffPcm.toLittleEndianPcm(byteArrayOf(-128, 127), 2, info))
    }

    @Test fun extendedRate44100Exact() {
        assertEquals(44100, Wave2AiffPcm.parseComm(comm(), false).sampleRateHz)
    }

    @Test fun compressedAifcIsNotMistakenForPcm() {
        assertThrows(IllegalArgumentException::class.java) {
            Wave2AiffPcm.parseComm(comm(bits = 32, compression = "fl32"), true)
        }
    }

    @Test fun shortChunkFailsClosed() {
        assertThrows(IllegalArgumentException::class.java) {
            Wave2AiffPcm.parseComm(ByteArray(17), false)
        }
    }

    @Test fun partialInterleavedFrameFailsClosed() {
        val info = Wave2AiffPcm.parseComm(comm(bits = 24, channels = 2), false)
        assertThrows(IllegalArgumentException::class.java) {
            Wave2AiffPcm.toLittleEndianPcm(ByteArray(5), 5, info)
        }
    }

    @Test fun seekFrameIsBoundedAndAligned() {
        val info = Wave2AiffPcm.parseComm(comm(frames = 44100), false)
        assertEquals(22050L, Wave2AiffPcm.seekFrame(500_000L, info))
        assertEquals(44100L, Wave2AiffPcm.seekFrame(10_000_000L, info))
    }
}
