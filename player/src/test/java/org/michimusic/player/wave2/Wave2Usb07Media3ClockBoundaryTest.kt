package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * USB07 (R27.17): the Media3 boundary must bound its playout clock to evidence
 * that already exists (host reaped bytes or a validated operational receipt) and
 * must revoke the whole exclusive output on any clock/authority anomaly instead
 * of inventing a position or resuming on the Android speaker path.
 *
 * These tests drive the real `Wave2UsbMedia3AudioOutput`/`Wave2UsbDecodedPcmBridge`
 * pair over a deterministic port double; they make no DAC or physical claim.
 */
class Wave2Usb07Media3ClockBoundaryTest {
    private val format = Wave2UsbPcmInputContract(48_000, 2,
        Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0)
    private val frameBytes = format.channelCount * format.encoding.storageBytes

    private class RecordingPort : Wave2UsbPcmPacketPort {
        var open = true
        var completed: Long? = 0L
        var receipt: Wave2UsbHostClockReceipt? = null
        var cleanup = true
        val submitted = mutableListOf<Int>()
        override fun prepared(deviceKey: String, queueEpoch: Long) = open
        override fun submitExact(bytes: ByteArray, length: Int, deviceKey: String, queueEpoch: Long,
                                 format: Wave2UsbPcmInputContract):
            Wave2UsbExclusiveEngine.PacketAcceptance {
            if (length <= 0) return Wave2UsbExclusiveEngine.PacketAcceptance(false, 0, null)
            submitted += length
            return Wave2UsbExclusiveEngine.PacketAcceptance(true, length, submitted.size - 1L)
        }
        override fun completedPcmBytes(): Long? = completed
        override fun clockReceipt(): Wave2UsbHostClockReceipt? = receipt
        override fun cleanupConfirmed(): Boolean = cleanup
        override fun close() { open = false }
    }

    private class Output(
        val output: Wave2UsbMedia3AudioOutput,
        val bridge: Wave2UsbDecodedPcmBridge,
        val port: RecordingPort,
        val terminals: MutableList<Long> = mutableListOf(),
    )

    private fun independent(port: RecordingPort, clock: () -> Long?,
                            authority: () -> Boolean = { true }): Output {
        val bridge = Wave2UsbDecodedPcmBridge(port, "usb:test", 4L, format)
        val terminals = mutableListOf<Long>()
        val output = Wave2UsbMedia3AudioOutput(
            bridge, 48_000, frameBytes, clock,
            independentClockAuthority = authority,
            onTerminal = { terminals.add(1L) })
        return Output(output, bridge, port, terminals)
    }

    private fun operational(port: RecordingPort, authority: () -> Boolean = { true }): Output {
        val bridge = Wave2UsbDecodedPcmBridge(port, "usb:test", 4L, format)
        val terminals = mutableListOf<Long>()
        val output = Wave2UsbMedia3AudioOutput(
            bridge, 48_000, frameBytes, { null },
            operationalClockAuthority = authority,
            onTerminal = { terminals.add(1L) })
        return Output(output, bridge, port, terminals)
    }

    private fun pcm(bytes: Int = 288): ByteBuffer =
        ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()).apply {
            repeat(bytes) { put((it % 11).toByte()) }
            flip()
        }

    private fun write(out: Output, bytes: Int = 288) {
        assertTrue("admitted PCM write", out.output.write(pcm(bytes), 1, 0L))
        assertEquals(bytes, out.port.submitted.last())
    }

    @Test fun independentClockCannotOutrunHostCompletedBytes() {
        val port = RecordingPort()
        var clock = 0L
        val out = independent(port, clock = { clock })
        out.output.play()
        write(out)
        // 48 frames were accepted but the host has reaped none. A clock that jumps
        // ahead is not evidence and must close the lease instead of reporting time.
        clock = 2_000L
        assertEquals(C.TIME_UNSET, out.output.getPositionUs())
        assertEquals(1, out.terminals.size)
        assertTrue(out.bridge.isRevoked)
        assertFalse(port.open)
    }

    @Test fun boundedClockAcceptsOnlyReapedFrames() {
        val port = RecordingPort()
        var clock = 0L
        val out = independent(port, clock = { clock })
        out.output.play()
        write(out)
        port.completed = 288L // 48 frames exactly
        clock = 1_000L // 48 frames / 48 kHz
        assertEquals(1_000L, out.output.getPositionUs())
        assertTrue(out.terminals.isEmpty())
        assertFalse(out.bridge.isRevoked)
    }

    @Test fun regressingIndependentClockRevokesTheLease() {
        val port = RecordingPort()
        var clock = 0L
        val out = independent(port, clock = { clock })
        out.output.play()
        write(out)
        port.completed = 288L
        clock = 1_000L
        assertEquals(1_000L, out.output.getPositionUs())
        clock = 900L
        assertEquals(C.TIME_UNSET, out.output.getPositionUs())
        assertEquals(1, out.terminals.size)
    }

    @Test fun lostIndependentAuthorityStopsPcmAndPosition() {
        val port = RecordingPort()
        var clock = 0L
        var authority = true
        val out = independent(port, { clock }) { authority }
        out.output.play()
        write(out)
        port.completed = 288L
        clock = 1_000L
        assertEquals(1_000L, out.output.getPositionUs())
        authority = false
        assertEquals(C.TIME_UNSET, out.output.getPositionUs())
        assertEquals(1, out.terminals.size)
        try {
            out.output.write(pcm(), 1, 0L)
            fail("PCM must not be accepted after authority loss")
        } catch (_: AudioOutput.WriteException) {
            // Expected: the lease is terminal.
        }
        assertEquals(1, out.port.submitted.size)
    }

    @Test fun flushTerminatesInsteadOfSeekingOnTheOldLease() {
        val port = RecordingPort()
        val out = independent(port, clock = { 0L })
        out.output.play()
        write(out)
        out.output.flush()
        assertEquals(1, out.terminals.size)
        assertTrue(out.bridge.isRevoked)
        assertEquals(C.TIME_UNSET, out.output.getPositionUs())
    }

    @Test fun operationalClockCannotInventProgressForAStalledTail() {
        val port = RecordingPort()
        port.completed = 0L
        port.receipt = Wave2UsbHostClockReceipt(0, 0, 0, 0, 1_000_000_000)
        val out = operational(port)
        out.output.play()
        write(out)
        // Submitted bytes are in flight; no completion. The operational estimate may
        // report only already-competed time, never a predicted position.
        port.receipt = Wave2UsbHostClockReceipt(288, 0, 0, 1, 2_000_000_000)
        assertEquals(0L, out.output.getPositionUs())
        // A stalled tail beyond the bounded wait is a revocation, not invented progress.
        port.receipt = Wave2UsbHostClockReceipt(288, 0, 0, 1, 2_600_000_000)
        assertEquals(C.TIME_UNSET, out.output.getPositionUs())
        assertEquals(1, out.terminals.size)
        assertTrue(out.bridge.isRevoked)
    }

    @Test fun operationalReceiptBeyondAcceptedBytesRevokes() {
        val port = RecordingPort()
        port.completed = 0L
        port.receipt = Wave2UsbHostClockReceipt(0, 0, 0, 0, 1_000_000_000)
        val out = operational(port)
        out.output.play()
        write(out)
        port.receipt = Wave2UsbHostClockReceipt(576, 576, 500_000_000, 0, 1_000_000_000)
        assertEquals(C.TIME_UNSET, out.output.getPositionUs())
        assertEquals(1, out.terminals.size)
    }

    @Test fun media3ParameterOrVolumeChangesRevokeTheExactStream() {
        val a = independent(RecordingPort(), clock = { 0L })
        a.output.play()
        write(a)
        a.output.setVolume(0.5f)
        assertEquals(1, a.terminals.size)

        val b = independent(RecordingPort(), clock = { 0L })
        b.output.play()
        write(b)
        b.output.setPlaybackParameters(PlaybackParameters(1.25f))
        assertEquals(1, b.terminals.size)

        val c = independent(RecordingPort(), clock = { 0L })
        c.output.play()
        write(c)
        c.output.setOffloadDelayPadding(1, 0)
        assertEquals(1, c.terminals.size)
    }

    @Test fun exactSourceBudgetRequiresAnOperationalAuthorityToConstruct() {
        try {
            Wave2UsbMedia3AudioOutput(
                Wave2UsbDecodedPcmBridge(RecordingPort(), "usb:test", 4L, format),
                48_000, frameBytes, { 0L }, exactSourceFrames = { 48L })
            fail("an exact source budget without an operational clock is not admissible")
        } catch (_: IllegalArgumentException) {
            // Expected: the boundary refuses to infer a budget from an unknown clock.
        }
    }
}
