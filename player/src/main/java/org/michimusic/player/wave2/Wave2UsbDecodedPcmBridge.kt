package org.michimusic.player.wave2

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * R14: the byte-accurate Media3 AudioOutput.write() admission boundary.
 * This bridge does not create an AudioTrack, start playback, select a USB device,
 * resample, or claim bit-perfect output. The future Media3 AudioOutput must use
 * one bridge per exclusive output lease, never duplicate the PCM to AudioTrack.
 * Every method runs on the owner's playback thread.
 */
interface Wave2UsbPcmPacketPort {
    fun prepared(deviceKey: String, queueEpoch: Long): Boolean
    fun submitExact(
        bytes: ByteArray, length: Int, deviceKey: String, queueEpoch: Long,
        format: Wave2UsbPcmInputContract,
    ): Wave2UsbExclusiveEngine.PacketAcceptance
    /** Monotonic completed USBFS OUT bytes. Not a DAC playback timestamp. */
    fun completedPcmBytes(): Long? = null
    fun clockReceipt(): Wave2UsbHostClockReceipt? = null
    fun beginDrain(): Boolean = true
    fun cleanupConfirmed(): Boolean = false
    /** Only bytes known to be in host staging and zeroed at terminal close. */
    fun discardedStagingBytes(): Long? = null
    /** Accepted source-domain bytes directly acknowledged by the transport, not by a clock poll.
     * A terminal lower bound only; implementations must not pump or read the device here. */
    fun submittedBytesAtClose(): Long? = null
    fun nativeTerminalReceipt(): Wave2UsbNativeTerminalReceipt? = null
    fun close()
}

/** Exact adapter to R13's real fail-closed UAC2 engine. No fake second player. */
class Wave2UsbExclusiveEnginePcmPort(
    private val engine: Wave2UsbExclusiveEngine,
) : Wave2UsbPcmPacketPort {
    // Bounded, per-lease staging: Media3 can split a USB interval into tiny PCM buffers.
    companion object { const val STAGING_BYTES = 6_144 }
    private val leaseToken = engine.bindPcmLease()
    private val pending = ByteArray(STAGING_BYTES)
    private var size = 0
    private var format: Wave2UsbPcmInputContract? = null
    private var key: String? = null
    private var epoch = -1L
    private var draining = false
    private var closed = false
    private var stagingCertain = true
    private var unacknowledgedWrite = false
    private var discardedAtClose: Long? = null
    private var submittedSourceBytes = 0L
    private var submittedAtClose: Long? = null

    override fun prepared(deviceKey: String, queueEpoch: Long): Boolean =
        !closed && engine.ownsPcmLease(leaseToken) && engine.hasLivePcmAuthority(deviceKey, queueEpoch) &&
            engine.ownsPcmLease(leaseToken) &&
            (key == null || (key == deviceKey && epoch == queueEpoch))

    private fun pump() {
        val k = key ?: return
        val fmt = format ?: return
        repeat(8) {
            if (size == 0) {
                if (draining) engine.sealPcmInput(k, epoch)
                return
            }
            if (!prepared(k, epoch)) return
            stagingCertain = false // native acceptance may precede a terminal failure
            val result = engine.submitExactDecodedPcm(pending, 0, size, k, epoch, fmt, draining)
            if (!result.accepted) {
                stagingCertain = prepared(k, epoch) // only live backpressure leaves bytes staged
                return
            }
            val frame = fmt.channelCount * fmt.encoding.storageBytes
            check(result.bytesConsumed in 1..size && result.bytesConsumed % frame == 0 &&
                submittedSourceBytes <= Long.MAX_VALUE - result.bytesConsumed)
            // A successful engine receipt is in source bytes, even for packed24 -> wire32.
            // Record it before moving staging; never depend on a later clock poll.
            submittedSourceBytes += result.bytesConsumed.toLong()
            size -= result.bytesConsumed
            pending.copyInto(pending, 0, result.bytesConsumed, result.bytesConsumed + size)
            stagingCertain = true
        }
    }

    override fun submitExact(
        bytes: ByteArray, length: Int, deviceKey: String, queueEpoch: Long,
        format: Wave2UsbPcmInputContract,
    ): Wave2UsbExclusiveEngine.PacketAcceptance {
        fun no() = Wave2UsbExclusiveEngine.PacketAcceptance(false, 0, null)
        val frame = format.channelCount * format.encoding.storageBytes
        if (draining || !prepared(deviceKey, queueEpoch) || frame <= 0 || length !in 1..bytes.size ||
            length % frame != 0 || !Wave2UsbPcmDirectGate.validPadding(format.encoding,bytes,0,length) ||
            !engine.acceptsExactPcm(deviceKey, queueEpoch, format) ||
            (this.format != null && this.format != format)) { close(); return no() }
        this.format = format; key = deviceKey; epoch = queueEpoch
        pump()
        if (!prepared(deviceKey, queueEpoch)) { close(); return no() }
        val n = minOf(length, ((pending.size - size) / frame) * frame)
        if (n == 0) return no()
        unacknowledgedWrite = true
        bytes.copyInto(pending, size, 0, n)
        size += n
        pump()
        if (!prepared(deviceKey, queueEpoch)) { close(); return no() }
        unacknowledgedWrite = false
        // Accepted by bounded host staging, NOT necessarily submitted to USB.
        return Wave2UsbExclusiveEngine.PacketAcceptance(true, n, null)
    }

    override fun beginDrain(): Boolean {
        if (closed || !engine.ownsPcmLease(leaseToken)) return false
        draining = true
        pump()
        if (key == null) {
            val k = engine.state.deviceKey ?: return false
            val e = engine.state.queueEpoch ?: return false
            return engine.sealPcmInput(k, e)
        }
        return !closed && (key?.let { prepared(it, epoch) } ?: false)
    }
    override fun completedPcmBytes(): Long? {
        if (closed || !engine.ownsPcmLease(leaseToken)) return null
        pump()
        if (!engine.ownsPcmLease(leaseToken)) return null
        return engine.state.deviceKey?.let { k ->
            engine.state.queueEpoch?.let { e ->
                engine.completedPcmBytes(k, e)?.let { engine.decodedByteCount(it, format) }
                    ?.takeIf { it in 0..submittedSourceBytes }
            }
        }
    }
    override fun clockReceipt(): Wave2UsbHostClockReceipt? {
        if (closed || !engine.ownsPcmLease(leaseToken)) return null
        pump()
        if (!engine.ownsPcmLease(leaseToken)) return null
        return engine.state.deviceKey?.let { k ->
            engine.state.queueEpoch?.let { e ->
                engine.clockReceipt(k, e)?.let { raw ->
                    val submitted = engine.decodedByteCount(raw.submittedBytes, format) ?: return null
                    val completed = engine.decodedByteCount(raw.completedBytes, format) ?: return null
                    if (submitted != submittedSourceBytes || completed !in 0..submitted) return null
                    raw.copy(submittedBytes = submitted, completedBytes = completed)
                }
            }
        }
    }
    override fun cleanupConfirmed(): Boolean = closed && leaseToken.cleanupConfirmed
    override fun discardedStagingBytes(): Long? = if (closed) discardedAtClose else null
    override fun submittedBytesAtClose(): Long? = if (closed) submittedAtClose else null
    override fun nativeTerminalReceipt(): Wave2UsbNativeTerminalReceipt? = if (closed) leaseToken.nativeTerminalReceipt else null
    override fun close() {
        if (closed) return
        submittedAtClose = submittedSourceBytes
        discardedAtClose = if (stagingCertain && !unacknowledgedWrite) size.toLong() else null
        closed = true; size = 0; pending.fill(0)
        if (engine.ownsPcmLease(leaseToken)) engine.shutdown()
    }
}

/** Terminal diagnostic, scoped to a single bridge. Completion is a lower bound
 * of contiguous host USB transfers, not acoustic playout. Never feeds the clock. */
data class Wave2UsbTerminalPcmReceipt(
    val acceptedFrames: Long, val submittedFramesLowerBound: Long, val completedFramesLowerBound: Long,
    val discardedStagingFrames: Long, val unconfirmedFrames: Long,
    val unacknowledgedWritePossible: Boolean, val portCleanupConfirmed: Boolean,
    /** Maximum frames offered by the interrupted bridge write but not credited to Media3.
     * This is outside acceptedFrames, not proof that any such frames reached USB. */
    val unacknowledgedFramesUpperBound: Long = 0L,
    /** Independent wire-domain ledger. Never add to acknowledged source frames. */
    val nativeTerminal: Wave2UsbNativeTerminalReceipt? = null,
    /** EOS drain was accepted by the live PCM port before terminal cleanup. */
    val drainAccepted: Boolean = false,
    /** Exact source budget corroborated at natural EOS, never inferred from accepted bytes. */
    val exactDrainedFrames: Long? = null,
) {
    /** Minimum already-submitted frames for which contiguous completion was not observed. */
    val submittedNotConfirmedFrames: Long get() = submittedFramesLowerBound - completedFramesLowerBound
    /** Acknowledged frames not classified as submitted or discarded. */
    val unclassifiedAcceptedFrames: Long get() = acceptedFrames - submittedFramesLowerBound - discardedStagingFrames

    /** Only a completely reconciled host ledger permits an album boundary.
     * Native wire bytes can have a different width from decoder PCM. A stale
     * clock lower bound is allowed, but never a discarded/uncertain source frame.
     * This is transport evidence, NOT independent DAC playout. */
    fun completeExactHostTransferForContinuation(wireFrameBytes: Int, expectedFrames: Long?): Boolean =
        expectedFrames != null && expectedFrames > 0L && exactDrainedFrames == expectedFrames &&
            acceptedFrames == expectedFrames && completeHostTransferForContinuation(wireFrameBytes)

    fun completeHostTransferForContinuation(wireFrameBytes: Int): Boolean {
        val n = nativeTerminal ?: return false
        if (wireFrameBytes !in 2..32 || acceptedFrames <= 0L ||
            acceptedFrames > Long.MAX_VALUE / wireFrameBytes ||
            !drainAccepted || !portCleanupConfirmed || !n.cleanupConfirmed || unacknowledgedWritePossible ||
            unacknowledgedFramesUpperBound != 0L || discardedStagingFrames != 0L ||
            submittedFramesLowerBound != acceptedFrames || completedFramesLowerBound !in 0L..acceptedFrames ||
            unconfirmedFrames != acceptedFrames - completedFramesLowerBound) return false
        val wire = acceptedFrames * wireFrameBytes
        return n.submittedWireBytes == wire && n.fullCompletionWireBytes == wire &&
            n.contiguousWireBytes == wire && n.packetReportedOkBytes == wire &&
            n.zeroCancellationWireBytes == 0L && n.otherReapedWireBytes == 0L &&
            n.unreapedWireBytes == 0L && n.packetReportedErrorBytes == 0L &&
            n.packetReportedRemainderBytes == 0L && n.packetUnknownBytes == 0L
    }
}

/** Closed on flush/seek/route transfer: no implicit restart on the same lease. */
class Wave2UsbDecodedPcmBridge(
    private val port: Wave2UsbPcmPacketPort,
    private val deviceKey: String,
    private val queueEpoch: Long,
    private val format: Wave2UsbPcmInputContract,
) {
    enum class Status { COMPLETE, PARTIAL, BACKPRESSURE, REVOKED }
    data class Write(val status: Status, val bytesAccepted: Int)

    private val frameBytes = format.channelCount * format.encoding.storageBytes
    private val packetScratch = ByteArray(3_072)
    private var activeBuffer: ByteBuffer? = null
    private var expectedPosition = 0
    private var expectedLimit = 0
    private var expectedTimeUs = 0L
    private var expectedAccessUnits = 0
    private var revoked = false
    private var closeFailed = false
    private var ioActive = false
    private var cleanupStarted = false
    private val cleanupCallbacks = mutableListOf<() -> Unit>()
    private var draining = false
    private var drainAccepted = false
    private var exactDrainedFrames: Long? = null

    init {
        require(deviceKey.isNotBlank() && queueEpoch >= 0)
        require(format.channelCount in 1..8 && frameBytes in 2..32)
        require(format.encoding != Wave2UsbPcmInputContract.Encoding.UNKNOWN)
    }

    val isRevoked: Boolean get() = revoked
    private var acceptedBytesTotal: Long = 0L
    val acceptedBytesByHost: Long get() = acceptedBytesTotal
    val acceptedFramesByHost: Long get() = acceptedBytesTotal / frameBytes
    private var lastCompletedBytes = 0L
    private var lastSubmittedBytes = 0L
    private var uncertainWrite = false
    private var uncertainWriteBytes = 0
    private var terminalReceipt: Wave2UsbTerminalPcmReceipt? = null
    fun terminalPcmReceipt(): Wave2UsbTerminalPcmReceipt? = terminalReceipt

    internal fun afterCleanup(action: () -> Unit) {
        if (terminalReceipt != null) action() else cleanupCallbacks.add(action)
    }

    /** Called only after Wave2UsbOperationalClock has accepted this live receipt. */
    internal fun recordValidatedClock(receipt: Wave2UsbHostClockReceipt) {
        if (revoked || receipt.completedBytes < lastCompletedBytes || receipt.submittedBytes < lastSubmittedBytes ||
            receipt.completedBytes > receipt.submittedBytes || receipt.submittedBytes > acceptedBytesTotal ||
            receipt.completedBytes % frameBytes != 0L || receipt.submittedBytes % frameBytes != 0L) return
        lastCompletedBytes = receipt.completedBytes
        lastSubmittedBytes = receipt.submittedBytes
    }

    // The bridge is playback-thread confined. A callback may synchronously call
    // close/flush or another bridge method. Revoke immediately, but never tear
    // down a native port while its outer operation still owns the call stack.
    private inline fun <T> io(failure: T, body: () -> T): T {
        if (revoked) return failure
        if (ioActive) { revoke(); return failure }
        ioActive = true
        return try { body() } catch (_: Exception) { revoke(); failure }
        finally { ioActive = false; if (revoked) finishCleanup() }
    }
    private fun liveInsideIo(): Boolean {
        if (revoked) return false
        val live = runCatching { port.prepared(deviceKey, queueEpoch) }.getOrDefault(false)
        if (!live || revoked) { revoke(); return false }
        return true
    }

    /** Monotonic completed OUT bytes; never substitute accepted URBs for completion. */
    fun completedFrames(): Long? = io<Long?>(null) {
        if (!liveInsideIo()) return@io null
        val completed = port.completedPcmBytes() ?: return@io null
        if (!liveInsideIo() || completed < lastCompletedBytes ||
            completed > acceptedBytesTotal || completed % frameBytes != 0L) {
            revoke(); return@io null
        }
        lastCompletedBytes = completed
        lastSubmittedBytes = maxOf(lastSubmittedBytes, completed)
        completed / frameBytes
    }

    /** Read through the same live port; byte-to-frame conversion belongs to the clock. */
    fun clockReceipt(): Wave2UsbHostClockReceipt? = io<Wave2UsbHostClockReceipt?>(null) {
        if (!liveInsideIo()) return@io null
        val receipt = runCatching { port.clockReceipt() }.getOrNull()
        if (receipt == null || !liveInsideIo()) { revoke(); return@io null }
        receipt
    }

    fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Write =
        io(Write(Status.REVOKED, 0)) {
        fun no() = Write(Status.REVOKED, 0)
        if (revoked || draining) return@io no()
        if (!liveInsideIo()) return@io no()
        // Media3 1.9 AudioOutput contract: read-only direct native-order PCM frames;
        // a partial write MUST be retried on the same buffer and timestamp.
        if (!buffer.isDirect || buffer.order() != ByteOrder.nativeOrder() ||
            encodedAccessUnitCount != 1 || presentationTimeUs < 0L ||
            buffer.position() < 0 || buffer.remaining() < 0 ||
            buffer.position() % frameBytes != 0 ||
            buffer.remaining() % frameBytes != 0) {
            revoke(); return@io no()
        }
        val existing = activeBuffer
        if (existing == null) {
            activeBuffer = buffer
            expectedPosition = buffer.position()
            expectedLimit = buffer.limit()
            expectedTimeUs = presentationTimeUs
            expectedAccessUnits = encodedAccessUnitCount
        } else if (existing !== buffer || expectedPosition != buffer.position() ||
            expectedLimit != buffer.limit() || expectedTimeUs != presentationTimeUs ||
            expectedAccessUnits != encodedAccessUnitCount) {
            revoke(); return@io no()
        }
        if (!buffer.hasRemaining()) {
            clearPending()
            return@io Write(Status.COMPLETE, 0)
        }
        val maxBytes = (packetScratch.size / frameBytes) * frameBytes
        val count = minOf(maxBytes, buffer.remaining())
        if (count <= 0) { revoke(); return@io no() }
        // Duplicate does not move the caller's position. Never pin a Media3 buffer
        // across a native syscall or allocate an unbounded USB payload.
        val duplicate = buffer.duplicate()
        duplicate.get(packetScratch, 0, count)
        if (!Wave2UsbPcmDirectGate.validPadding(format.encoding,packetScratch,0,count)) {
            revoke(); return@io no()
        }
        // Mark uncertainty BEFORE any external callback can revoke this operation.
        uncertainWrite = true
        uncertainWriteBytes = count
        val accepted = try {
            port.submitExact(packetScratch, count, deviceKey, queueEpoch, format)
        } catch (_: Exception) { uncertainWrite = true; revoke(); return@io no() }
        if (!accepted.accepted) {
            if (!liveInsideIo() || accepted.bytesConsumed != 0 || accepted.packetNumber != null) { revoke(); return@io no() }
            uncertainWrite = false
            uncertainWriteBytes = 0
            return@io Write(Status.BACKPRESSURE, 0)
        }
        val used = accepted.bytesConsumed
        if (!liveInsideIo() || buffer.position() != expectedPosition || buffer.limit() != expectedLimit ||
            used <= 0 || used > count ||
            used % frameBytes != 0 || acceptedBytesTotal > Long.MAX_VALUE - used) {
            uncertainWrite = true; revoke(); return@io no()
        }
        // Position advances only for bytes accepted into the bounded host port.
        // USB transfer completion is separate; no input is skipped on backpressure.
        buffer.position(buffer.position() + used)
        expectedPosition = buffer.position()
        acceptedBytesTotal += used.toLong()
        uncertainWrite = false
        uncertainWriteBytes = 0
        if (!buffer.hasRemaining()) {
            clearPending()
            Write(Status.COMPLETE, used)
        } else Write(Status.PARTIAL, used)
    }

    /** A proven source boundary may seal the last partial USB interval before
     * Media3 signals EOS. This alone is NOT a natural-end receipt. */
    internal fun sealCompleteInput(): Boolean = sealInput(false)

    fun beginDrain(exactExpectedFrames: Long? = null, exactProof: (() -> Boolean)? = null): Boolean =
        sealInput(true, exactExpectedFrames, exactProof)

    private fun sealInput(media3End: Boolean, exactExpectedFrames: Long? = null,
        exactProof: (() -> Boolean)? = null): Boolean = io(false) {
        fun exactValid() = if (exactExpectedFrames == null) exactProof == null else
            media3End && exactExpectedFrames > 0L && acceptedFramesByHost == exactExpectedFrames &&
                exactProof?.invoke() == true && !revoked
        if (activeBuffer != null || !liveInsideIo() || !exactValid()) { revoke(); return@io false }
        if (!draining) {
            draining = true
            if (!port.beginDrain() || !liveInsideIo()) { revoke(); return@io false }
        }
        // Authority may change synchronously while the port seals the input.
        if (!exactValid() || !liveInsideIo()) { revoke(); return@io false }
        if (media3End) {
            if (drainAccepted && exactDrainedFrames != exactExpectedFrames) { revoke(); return@io false }
            drainAccepted = true
            exactDrainedFrames = exactExpectedFrames
        }
        true
    }

    fun hasLiveAuthority(): Boolean = io(false) { liveInsideIo() }

    val isClosureConfirmed: Boolean get() = revoked && terminalReceipt?.portCleanupConfirmed == true

    /** A seek/flush invalidates all pending USB packets, not merely Java state. */
    fun flush() = revoke()

    fun close() = revoke()

    private fun clearPending() {
        activeBuffer = null
        expectedPosition = 0
        expectedLimit = 0
        expectedTimeUs = 0L
        expectedAccessUnits = 0
    }

    private fun revoke() {
        if (revoked) return
        revoked = true
        clearPending()
        if (!ioActive) finishCleanup()
    }

    private fun finishCleanup() {
        if (cleanupStarted) return
        cleanupStarted = true
        closeFailed = runCatching { port.close() }.isFailure
        // Never pump/harvest after revocation. The port's immutable submission
        // ledger can strengthen the last validated clock without a new USB read.
        // During an unacknowledged write, the port may include new frames outside
        // acceptedBytesTotal. Do not merge it into the acknowledged ledger then.
        if (!closeFailed && !uncertainWrite) {
            runCatching { port.submittedBytesAtClose() }.getOrNull()?.takeIf {
                it in lastSubmittedBytes..acceptedBytesTotal && it % frameBytes == 0L
            }?.let { lastSubmittedBytes = it }
        }
        // Only demonstrably staged bytes are discarded; completion is still a lower bound.
        val staged = if (closeFailed || uncertainWrite) 0L else
            runCatching { port.discardedStagingBytes() }.getOrNull()?.takeIf {
                it >= 0L && it % frameBytes == 0L && it <= acceptedBytesTotal - lastSubmittedBytes
            } ?: 0L
        terminalReceipt = Wave2UsbTerminalPcmReceipt(acceptedBytesTotal / frameBytes,
            lastSubmittedBytes / frameBytes, lastCompletedBytes / frameBytes, staged / frameBytes,
            (acceptedBytesTotal - lastCompletedBytes - staged) / frameBytes, uncertainWrite,
            !closeFailed && runCatching { port.cleanupConfirmed() }.getOrDefault(false),
            if (uncertainWrite) uncertainWriteBytes.toLong() / frameBytes else 0L,
            if (closeFailed) null else runCatching { port.nativeTerminalReceipt() }.getOrNull(), drainAccepted, exactDrainedFrames)
        val callbacks = cleanupCallbacks.toList()
        cleanupCallbacks.clear()
        callbacks.forEach { runCatching(it) }
    }
}
