package org.michimusic.player.wave2

/**
 * Deterministic descriptor fixtures and host/transport doubles for the USB criterion
 * tests. They model only what the parsers can observe: declared bytes and explicit
 * port receipts. No fixture claims a DAC, an audible sink or a physical playout.
 */
internal object Wave2UsbDescriptors {
    private fun le16(v: Int) = byteArrayOf((v and 0xff).toByte(), ((v ushr 8) and 0xff).toByte())
    private fun le32(v: Int) = byteArrayOf(
        (v and 0xff).toByte(), ((v ushr 8) and 0xff).toByte(),
        ((v ushr 16) and 0xff).toByte(), ((v ushr 24) and 0xff).toByte(),
    )
    private fun le24(v: Int) = byteArrayOf(
        (v and 0xff).toByte(), ((v ushr 8) and 0xff).toByte(), ((v ushr 16) and 0xff).toByte(),
    )

    /**
     * One UAC2 configuration: AC interface 0 with clock 5, USB input terminal 1,
     * feature unit 2 and physical speaker output 3; AS interface 1 alternate 1 with a
     * type-I 24-bit PCM OUT endpoint (async, explicit feedback 0x81).
     */
    fun uac2(
        clockControls: Int = 3,
        featureMasterControls: Int = 0x0f,
        packetBytes: Int = 288,
        interval: Int = 1,
        includeFeedback: Boolean = true,
        includeFeature: Boolean = true,
        formatType: Int = 1,
        outAttributes: Int = 0x05,
        subslot: Int = 3,
        bits: Int = 24,
        implicitFeedback: Boolean = false,
        extraConfigurations: Boolean = false,
    ): ByteArray {
        val bytes = ArrayList<Byte>(256)
        fun add(vararg v: Int) = v.forEach { bytes.add(it.toByte()) }
        fun add(b: ByteArray) = b.forEach { bytes.add(it) }

        val body = ArrayList<Byte>(200)
        fun bodyAdd(vararg v: Int) = v.forEach { body.add(it.toByte()) }
        fun bodyBytes(b: ByteArray) = b.forEach { body.add(it) }

        // AC interface
        bodyAdd(9, 4, 0, 0, 0, 1, 1, 0x20, 0)
        // AC header (bcdADC = 0x0200)
        bodyAdd(9, 0x24, 1, 0x00, 0x02, 0x08, 0, 0, 0)
        // INPUT_TERMINAL id 1, type 0x0101 (USB streaming), clock 5, 2 channels
        bodyAdd(17, 0x24, 2, 1, 0x01, 0x01, 0, 5, 2, 0x03, 0, 0, 0, 0, 0, 0, 0)
        // CLOCK_SOURCE id 5
        bodyAdd(8, 0x24, 0x0a, 5, 3, clockControls, 0, 0)
        if (includeFeature) {
            // FEATURE_UNIT id 2, source 1, master + 2 channels (3 x 4-byte controls)
            bodyAdd(18, 0x24, 6, 2, 1)
            bodyBytes(le32(featureMasterControls))
            bodyBytes(le32(0x0f))
            bodyBytes(le32(0x0f))
            bodyAdd(0)
        }
        // OUTPUT_TERMINAL id 3, type 0x0301 (speaker, physical), source 2
        bodyAdd(12, 0x24, 3, 3, 0x01, 0x03, 0, 2, 0, 0, 0, 0)
        if (implicitFeedback) {
            // USB streaming OUTPUT terminal id 4 with clock 5 (non-physical).
            bodyAdd(12, 0x24, 3, 4, 0x01, 0x01, 0, 1, 5, 0, 0, 0)
        }

        // AS interface alt 1
        bodyAdd(9, 4, 1, 1, if (includeFeedback) 2 else 1, 1, 2, 0x20, 0)
        // AS_GENERAL terminal 1, format type 1, PCM bit0, 2 channels
        bodyAdd(16, 0x24, 1, 1, 0, formatType, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0)
        // FORMAT_TYPE_I
        bodyAdd(6, 0x24, 2, 1, subslot, bits)
        // ISO OUT endpoint
        bodyAdd(7, 5, 0x01, outAttributes)
        bodyBytes(le16(packetBytes))
        bodyAdd(interval)
        if (includeFeedback) {
            // Explicit feedback IN endpoint: 3-byte word at 1 ms
            bodyAdd(7, 5, 0x81, 0x11)
            bodyBytes(le16(3))
            bodyAdd(1)
        }
        if (implicitFeedback) {
            // Separate AS interface 2 alternate 1: implicit feedback DATA IN.
            bodyAdd(9, 4, 2, 1, 1, 1, 2, 0x20, 0)
            bodyAdd(16, 0x24, 1, 4, 0, formatType, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0)
            bodyAdd(6, 0x24, 2, 1, subslot, bits)
            bodyAdd(7, 5, 0x82, 0x25)
            bodyBytes(le16(32))
            bodyAdd(interval)
        }

        val config = ArrayList<Byte>(300)
        config.add(9); config.add(2)
        val total = 9 + body.size
        le16(total).forEach { config.add(it) }
        listOf(1, 1, 0, 0x80.toByte(), 50).forEach { config.add(it.toByte()) }
        config.addAll(body)
        add(config.toByteArray())
        if (extraConfigurations) {
            // A second configuration must be rejected instead of cross-linked.
            add(9, 2, 9, 0, 1, 2, 0, 0x80.toInt(), 50)
        }
        return bytes.toByteArray()
    }

    /**
     * One UAC1 configuration: AC interface 0, USB input terminal 1, feature unit 2
     * (master volume+mute, stereo volume bits), physical output 3, AS interface 1
     * alt 0/1 with type-I 24-bit PCM OUT at 48 kHz, EP sampling-frequency control and
     * async explicit feedback 0x81.
     */
    fun uac1(
        samplingControl: Boolean = true,
        syncMode: Int = 1,
        featureMaster: Int = 0x03,
        rates: List<Int> = listOf(44_100, 48_000),
        packetBytes: Int = 288,
    ): ByteArray {
        val bytes = ArrayList<Byte>(200)
        fun add(vararg v: Int) = v.forEach { bytes.add(it.toByte()) }
        fun add(b: ByteArray) = b.forEach { bytes.add(it) }

        val ac = ArrayList<Byte>(80)
        fun acAdd(vararg v: Int) = v.forEach { ac.add(it.toByte()) }
        fun acBytes(b: ByteArray) = b.forEach { ac.add(it) }

        // AC header (bcdADC 0x0100), collection {1}, total 40 bytes
        acAdd(9, 0x24, 1, 0x00, 0x01, 40, 0, 1, 1)
        // INPUT_TERMINAL id 1, type 0x0101, 2 channels
        acAdd(12, 0x24, 2, 1, 0x01, 0x01, 0, 2, 0x03, 0x00, 0, 0)
        // FEATURE_UNIT id 2, source 1, bControlSize 1, master + 2 channels
        acAdd(10, 0x24, 6, 2, 1, 1, featureMaster, 0x02, 0x02, 0)
        // OUTPUT_TERMINAL id 3, type 0x0301, source 2
        acAdd(9, 0x24, 3, 3, 0x01, 0x03, 0, 2, 0)

        val config = ArrayList<Byte>(200)
        fun cfgAdd(vararg v: Int) = v.forEach { config.add(it.toByte()) }
        fun cfgBytes(b: ByteArray) = b.forEach { config.add(it) }
        cfgAdd(9, 4, 0, 0, 0, 1, 1, 0, 0) // AC interface
        cfgBytes(ac.toByteArray())
        cfgAdd(9, 4, 1, 0, 0, 1, 2, 0, 0) // AS alt 0
        cfgAdd(9, 4, 1, 1, if (syncMode == 1) 2 else 1, 1, 2, 0, 0) // AS alt 1
        cfgAdd(7, 0x24, 1, 1, 0, 0x01, 0x00) // AS_GENERAL PCM
        cfgAdd(8 + 3 * rates.size, 0x24, 2, 1, 2, 3, 24, rates.size)
        rates.forEach { cfgBytes(le24(it)) }
        cfgAdd(9, 5, 0x01, 0x01 or (syncMode shl 2))
        cfgBytes(le16(packetBytes))
        cfgAdd(1, 0)
        cfgAdd(if (syncMode == 1) 0x81 else 0)
        if (samplingControl) {
            cfgAdd(7, 0x25, 1, 1, 0, 0, 0)
        }
        if (syncMode == 1) {
            cfgAdd(9, 5, 0x81, 0x11)
            cfgBytes(le16(3))
            cfgAdd(1, 0, 0)
        }

        val head = ArrayList<Byte>(16)
        head.add(9); head.add(2)
        le16(9 + config.size).forEach { head.add(it) }
        listOf(1, 1, 0, 0x80, 50).forEach { head.add(it.toByte()) }
        add(head.toByteArray())
        add(config.toByteArray())
        return bytes.toByteArray()
    }

    fun request(
        deviceKey: String = "usb:test",
        queueEpoch: Long = 4L,
        rate: Int = 48_000,
        channels: Int = 2,
        subslot: Int = 3,
        bits: Int = 24,
        interval: Int = 1000,
        authority: Boolean = true,
        consent: Boolean = true,
    ) = Wave2UsbExclusiveRequest(deviceKey, queueEpoch, authority, consent,
        rate, channels, subslot, bits, interval)
}

/** Records every control exchange so a readback/rollback assertion can inspect it. */
internal class FakeUsbControl(
    private val clockId: Int = 5,
    private val controlInterface: Int = 0,
    private val uac1: Boolean = false,
    var currentRate: Int = 48_000,
    var honorRateWrite: Boolean = true,
    var rangeMinimum: Int = 44_100,
    var rangeMaximum: Int = 96_000,
    var rangeStep: Int = 100,
    var rangeCount: Int = 1,
    val volumeMinimum: Int = -6144,
    val volumeMaximum: Int = 0,
    val volumeResolution: Int = 1,
    var volumeRaw: Int = -4608,
    var volumeHonorsWrite: Boolean = true,
    var volumeRangeCount: Int = 1,
    var muted: Boolean = false,
    var muteHonorsWrite: Boolean = true,
    var authorized: () -> Boolean = { true },
) : Wave2Uac2ControlPort {
    val writes = mutableListOf<Triple<Int, Int, ByteArray>>()
    val clockSets = mutableListOf<Int>()
    private val clockIndex = (clockId shl 8) or controlInterface
    private val featureIndex = (2 shl 8) or controlInterface

    private fun putLe16(buffer: ByteArray, at: Int, value: Int) {
        buffer[at] = (value and 0xff).toByte()
        buffer[at + 1] = ((value ushr 8) and 0xff).toByte()
    }
    private fun putLe32(buffer: ByteArray, at: Int, value: Int) {
        repeat(4) { buffer[at + it] = ((value ushr (8 * it)) and 0xff).toByte() }
    }

    override fun transfer(requestType: Int, request: Int, value: Int, index: Int,
                         buffer: ByteArray, timeoutMs: Int): Int {
        if (!authorized()) return -1
        if (uac1 && requestType == 0xA2 && request == 0x81 && value == 0x0100 && index in 1..15 && buffer.size == 3) {
            repeat(3) { buffer[it] = ((currentRate ushr (8 * it)) and 0xff).toByte() }
            return 3
        }
        if (uac1 && requestType == 0x22 && request == 0x01 && value == 0x0100 && index in 1..15 && buffer.size == 3) {
            val hz = (buffer[0].toInt() and 255) or ((buffer[1].toInt() and 255) shl 8) or
                ((buffer[2].toInt() and 255) shl 16)
            clockSets += hz
            if (honorRateWrite) currentRate = hz
            return 3
        }
        if (!uac1 && index == clockIndex) return clock(requestType, request, buffer)
        if (index == featureIndex) return if (uac1) featureUac1(requestType, request, value, buffer)
            else feature(requestType, request, value, buffer)
        return -1
    }

    private fun featureUac1(type: Int, request: Int, value: Int, buffer: ByteArray): Int {
        fun word(v: Int, signed: Boolean = true): Int = if (signed) v.toShort().toInt() else v
        return when (value) {
            0x0200 -> when {
                type == 0xA1 && request == 0x81 && buffer.size == 2 -> {
                    putLe16(buffer, 0, volumeRaw); 2
                }
                type == 0xA1 && request == 0x82 && buffer.size == 2 -> {
                    putLe16(buffer, 0, word(volumeMinimum)); 2
                }
                type == 0xA1 && request == 0x83 && buffer.size == 2 -> {
                    putLe16(buffer, 0, word(volumeMaximum)); 2
                }
                type == 0xA1 && request == 0x84 && buffer.size == 2 -> {
                    putLe16(buffer, 0, word(volumeResolution, false)); 2
                }
                type == 0x21 && request == 0x01 && buffer.size == 2 -> {
                    writes += Triple(type, request, buffer.copyOf())
                    if (volumeHonorsWrite) {
                        volumeRaw = ((buffer[0].toInt() and 255) or
                            ((buffer[1].toInt() and 255) shl 8)).toShort().toInt()
                    }
                    2
                }
                else -> -1
            }
            0x0100 -> when {
                type == 0xA1 && request == 0x81 && buffer.size == 1 -> {
                    buffer[0] = if (muted) 1 else 0; 1
                }
                type == 0x21 && request == 0x01 && buffer.size == 1 -> {
                    writes += Triple(type, request, buffer.copyOf())
                    if (muteHonorsWrite) muted = buffer[0].toInt() == 1
                    1
                }
                else -> -1
            }
            else -> -1
        }
    }

    private fun clock(type: Int, request: Int, buffer: ByteArray): Int {
        if (type == 0xA1 && request == 0x02) {
            if (buffer.size == 2) { putLe16(buffer, 0, rangeCount); return 2 }
            if (rangeCount !in 1..32) return -1
            val expected = 2 + 12 * rangeCount
            if (buffer.size != expected) return -1
            putLe16(buffer, 0, rangeCount)
            for (i in 0 until rangeCount) {
                val at = 2 + 12 * i
                putLe32(buffer, at, rangeMinimum)
                putLe32(buffer, at + 4, rangeMaximum)
                putLe32(buffer, at + 8, rangeStep)
            }
            return expected
        }
        if (type == 0xA1 && request == 0x01) {
            if (buffer.size != 4) return -1
            putLe32(buffer, 0, currentRate)
            return 4
        }
        if (type == 0x21 && request == 0x01) {
            if (buffer.size != 4) return -1
            val requested = (buffer[0].toInt() and 255) or ((buffer[1].toInt() and 255) shl 8) or
                ((buffer[2].toInt() and 255) shl 16) or ((buffer[3].toInt() and 255) shl 24)
            clockSets += requested
            writes += Triple(type, request, buffer.copyOf())
            if (honorRateWrite) currentRate = requested
            return 4
        }
        return -1
    }

    private fun feature(type: Int, request: Int, value: Int, buffer: ByteArray): Int {
        return when (value) {
            0x0200 -> { // volume
                if (type == 0xA1 && request == 0x02) {
                    if (buffer.size == 2) { putLe16(buffer, 0, volumeRangeCount); return 2 }
                    if (buffer.size != 8) return -1
                    if (volumeRangeCount != 1) return -1
                    putLe16(buffer, 0, 1)
                    putLe16(buffer, 2, volumeMinimum)
                    putLe16(buffer, 4, volumeMaximum)
                    putLe16(buffer, 6, volumeResolution)
                    8
                } else if (type == 0xA1 && request == 0x01) {
                    if (buffer.size != 2) return -1
                    putLe16(buffer, 0, volumeRaw)
                    2
                } else if (type == 0x21 && request == 0x01) {
                    if (buffer.size != 2) return -1
                    writes += Triple(type, request, buffer.copyOf())
                    if (volumeHonorsWrite) {
                        volumeRaw = ((buffer[0].toInt() and 255) or ((buffer[1].toInt() and 255) shl 8)).toShort().toInt()
                    }
                    2
                } else -1
            }
            0x0100 -> { // mute
                if (type == 0xA1 && request == 0x01) {
                    if (buffer.size != 1) return -1
                    buffer[0] = if (muted) 1 else 0
                    1
                } else if (type == 0x21 && request == 0x01) {
                    if (buffer.size != 1) return -1
                    writes += Triple(type, request, buffer.copyOf())
                    if (muteHonorsWrite) muted = buffer[0].toInt() == 1
                    1
                } else -1
            }
            else -> -1
        }
    }
}

/** UAC1 EP-recipient sampling-frequency control double. */
internal class FakeUac1EndpointClock(var currentRate: Int = 44_100,
                                    var honorWrite: Boolean = true) : Wave2Uac2ControlPort {
    val sets = mutableListOf<Int>()
    override fun transfer(requestType: Int, request: Int, value: Int, index: Int,
                          buffer: ByteArray, timeoutMs: Int): Int {
        if (requestType == 0xA2 && request == 0x81 && buffer.size == 3) {
            repeat(3) { buffer[it] = ((currentRate ushr (8 * it)) and 0xff).toByte() }
            return 3
        }
        if (requestType == 0x22 && request == 0x01 && buffer.size == 3) {
            val hz = (buffer[0].toInt() and 255) or ((buffer[1].toInt() and 255) shl 8) or
                ((buffer[2].toInt() and 255) shl 16)
            sets += hz
            if (honorWrite) currentRate = hz
            return 3
        }
        return -1
    }
}

internal class FakeUsbHost(
    var permission: Boolean = true,
    var attachedFlag: Boolean = true,
    var claimResult: Boolean = true,
    var generation: Long? = 7L,
    var controlPort: Wave2Uac2ControlPort? = null,
    var feedbackMatches: Boolean = true,
    var implicitCadence: Wave2UsbImplicitCadenceSpec? = null,
    var cleanupPending: Boolean = false,
    var releaseThrows: Boolean = false,
) : Wave2UsbExclusiveHostPort {
    var claims = 0
    var releases = 0
    var cleanupQueries = 0
    override fun hasPermission(deviceKey: String) = permission
    override fun attached(deviceKey: String) = attachedFlag
    override fun claim(deviceKey: String, configuration: Int, interfaceNumber: Int,
                       alternate: Int, endpointAddress: Int): Boolean {
        claims++
        return claimResult
    }
    override fun control(): Wave2Uac2ControlPort? = controlPort
    override fun claimUac1(deviceKey: String, alternate: Wave2Uac1Topology.Alternate): Boolean {
        claims++
        return claimResult
    }
    override fun claimedFeedbackEndpointMatches(endpointIn: Int, wordBytes: Int) = feedbackMatches
    override fun claimedImplicitCadence(): Wave2UsbImplicitCadenceSpec? = implicitCadence
    override fun claimGeneration(): Long? = generation
    override fun cleanupOutstanding(): Boolean { cleanupQueries++; return cleanupPending }
    override fun release() {
        releases++
        if (releaseThrows) error("release failed")
    }
}

internal class FakeUsbIso(
    var available: Boolean = true,
    var interval: Int? = 1000,
    var speed: Int = 2,
    var explicitSupported: Boolean = true,
    var fixedSupported: Boolean = true,
    var submitResult: Wave2UsbIsoSubmitResult = Wave2UsbIsoSubmitResult.ACCEPTED,
) : Wave2UsbIsoTransportPort {
    var begun = false
    var stopped = 0
    var configuredFeedback = 0
    var completed = -1L
    var receipt: Wave2UsbHostClockReceipt? = null
    var fault: String? = null
    var nativeReceipt: Wave2UsbNativeTerminalReceipt? = null
    var feedbackObservation: (() -> Pair<Long, Long>)? = null
    var submits = 0
    var stopThrows = false
    var implicitSupported = false
    var implicitConfigured = 0
    var implicitPreview: IntArray? = null
    var implicitSealed = 0
    var fixedConfigured = 0
    var lastCount = -1
    var lastBytes: ByteArray? = null
    override val nativeIsoAvailable: Boolean get() = available
    override fun observedServiceIntervalMicros(interfaceNumber: Int, alternate: Int,
                                               endpointAddress: Int, intervalExponent: Int) = interval
    override val supportsExplicitFeedback: Boolean get() = explicitSupported
    override val supportsFixedRateScheduling: Boolean get() = fixedSupported
    override fun configureFixedRateScheduling() = fixedSupported.also { if (it) fixedConfigured++ }
    override fun begin(deviceKey: String, endpointAddress: Int, maxPayload: Int,
                       intervalMicros: Int, sampleRateHz: Int, channels: Int, subslotBytes: Int): Boolean {
        begun = true
        return true
    }
    override fun submit(pcmBytes: ByteArray, offset: Int, count: Int): Boolean { submits++; return true }
    override fun submitWithResult(pcmBytes: ByteArray, offset: Int, count: Int): Wave2UsbIsoSubmitResult {
        submits++
        lastCount = count
        lastBytes = pcmBytes.copyOfRange(offset, offset + count)
        return submitResult
    }
    override fun configureExplicitFeedback(endpointIn: Int, wordBytes: Int): Boolean {
        configuredFeedback++
        return true
    }
    override fun latestFeedbackObservation(nowNanos: () -> Long): Pair<Long, Long>? =
        feedbackObservation?.invoke()
    override val supportsImplicitFeedback: Boolean get() = implicitSupported
    override fun configureImplicitFeedback(spec: Wave2UsbImplicitCadenceSpec): Boolean {
        implicitConfigured++
        return true
    }
    override fun previewImplicitCadence(): IntArray? = implicitPreview
    override fun sealImplicitInput(): Boolean { implicitSealed++; return true }
    override fun observedUsbSpeed(): Int = speed
    override fun completedPcmBytes(): Long = completed
    override fun clockReceipt(): Wave2UsbHostClockReceipt? = receipt
    override fun terminalFaultDetail(): String? = fault
    override fun terminalNativeReceipt(): Wave2UsbNativeTerminalReceipt? = nativeReceipt
    override fun stop() { stopped++; if (stopThrows) error("ring stop failed") }
}
