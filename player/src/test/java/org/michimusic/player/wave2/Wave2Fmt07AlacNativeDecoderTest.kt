package org.michimusic.player.wave2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * FMT07: ALAC is decoded by the opt-in native extractor contract that the
 * production factory installs. This host qualification proves the production
 * Format -> [Wave2NativeLossless.Contract] -> JNI path returns bit-exact PCM for
 * real ALAC packets, and that flush reproduces the same frame.
 */
class Wave2Fmt07AlacNativeDecoderTest {
    @Before
    fun requireHostBuild() {
        assumeTrue("host native lossless build not prepared", Wave2NativeLosslessHost.requireFixtures() != null)
    }

    private fun cookie() = Wave2NativeLosslessHost.bytes("alac.cookie").also {
        assertEquals(36, it.size)
        assertEquals(36, Wave2NativeLosslessHost.u32be(it, 0))
        assertEquals(0x616c6163, Wave2NativeLosslessHost.u32be(it, 4))
    }

    private fun contract() = requireNotNull(Wave2NativeLossless.contract(Wave2NativeLosslessHost.alacFormat(cookie())))

    private fun open(value: Wave2NativeLossless.Contract) =
        Wave2NativeLossless.open(value.codec, value.init, value.rate, value.channels, value.bits, value.maxFrames)

    @Test
    fun alacFormatContractAndNativeRoundTripAreBitExact() {
        val cookie = cookie()
        val typed = contract()
        assertEquals(1, typed.codec)
        assertEquals("alac", typed.name)
        assertEquals(24, typed.bits)
        assertEquals(4_096, typed.maxFrames)
        assertEquals(Wave2NativeLosslessHost.u32be(cookie, 32), typed.rate)
        assertEquals(cookie[21].toInt() and 255, typed.channels)
        assertArrayEquals(cookie, typed.init)

        val handle = open(typed)
        assertTrue("native open failed", handle != 0L)
        try {
            val packets = Wave2NativeLosslessHost.packets("alac.packets", "alac.m4a")
            assertTrue("expected real packets", packets.size >= 3)
            val decoded = packets.mapIndexed { index, packet ->
                requireNotNull(Wave2NativeLossless.decode(handle, packet, packet.size)) { "packet $index" }
            }
            val expected = Wave2NativeLosslessHost.bytes("src24.raw")
            assertEquals(expected.size, decoded.sumOf { it.size })
            assertArrayEquals(expected, Wave2NativeLosslessHost.concat(decoded))
        } finally {
            Wave2NativeLossless.close(handle)
        }
    }

    @Test
    fun alacFlushReproducesTheSameFrame() {
        val typed = contract()
        val handle = open(typed)
        assertTrue(handle != 0L)
        try {
            val packets = Wave2NativeLosslessHost.packets("alac.packets", "alac.m4a")
            val first = requireNotNull(Wave2NativeLossless.decode(handle, packets[0], packets[0].size))
            assertTrue(Wave2NativeLossless.flush(handle))
            val middle = packets.size / 2
            val redecodedMiddle = requireNotNull(Wave2NativeLossless.decode(handle, packets[middle], packets[middle].size))
            assertTrue(Wave2NativeLossless.flush(handle))
            val redecodedFirst = requireNotNull(Wave2NativeLossless.decode(handle, packets[0], packets[0].size))
            assertArrayEquals(first, redecodedFirst)
            assertTrue(redecodedMiddle.isNotEmpty())
        } finally {
            Wave2NativeLossless.close(handle)
        }
    }

    @Test
    fun alacMismatchedCookieIsRejectedBeforeAnyDecode() {
        val typed = contract()
        assertEquals(0L, open(typed.copy(bits = 16)))
        assertEquals(0L, open(typed.copy(rate = 44_100)))
        assertEquals(0L, open(typed.copy(channels = 1)))
        assertEquals(0L, open(typed.copy(maxFrames = 8_192)))
        val tampered = typed.init.copyOf().also { it[17] = 16 }
        assertEquals(0L, open(typed.copy(init = tampered)))
        assertEquals(0L, open(typed.copy(init = typed.init.copyOfRange(0, 35))))
        val handle = open(typed)
        assertTrue(handle != 0L)
        try {
            val packet = Wave2NativeLosslessHost.packets("alac.packets", "alac.m4a").first()
            assertNull(Wave2NativeLossless.decode(handle, packet, 0))
            assertNull(Wave2NativeLossless.decode(handle, packet, packet.size + 1))
        } finally {
            Wave2NativeLossless.close(handle)
        }
    }
}
