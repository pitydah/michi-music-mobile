package org.michimusic.player.wave2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * FMT08: 32-bit FLAC is decoded by the opt-in native extractor contract the
 * production factory installs, and a real libFLAC flush re-establishes the
 * decoder between packets. A CRC fault is terminal and emits no PCM.
 */
class Wave2Fmt08Flac32NativeDecoderTest {
    @Before
    fun requireHostBuild() {
        assumeTrue("host native lossless build not prepared", Wave2NativeLosslessHost.requireFixtures() != null)
    }

    private fun streamInfo() = Wave2NativeLosslessHost.bytes("flac32.info").also {
        assertEquals(34, it.size)
        assertEquals(4_096, Wave2NativeLosslessHost.u16be(it, 2))
        assertEquals(32, Wave2NativeLosslessHost.flacBits(it))
    }

    private fun contract() = requireNotNull(Wave2NativeLossless.contract(Wave2NativeLosslessHost.flacFormat(streamInfo())))
        .also {
            assertEquals(2, it.codec)
            assertEquals("flac", it.name)
            assertEquals(32, it.bits)
            assertEquals(4_096, it.maxFrames)
        }

    private fun open(value: Wave2NativeLossless.Contract) =
        Wave2NativeLossless.open(value.codec, value.init, value.rate, value.channels, value.bits, value.maxFrames)

    @Test
    fun flac32FormatContractAndNativeRoundTripAreBitExact() {
        val info = streamInfo()
        val typed = contract()
        assertEquals(Wave2NativeLosslessHost.flacFormat(info).sampleRate, typed.rate)
        assertEquals(Wave2NativeLosslessHost.flacFormat(info).channelCount, typed.channels)
        assertArrayEquals(info, typed.init)

        val handle = open(typed)
        assertTrue("native open failed", handle != 0L)
        try {
            val packets = Wave2NativeLosslessHost.packets("flac32.packets", "flac32.flac")
            assertTrue("expected real packets", packets.size >= 3)
            val decoded = packets.mapIndexed { index, packet ->
                requireNotNull(Wave2NativeLossless.decode(handle, packet, packet.size)) { "packet $index" }
            }
            val frameBytes = typed.maxFrames * typed.channels * 4
            decoded.forEach { assertTrue("packet PCM bound", it.size in 4..frameBytes) }
            assertTrue("only the final packet may be short", decoded.dropLast(1).all { it.size == frameBytes })
            val expected = Wave2NativeLosslessHost.bytes("src32.raw")
            assertEquals(expected.size, decoded.sumOf { it.size })
            assertArrayEquals(expected, Wave2NativeLosslessHost.concat(decoded))
        } finally {
            Wave2NativeLossless.close(handle)
        }
    }

    @Test
    fun flac32FlushReproducesTheSameFrame() {
        val handle = open(contract())
        assertTrue(handle != 0L)
        try {
            val packets = Wave2NativeLosslessHost.packets("flac32.packets", "flac32.flac")
            val first = requireNotNull(Wave2NativeLossless.decode(handle, packets[0], packets[0].size))
            val last = packets.lastIndex
            assertTrue(Wave2NativeLossless.flush(handle))
            val redecodedLast = requireNotNull(Wave2NativeLossless.decode(handle, packets[last], packets[last].size))
            assertTrue(Wave2NativeLossless.flush(handle))
            val redecodedFirst = requireNotNull(Wave2NativeLossless.decode(handle, packets[0], packets[0].size))
            assertArrayEquals(first, redecodedFirst)
            assertTrue(redecodedLast.isNotEmpty())
        } finally {
            Wave2NativeLossless.close(handle)
        }
    }

    @Test
    fun flac32CorruptCrcIsTerminalAndEmitsNoPcm() {
        val handle = open(contract())
        assertTrue(handle != 0L)
        try {
            val packet = Wave2NativeLosslessHost.packets("flac32.packets", "flac32.flac").first()
            val corrupt = packet.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
            assertNull(Wave2NativeLossless.decode(handle, corrupt, corrupt.size))
            assertFalse(Wave2NativeLossless.flush(handle))
        } finally {
            Wave2NativeLossless.close(handle)
        }
    }

    @Test
    fun flac32MismatchedStreamInfoIsRejectedAtOpen() {
        val typed = contract()
        assertEquals(0L, open(typed.copy(bits = 24)))
        assertEquals(0L, open(typed.copy(rate = 44_100)))
        assertEquals(0L, open(typed.copy(channels = 1)))
        assertEquals(0L, open(typed.copy(maxFrames = 8_192)))
        assertEquals(0L, open(typed.copy(init = typed.init.copyOfRange(0, 33))))
        val handle = open(typed)
        assertTrue(handle != 0L)
        try {
            val packet = Wave2NativeLosslessHost.packets("flac32.packets", "flac32.flac").first()
            assertNull(Wave2NativeLossless.decode(handle, packet, 0))
            assertNull(Wave2NativeLossless.decode(handle, packet, packet.size + 1))
        } finally {
            Wave2NativeLossless.close(handle)
        }
    }
}
