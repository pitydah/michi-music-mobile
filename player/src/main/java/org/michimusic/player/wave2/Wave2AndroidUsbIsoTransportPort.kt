package org.michimusic.player.wave2

/** USB_SPEED_* values returned by Linux USBDEVFS_GET_SPEED, not speed guessed from descriptors. */
object Wave2UsbFsTiming {
    fun serviceIntervalMicros(speed: Int, bInterval: Int): Int? {
        if (bInterval !in 1..16) return null
        // Full-speed ISO is 1 ms/frame; high/super-speed ISO is 125 us/microframe.
        val quantum = when (speed) {
            2 -> 1_000L
            3, 5, 6 -> 125L
            else -> return null // low, unknown or wireless speeds are not supported
        }
        val value = quantum shl (bInterval - 1)
        return value.toInt().takeIf { value in 125L..16_000L }
    }
}

/** JNI boundary is injected to allow deterministic offline tests without loading Android JNI. */
interface Wave2UsbFsNativePort {
    val libraryLoaded: Boolean
    val supportsBatch: Boolean get() = false
    val supportsFixedRate: Boolean get() = false
    val supportsImplicitFeedback: Boolean get() = false
    fun armImplicit(handle: Long, spec: Wave2UsbImplicitCadenceSpec, packets: Int, outFrameBytes: Int): Boolean = false
    fun implicitPreview(handle: Long, limit: Int): IntArray? = null
    fun sealImplicitInput(handle: Long): Boolean = false
    fun configureFixedRate(handle: Long, rate: Int, interval: Int, frameBytes: Int): Boolean = false
    fun observedSpeed(authorizedFd: Int): Int
    fun open(authorizedFd: Int, endpointOut: Int, maxPayloadBytes: Int, interfaceNumber: Int): Long
    fun submit(handle: Long, pcm: ByteArray, offset: Int, count: Int): Boolean
    /** 1 accepted; 0 ring full; -1 invalid or fatal USBFS error. */
    fun submitStatus(handle: Long, pcm: ByteArray, offset: Int, count: Int): Int =
        if (submit(handle, pcm, offset, count)) 1 else -1
    fun submitBatchStatus(handle: Long, pcm: ByteArray, offset: Int, lengths: IntArray, terminal: Boolean): Int =
        if (lengths.size == 1) submitStatus(handle, pcm, offset, lengths[0]) else -1
    fun close(handle: Long)
    fun closeConfirmed(handle: Long): Boolean { close(handle); return false }
    val supportsTerminalReceipt: Boolean get() = false
    /** Closes the exact handle once, including when receipt allocation fails. */
    fun closeReceipt(handle: Long): LongArray? = null
    fun armFeedback(handle: Long, endpointIn: Int, wordBytes: Int): Boolean = false
    fun feedbackSnapshot(handle: Long): Long = 0L
    fun feedbackObservation(handle: Long): LongArray? = null
    fun configureFrameBytes(handle: Long, bytes: Int): Boolean = true
    fun sealInput(handle: Long): Boolean = true
    /** Host-reaped OUT bytes, not audible DAC samples. Negative means invalid. */
    fun completedPcmBytes(handle: Long): Long = -1L
    fun clockSnapshot(handle: Long): LongArray? = null
    fun fault(handle: Long): IntArray? = null
}

/** The native library is compiled, but never auto-started by Compose or Media3. */
object Wave2UsbFsNative : Wave2UsbFsNativePort {
    override val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("michi_wave2_usbfs")
        nativeCleanupAbiVersion() == 8
    }.getOrDefault(false)

    override val supportsBatch: Boolean get() = libraryLoaded
    override val supportsFixedRate: Boolean get() = libraryLoaded
    override val supportsImplicitFeedback: Boolean get() = libraryLoaded
    private external fun nativeArmImplicit(handle: Long, interfaceIn: Int, endpointIn: Int, maxPacketIn: Int,
        packets: Int, inFrameBytes: Int, outFrameBytes: Int, rate: Int, interval: Int): Boolean
    private external fun nativeImplicitPreview(handle: Long, limit: Int): IntArray?
    private external fun nativeSealImplicitInput(handle: Long): Boolean
    override fun sealImplicitInput(handle: Long): Boolean =
        libraryLoaded && handle != 0L && nativeSealImplicitInput(handle)
    override fun armImplicit(handle: Long, spec: Wave2UsbImplicitCadenceSpec, packets: Int, outFrameBytes: Int): Boolean =
        libraryLoaded && handle != 0L && nativeArmImplicit(handle, spec.interfaceIn, spec.endpointIn,
            spec.maxPacketIn, packets, spec.inFrameBytes, outFrameBytes, spec.rate, spec.intervalMicros)
    override fun implicitPreview(handle: Long, limit: Int): IntArray? =
        if (libraryLoaded && handle != 0L) nativeImplicitPreview(handle, limit) else null
    private external fun nativeConfigureFixedRate(handle: Long, rate: Int, interval: Int, frameBytes: Int): Boolean
    override fun configureFixedRate(handle: Long, rate: Int, interval: Int, frameBytes: Int): Boolean =
        libraryLoaded && handle != 0L && nativeConfigureFixedRate(handle, rate, interval, frameBytes)
    private external fun nativeSubmitBatchStatus(handle: Long, pcm: ByteArray, offset: Int, lengths: IntArray, terminal: Boolean): Int
    override fun submitBatchStatus(handle: Long, pcm: ByteArray, offset: Int, lengths: IntArray, terminal: Boolean): Int =
        if (libraryLoaded && handle != 0L) nativeSubmitBatchStatus(handle, pcm, offset, lengths, terminal) else -1
    private external fun nativeFeedbackObservation(handle: Long): LongArray?
    private external fun nativeConfigureFrameBytes(handle: Long, bytes: Int): Boolean
    private external fun nativeSealInput(handle: Long): Boolean
    override fun feedbackObservation(handle: Long): LongArray? =
        if (libraryLoaded && handle != 0L) nativeFeedbackObservation(handle) else null
    override fun configureFrameBytes(handle: Long, bytes: Int): Boolean =
        libraryLoaded && handle != 0L && nativeConfigureFrameBytes(handle, bytes)
    override fun sealInput(handle: Long): Boolean =
        libraryLoaded && handle != 0L && nativeSealInput(handle)
    private external fun nativeCleanupAbiVersion(): Int
    private external fun nativeSpeed(fd: Int): Int
    private external fun nativeOpenV2(fd: Int, endpointOut: Int, maxPayloadBytes: Int, interfaceNumber: Int): Long
    private external fun nativeSubmit(handle: Long, pcm: ByteArray, offset: Int, count: Int): Boolean
    private external fun nativeSubmitStatus(handle: Long, pcm: ByteArray, offset: Int, count: Int): Int
    private external fun nativeCloseV2(handle: Long): Boolean
    private external fun nativeCloseReceipt(handle: Long): LongArray?
    override val supportsTerminalReceipt: Boolean get() = libraryLoaded
    override fun closeReceipt(handle: Long): LongArray? =
        if (libraryLoaded && handle != 0L) nativeCloseReceipt(handle) else null
    private external fun nativeArmFeedback(handle: Long, endpointIn: Int, wordBytes: Int): Boolean
    private external fun nativeFeedbackSnapshot(handle: Long): Long
    private external fun nativeCompletedPcmBytes(handle: Long): Long
    private external fun nativeFault(handle: Long): IntArray?
    private external fun nativeClockSnapshot(handle: Long): LongArray?

    override fun observedSpeed(authorizedFd: Int): Int =
        if (libraryLoaded) nativeSpeed(authorizedFd) else 0
    override fun open(authorizedFd: Int, endpointOut: Int, maxPayloadBytes: Int, interfaceNumber: Int): Long =
        if (libraryLoaded) nativeOpenV2(authorizedFd, endpointOut, maxPayloadBytes, interfaceNumber) else 0L
    override fun submit(handle: Long, pcm: ByteArray, offset: Int, count: Int): Boolean =
        libraryLoaded && handle != 0L && nativeSubmit(handle, pcm, offset, count)
    override fun submitStatus(handle: Long, pcm: ByteArray, offset: Int, count: Int): Int =
        if (libraryLoaded && handle != 0L) nativeSubmitStatus(handle, pcm, offset, count) else -1
    override fun close(handle: Long) {
        if (libraryLoaded && handle != 0L) nativeCloseV2(handle)
    }
    override fun closeConfirmed(handle: Long): Boolean =
        libraryLoaded && handle != 0L && nativeCloseV2(handle)
    override fun armFeedback(handle: Long, endpointIn: Int, wordBytes: Int): Boolean =
        libraryLoaded && handle != 0L && nativeArmFeedback(handle, endpointIn, wordBytes)
    override fun feedbackSnapshot(handle: Long): Long =
        if (libraryLoaded && handle != 0L) nativeFeedbackSnapshot(handle) else 0L
    override fun fault(handle: Long): IntArray? =
        if (libraryLoaded && handle != 0L) nativeFault(handle) else null
    override fun clockSnapshot(handle: Long): LongArray? =
        if (libraryLoaded && handle != 0L) nativeClockSnapshot(handle) else null
    override fun completedPcmBytes(handle: Long): Long =
        if (libraryLoaded && handle != 0L) nativeCompletedPcmBytes(handle) else -1L
}

/**
 * Candidate USBFS isochronous OUT port. Construction alone claims nothing.
 * Only usable by an explicitly wired future PCM sink on the single playback thread.
 * Explicit feedback IN is owned by the same USBFS ring as PCM OUT, but no
 * Media3 sink is wired and no acoustic/bit-perfect output evidence exists.
 */
class Wave2AndroidUsbIsoTransportPort(
    private val host: Wave2UsbExclusiveHostPort,
    private val native: Wave2UsbFsNativePort = Wave2UsbFsNative,
) : Wave2UsbIsoTransportPort {
    private var nativeHandle = 0L
    private var currentKey: String? = null
    private var currentGeneration: Long? = null
    private var currentFd = -1
    private var currentInterface = -1
    private var currentSpeed = 0
    private var batchLimit = 1
    private var currentMaxPayload = 0
    private var currentFrameBytes = 0
    private var currentRate = 0
    private var currentInterval = 0
    private var fixedArmed = false
    private var implicitArmed: Wave2UsbImplicitCadenceSpec? = null
    override val supportsFixedRateScheduling: Boolean get() = native.supportsFixedRate
    override val packetsPerUrb: Int get() = batchLimit
    private var feedbackArmed = false
    private var terminalFault: String? = null
    private var terminalLedger: Wave2UsbNativeTerminalReceipt? = null
    @Synchronized
    override fun terminalNativeReceipt(): Wave2UsbNativeTerminalReceipt? = terminalLedger

    @Synchronized
    override fun terminalFaultDetail(): String? = terminalFault

    private fun captureFault() {
        if (terminalFault != null || nativeHandle == 0L) return
        val report = runCatching { native.fault(nativeHandle) }.getOrNull() ?: return
        if (report.size != 5 || report[0] !in 1..7) return
        terminalFault = "USBFS terminal kind=${report[0]} urb=${report[1]} errors=${report[2]} packet=${report[3]} actual=${report[4]}"
    }

    private fun stillAuthorized(key: String): Boolean =
        host.hasPermission(key) && host.attached(key) &&
            host.claimGeneration() == currentGeneration &&
            host.authorizedFileDescriptor() == currentFd &&
            host.claimedStreamingInterfaceNumber() == currentInterface &&
            (implicitArmed == null || host.claimedImplicitCadence() == implicitArmed)

    override val nativeIsoAvailable: Boolean get() = native.libraryLoaded
    override val supportsExplicitFeedback: Boolean get() = native.libraryLoaded
    override val supportsImplicitFeedback: Boolean get() = native.libraryLoaded && native.supportsImplicitFeedback

    @Synchronized
    override fun observedServiceIntervalMicros(
        interfaceNumber: Int, alternate: Int, endpointAddress: Int, intervalExponent: Int,
    ): Int? = synchronized(host) {
        if (!native.libraryLoaded || nativeHandle != 0L || endpointAddress !in 1..15 ||
            interfaceNumber !in 0..255 || host.claimedStreamingInterfaceNumber() != interfaceNumber || alternate <= 0) return null
        val fd = host.authorizedFileDescriptor() ?: return null
        return runCatching {
            Wave2UsbFsTiming.serviceIntervalMicros(native.observedSpeed(fd), intervalExponent)
        }.getOrNull()
    }

    @Synchronized
    override fun begin(deviceKey: String, endpointAddress: Int, maxPayload: Int,
        intervalMicros: Int, sampleRateHz: Int, channels: Int, subslotBytes: Int): Boolean {
        if (!native.libraryLoaded || nativeHandle != 0L || deviceKey.isBlank() ||
            !host.hasPermission(deviceKey) || !host.attached(deviceKey) ||
            endpointAddress !in 1..15 || maxPayload !in 1..3072 ||
            intervalMicros !in 125..16000 || intervalMicros % 125 != 0 ||
            sampleRateHz !in 8000..384000 || channels !in 1..8 || subslotBytes !in 2..4) return false
        terminalLedger = null
        val generation = host.claimGeneration()
        val fd = host.authorizedFileDescriptor() ?: return false
        val interfaceNumber = host.claimedStreamingInterfaceNumber()?.takeIf { it in 0..255 } ?: return false
        if (!host.beginNativeClaim(generation)) return false
        if (host.claimGeneration() != generation || host.authorizedFileDescriptor() != fd ||
            host.claimedStreamingInterfaceNumber() != interfaceNumber) {
            host.endNativeClaim(generation, null); return false
        }
        val speed = runCatching { native.observedSpeed(fd) }.getOrDefault(0)
        if (speed !in listOf(2,3,5,6)) { host.endNativeClaim(generation, null); return false }
        val handle = try { native.open(fd, endpointAddress, maxPayload, interfaceNumber) }
        catch (_: Throwable) { host.endNativeClaim(generation, false); return false }
        if (handle == 0L) { host.endNativeClaim(generation, null); return false }
        if (!runCatching { native.configureFrameBytes(handle, channels * subslotBytes) }.getOrDefault(false)) {
            val cleaned = runCatching { native.closeConfirmed(handle) }.getOrDefault(false)
            host.endNativeClaim(generation, cleaned)
            return false
        }
        if (!host.attached(deviceKey) || !host.hasPermission(deviceKey) ||
            host.claimGeneration() != generation || host.authorizedFileDescriptor() != fd || host.claimedStreamingInterfaceNumber() != interfaceNumber) {
            val cleaned = runCatching { native.closeConfirmed(handle) }.getOrDefault(false)
            host.endNativeClaim(generation, cleaned)
            return false
        }
        terminalFault = null
        nativeHandle = handle
        currentKey = deviceKey
        currentGeneration = generation
        currentFd = fd
        currentInterface = interfaceNumber
        currentSpeed = speed
        batchLimit = if (native.supportsBatch && speed in listOf(3,5,6)) (1000 / intervalMicros).coerceIn(1, 8) else 1
        currentMaxPayload = maxPayload
        currentFrameBytes = channels * subslotBytes
        currentRate = sampleRateHz
        currentInterval = intervalMicros
        fixedArmed = false
        implicitArmed = null
        feedbackArmed = false
        return true
    }

    @Synchronized
    override fun observedUsbSpeed(): Int = currentSpeed.takeIf { nativeHandle != 0L } ?: 0

    @Synchronized
    override fun configureExplicitFeedback(endpointIn: Int, wordBytes: Int): Boolean {
        val key = currentKey ?: return false
        val expected = if (currentSpeed == 2) 3 else if (currentSpeed in listOf(3,5,6)) 4 else 0
        if (nativeHandle == 0L || feedbackArmed || fixedArmed || implicitArmed != null || endpointIn !in 0x81..0x8f ||
            wordBytes != expected || !stillAuthorized(key)) return false
        val enabled = runCatching { native.armFeedback(nativeHandle, endpointIn, wordBytes) }
            .getOrDefault(false)
        if (!enabled || !stillAuthorized(key)) { stop(); return false }
        feedbackArmed = true
        return true
    }

    @Synchronized
    override fun configureFixedRateScheduling(): Boolean {
        val key = currentKey ?: return false
        if (!native.supportsFixedRate || nativeHandle == 0L || feedbackArmed || fixedArmed || implicitArmed != null || !stillAuthorized(key)) return false
        val ok = runCatching { native.configureFixedRate(nativeHandle, currentRate, currentInterval, currentFrameBytes) }.getOrDefault(false)
        if (!ok || !stillAuthorized(key)) { stop(); return false }
        fixedArmed = true
        return true
    }

    @Synchronized
    override fun configureImplicitFeedback(spec: Wave2UsbImplicitCadenceSpec): Boolean {
        val key = currentKey ?: return false
        // Host must revalidate the exact pair on its already claimed handle.
        if (!supportsImplicitFeedback || nativeHandle == 0L || feedbackArmed || fixedArmed || implicitArmed != null ||
            !stillAuthorized(key) || host.claimedImplicitCadence() != spec || spec.interfaceIn !in 0..255 ||
            spec.interfaceIn == currentInterface || spec.endpointIn !in 0x81..0x8f || spec.maxPacketIn !in 1..3072 ||
            (currentSpeed == 2 && spec.maxPacketIn > 1023) || spec.inFrameBytes !in 2..32 || spec.rate != currentRate || spec.intervalMicros != currentInterval) return false
        val ok = runCatching { native.armImplicit(nativeHandle, spec, batchLimit, currentFrameBytes) }.getOrDefault(false)
        if (!ok || !stillAuthorized(key) || host.claimedImplicitCadence() != spec) { captureFault(); stop(); return false }
        implicitArmed = spec
        return true
    }

    @Synchronized
    override fun previewImplicitCadence(): IntArray? {
        val key = currentKey ?: return null
        if (implicitArmed == null) return null
        if (!stillAuthorized(key)) { stop(); return null }
        val lengths = runCatching { native.implicitPreview(nativeHandle, batchLimit) }.getOrNull()
        if (lengths == null || lengths.size > batchLimit || lengths.any {
                it !in 1..currentMaxPayload || it % currentFrameBytes != 0
            } || !stillAuthorized(key)) { captureFault(); stop(); return null }
        return lengths
    }

    @Synchronized
    override fun sealImplicitInput(): Boolean {
        val key = currentKey ?: return false
        if (implicitArmed == null || !stillAuthorized(key)) { stop(); return false }
        val ok = runCatching { native.sealImplicitInput(nativeHandle) }.getOrDefault(false)
        if (!ok || !stillAuthorized(key)) { captureFault(); stop(); return false }
        return true
    }

    @Synchronized
    override fun latestFeedbackWord(): Long? {
        val key = currentKey ?: return null
        if (!feedbackArmed || !stillAuthorized(key)) {
            if (feedbackArmed) stop()
            return null
        }
        val word = runCatching { native.feedbackSnapshot(nativeHandle) }.getOrNull()
        if (word == null || !stillAuthorized(key)) { stop(); return null }
        if (word == 0L) {
            captureFault()
            if (terminalFault != null) stop()
        }
        return word.takeIf { it != 0L }
    }

    @Synchronized
    override fun latestFeedbackObservation(nowNanos: () -> Long): Pair<Long, Long>? {
        fun invalid(detail: String): Pair<Long, Long>? {
            captureFault()
            if (terminalFault == null) terminalFault = detail
            stop()
            return null
        }
        val key = currentKey ?: return invalid("USB explicit feedback claim missing")
        if (!feedbackArmed || !stillAuthorized(key)) return invalid("USB explicit feedback authority revoked")
        val obs = runCatching { native.feedbackObservation(nativeHandle) }
            .getOrElse { return invalid("USB explicit feedback receipt unavailable") }
        if (!stillAuthorized(key)) return invalid("USB explicit feedback authority changed")
        if (obs == null) {
            captureFault()
            if (terminalFault != null) stop()
            return null
        }
        if (obs.size != 2 || obs[0] == 0L || obs[1] <= 0L || obs[1] > nowNanos())
            return invalid("USB explicit feedback receipt malformed or future-dated")
        return obs[0] to obs[1]
    }

    @Synchronized
    override fun sealInput(): Boolean {
        val key = currentKey ?: return false
        if (!stillAuthorized(key)) { stop(); return false }
        val ok = runCatching { native.sealInput(nativeHandle) }.getOrDefault(false)
        if (!ok || !stillAuthorized(key)) { captureFault(); stop(); return false }
        return true
    }

    @Synchronized
    override fun submit(pcmBytes: ByteArray, offset: Int, count: Int): Boolean =
        submitWithResult(pcmBytes, offset, count) == Wave2UsbIsoSubmitResult.ACCEPTED

    @Synchronized
    override fun submitWithResult(
        pcmBytes: ByteArray, offset: Int, count: Int,
    ): Wave2UsbIsoSubmitResult {
        val key = currentKey
        if (nativeHandle == 0L || key == null ||
            !stillAuthorized(key) ||
            offset < 0 || count <= 0 || offset > pcmBytes.size || count > pcmBytes.size - offset ||
            currentFrameBytes <= 0 || count > currentMaxPayload || offset % currentFrameBytes != 0 || count % currentFrameBytes != 0) {
            stop()
            return Wave2UsbIsoSubmitResult.FATAL
        }
        val status = runCatching { native.submitStatus(nativeHandle, pcmBytes, offset, count) }
            .getOrDefault(-1)
        if (!stillAuthorized(key)) {
            stop()
            return Wave2UsbIsoSubmitResult.FATAL
        }
        return when (status) {
            1 -> Wave2UsbIsoSubmitResult.ACCEPTED
            0 -> Wave2UsbIsoSubmitResult.BACKPRESSURE // Preserve owned ring and PCM clock.
            else -> { captureFault(); stop(); Wave2UsbIsoSubmitResult.FATAL }
        }
    }

    @Synchronized
    override fun submitBatchWithResult(pcm: ByteArray, offset: Int, lengths: IntArray, terminal: Boolean): Wave2UsbIsoSubmitResult {
        if (lengths.size == 1 && !terminal && !fixedArmed && implicitArmed == null) return submitWithResult(pcm, offset, lengths[0])
        val key = currentKey
        if (nativeHandle == 0L || key == null || !stillAuthorized(key) ||
            lengths.size !in 1..batchLimit || currentFrameBytes <= 0 ||
            lengths.any { it !in 1..currentMaxPayload || it % currentFrameBytes != 0 } ||
            offset < 0 || offset > pcm.size || offset % currentFrameBytes != 0 || lengths.sum() > pcm.size - offset) {
            stop(); return Wave2UsbIsoSubmitResult.FATAL
        }
        val status = runCatching { native.submitBatchStatus(nativeHandle, pcm, offset, lengths, terminal) }.getOrDefault(-1)
        if (!stillAuthorized(key)) { stop(); return Wave2UsbIsoSubmitResult.FATAL }
        return when (status) {
            1 -> Wave2UsbIsoSubmitResult.ACCEPTED
            0 -> Wave2UsbIsoSubmitResult.BACKPRESSURE
            else -> { captureFault(); stop(); Wave2UsbIsoSubmitResult.FATAL }
        }
    }

    @Synchronized
    override fun completedPcmBytes(): Long {
        val key = currentKey ?: return -1L
        if (nativeHandle == 0L || !stillAuthorized(key)) {
            stop()
            return -1L
        }
        val completed = runCatching { native.completedPcmBytes(nativeHandle) }.getOrDefault(-1L)
        if (completed < 0 || !stillAuthorized(key)) {
            if (completed < 0) captureFault()
            stop()
            return -1L
        }
        return completed
    }

    @Synchronized
    override fun clockReceipt(): Wave2UsbHostClockReceipt? {
        val key = currentKey ?: return null
        if (nativeHandle == 0L || !stillAuthorized(key)) { stop(); return null }
        val a = runCatching { native.clockSnapshot(nativeHandle) }.getOrNull()
        if (a == null || a.size != 5 || a[3] !in 0L..16L || !stillAuthorized(key)) {
            captureFault(); stop(); return null
        }
        return Wave2UsbHostClockReceipt(a[0], a[1], a[2], a[3].toInt(), a[4])
    }

    @Synchronized
    override fun stop() {
        val oldHandle = nativeHandle
        val oldGeneration = currentGeneration
        val oldFrameBytes = currentFrameBytes
        currentGeneration = null
        nativeHandle = 0L
        currentKey = null
        currentFd = -1
        currentInterface = -1
        currentSpeed = 0
        batchLimit = 1
        currentMaxPayload = 0
        currentFrameBytes = 0
        currentRate = 0
        currentInterval = 0
        fixedArmed = false
        implicitArmed = null
        feedbackArmed = false
        if (oldHandle != 0L) {
            val cleaned = if (native.supportsTerminalReceipt) {
                // Never retry close: the JNI handle is consumed even on null/OOM.
                terminalLedger = Wave2UsbNativeTerminalReceipt.parse(
                    runCatching { native.closeReceipt(oldHandle) }.getOrNull(), oldFrameBytes)
                terminalLedger?.cleanupConfirmed == true
            } else runCatching { native.closeConfirmed(oldHandle) }.getOrDefault(false)
            host.endNativeClaim(oldGeneration, cleaned)
        }
    }
}
