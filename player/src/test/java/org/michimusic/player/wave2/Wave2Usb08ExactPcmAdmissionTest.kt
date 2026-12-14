package org.michimusic.player.wave2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB08: exact decoded-PCM admission and explicit native backpressure. */
class Wave2Usb08ExactPcmAdmissionTest {
    private fun prepared(subslot: Int = 3, bits: Int = 24, packetBytes: Int = 288,
                         iso: FakeUsbIso = FakeUsbIso()): Pair<Wave2UsbExclusiveEngine, FakeUsbIso> {
        var now = 0L
        iso.feedbackObservation = { ((1L shl 32) or 786_432L) to now }
        val topology = Wave2Uac2Topology.inspect(
            Wave2UsbDescriptors.uac2(subslot = subslot, bits = bits, packetBytes = packetBytes))
        val engine = Wave2UsbExclusiveEngine(FakeUsbHost(controlPort = FakeUsbControl()), iso) { now }
        assertEquals(Wave2UsbExclusivePhase.PREPARED,
            engine.prepare(Wave2UsbDescriptors.request(subslot = subslot, bits = bits), topology).phase)
        return engine to iso
    }

    @Test fun sourceAndWireLayoutMustMatchTheDeclaredSubslot() {
        val signed16 = Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE
        val signed24 = Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED
        val native24 = Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE
        val signed32 = Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE
        assertTrue(Wave2UsbPcmDirectGate.wireLayoutMatches(signed16, 2, 16))
        assertFalse(Wave2UsbPcmDirectGate.wireLayoutMatches(signed16, 4, 16))
        assertTrue(Wave2UsbPcmDirectGate.wireLayoutMatches(signed24, 3, 24))
        assertTrue(Wave2UsbPcmDirectGate.wireLayoutMatches(signed24, 4, 24))
        assertFalse(Wave2UsbPcmDirectGate.wireLayoutMatches(signed24, 4, 16))
        assertTrue(Wave2UsbPcmDirectGate.wireLayoutMatches(native24, 4, 24))
        assertTrue(Wave2UsbPcmDirectGate.wireLayoutMatches(native24, 3, 24))
        assertTrue(Wave2UsbPcmDirectGate.wireLayoutMatches(signed32, 4, 32))
        assertFalse(Wave2UsbPcmDirectGate.wireLayoutMatches(
            Wave2UsbPcmInputContract.Encoding.UNKNOWN, 4, 32))
    }

    @Test fun paddingBytesAreVerifiedBeforeAdmission() {
        val native24 = Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE
        assertTrue(Wave2UsbPcmDirectGate.validPadding(native24, ByteArray(8), 0, 8))
        val dirty = ByteArray(8).apply { this[0] = 1 }
        assertFalse(Wave2UsbPcmDirectGate.validPadding(native24, dirty, 0, 8))
        assertFalse(Wave2UsbPcmDirectGate.validPadding(native24, ByteArray(8), 1, 4))
        // Packed 24 has no padding byte, so data content is not an admission gate.
        assertTrue(Wave2UsbPcmDirectGate.validPadding(
            Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, dirty, 0, 6))
    }

    @Test fun sourceByteCountNeverCreditsPadding() {
        assertEquals(216L, Wave2UsbPcmDirectGate.sourceByteCount(288, 6, 8))
        assertNull(Wave2UsbPcmDirectGate.sourceByteCount(287, 6, 8))
        assertNull(Wave2UsbPcmDirectGate.sourceByteCount(-8, 6, 8))
        assertNull(Wave2UsbPcmDirectGate.sourceByteCount(288, 0, 8))
    }

    @Test fun provenanceSignaturesCannotCrossEncodings() {
        val native24 = Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE
        val signed32 = Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE
        val hex = "a".repeat(64)
        assertTrue(Wave2UsbPcmDirectGate.signatureMatchesEncoding("native:flac:24:$hex", native24))
        assertFalse(Wave2UsbPcmDirectGate.signatureMatchesEncoding("native:flac:24:$hex", signed32))
        assertFalse(Wave2UsbPcmDirectGate.signatureMatchesEncoding("rawcue:wav:16:$hex", signed32))
        assertFalse(Wave2UsbPcmDirectGate.signatureMatchesEncoding("rawcue:aiff:24:$hex", signed32))
    }

    @Test fun gateRejectsDspSpeedAndFloatBeforeTransport() {
        val source = Wave2UsbPcmInputContract(48_000, 2,
            Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0)
        val request = Wave2UsbDescriptors.request()
        assertTrue(Wave2UsbPcmDirectGate.matches(source, request))
        assertFalse(Wave2UsbPcmDirectGate.matches(source.copy(processorCount = 1), request))
        assertFalse(Wave2UsbPcmDirectGate.matches(source.copy(
            playbackSpeedNumerator = 2), request))
        assertFalse(Wave2UsbPcmDirectGate.matches(source.copy(
            encoding = Wave2UsbPcmInputContract.Encoding.FLOAT_32_LE), request))
        assertFalse(Wave2UsbPcmDirectGate.matches(source, request.copy(validBits = 16)))
    }

    @Test fun nativeBackpressureDoesNotConsumeOrAdvanceTheSession() {
        val (engine, iso) = prepared()
        iso.submitResult = Wave2UsbIsoSubmitResult.BACKPRESSURE
        val blocked = engine.submitExactDecodedPcm(ByteArray(288), 0, 288, "usb:test", 4L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0))
        assertFalse(blocked.accepted)
        assertEquals(0, blocked.bytesConsumed)
        assertEquals(0L, engine.state.packetsAcceptedByTransport)
        assertEquals(Wave2UsbExclusivePhase.PREPARED, engine.state.phase)
        iso.submitResult = Wave2UsbIsoSubmitResult.ACCEPTED
        val accepted = engine.submitExactDecodedPcm(ByteArray(288), 0, 288, "usb:test", 4L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0))
        assertTrue(accepted.accepted)
        assertEquals(0L, accepted.packetNumber) // the blocked packet was never committed
        assertEquals(1L, engine.state.packetsAcceptedByTransport)
    }

    @Test fun packed24IsExpandedIntoA24In32WireFrameWithoutScaling() {
        val (engine, iso) = prepared(subslot = 4, bits = 24, packetBytes = 384)
        val pcm = ByteArray(288) { (it % 251).toByte() }
        val accepted = engine.submitExactDecodedPcm(pcm, 0, 288, "usb:test", 4L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0))
        assertTrue(accepted.accepted)
        assertEquals(288, accepted.bytesConsumed)
        assertEquals(384, iso.lastCount)
        val wire = requireNotNull(iso.lastBytes)
        // Every 4-byte wire frame is a zero pad byte followed by the 3 source bytes.
        assertEquals(0, wire[0].toInt())
        assertArrayEquals(pcm.copyOfRange(0, 3), wire.copyOfRange(1, 4))
        assertEquals(0, wire[4].toInt())
        assertArrayEquals(pcm.copyOfRange(3, 6), wire.copyOfRange(5, 8))
    }

    @Test fun nativePaddingMismatchRejectsAndClosesTheLease() {
        val (engine, _) = prepared(subslot = 4, bits = 24, packetBytes = 384)
        val pcm = ByteArray(384).apply { this[0] = 1 }
        val accepted = engine.submitExactDecodedPcm(pcm, 0, 384, "usb:test", 4L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE, 0))
        assertFalse(accepted.accepted)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)
        assertEquals("decoded PCM differs from the exclusive transport contract", engine.state.reason)
    }

    @Test fun unalignedBufferAndForeignEpochAreRejected() {
        val (engine, _) = prepared()
        assertFalse(engine.submitExactDecodedPcm(ByteArray(287), 0, 287, "usb:test", 4L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0)).accepted)
        assertEquals(Wave2UsbExclusivePhase.REJECTED, engine.state.phase)

        val (fresh, _) = prepared()
        assertFalse(fresh.submitExactDecodedPcm(ByteArray(288), 0, 288, "usb:test", 5L,
            Wave2UsbPcmInputContract(48_000, 2,
                Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0)).accepted)
        assertEquals(Wave2UsbExclusivePhase.PREPARED, fresh.state.phase)
    }

    @Test fun terminalWriteSealsTheInputAndRejectsLaterPcm() {
        val (engine, _) = prepared()
        val source = Wave2UsbPcmInputContract(48_000, 2,
            Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED, 0)
        assertTrue(engine.submitExactDecodedPcm(ByteArray(288), 0, 288, "usb:test", 4L,
            source, terminalInput = true).accepted)
        assertFalse(engine.submitExactDecodedPcm(ByteArray(288), 0, 288, "usb:test", 4L,
            source).accepted)
        assertTrue(engine.sealPcmInput("usb:test", 4L))
    }
}
