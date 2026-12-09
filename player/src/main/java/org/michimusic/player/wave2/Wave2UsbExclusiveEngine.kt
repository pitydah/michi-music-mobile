package org.michimusic.player.wave2

/**
 * ISO PCM packet pacing using exact integer arithmetic. This is packet *planning*,
 * not a USB transfer implementation. 44,100 Hz at 1 ms yields 44/44/.../45 frames,
 * never a floating-point rate approximation. Caller must report actual bus interval.
 */
class Wave2UsbIsoPcmPacer(
    val sampleRateHz: Int,
    val channels: Int,
    val subslotBytes: Int,
    val intervalMicros: Int,
    val maxPayloadBytes: Int,
) {
    init {
        require(sampleRateHz in 8_000..384_000)
        require(channels in 1..8 && subslotBytes in 2..4)
        require(intervalMicros in 125..16_000 && intervalMicros % 125 == 0)
        require(maxPayloadBytes in 1..3_072)
        val maxFrames = (sampleRateHz.toLong() * intervalMicros + 999_999L) / 1_000_000L
        require(maxFrames * channels * subslotBytes <= maxPayloadBytes) {
            "PCM demand exceeds advertised ISO payload budget"
        }
    }
    val bytesPerFrame = channels * subslotBytes
    private var numerator = 0L
    var packetNumber: Long = 0L
        private set

    data class Packet(val number: Long, val frames: Int, val bytes: Int)

    /** Propose without advancing state; a full native URB ring is backpressure, not a clock tick. */
    fun propose(availablePcmBytes: Int): Packet? {
        if (availablePcmBytes < 0) return null
        val nextNumerator = numerator + sampleRateHz.toLong() * intervalMicros
        val frames = (nextNumerator / 1_000_000L).toInt()
        val bytes = frames * bytesPerFrame
        if (frames <= 0 || bytes > maxPayloadBytes || bytes > availablePcmBytes) return null
        return Packet(packetNumber, frames, bytes)
    }

    /** Preview consecutive service intervals without advancing phase. */
    fun previewBatch(available: Int, limit: Int, terminal: Boolean): List<Packet> {
        if (available <= 0 || limit !in 1..8) return emptyList()
        var phase = numerator
        var left = available
        val packets = ArrayList<Packet>(limit)
        repeat(limit) {
            if (left == 0 || packetNumber > Long.MAX_VALUE - it) return packets
            val sum = phase + sampleRateHz.toLong() * intervalMicros
            val frames = (sum / 1_000_000L).toInt()
            val bytes = frames * bytesPerFrame
            if (frames <= 0 || bytes > maxPayloadBytes || (bytes > left && !terminal)) return packets
            packets += Packet(packetNumber + it, frames, bytes)
            left -= minOf(left, bytes)
            phase = sum % 1_000_000L
        }
        return packets
    }

    fun commitBatch(packets: List<Packet>): Boolean {
        if (packets.isEmpty() || packets.size > 8 || packetNumber > Long.MAX_VALUE - packets.size) return false
        var phase = numerator
        for ((i, packet) in packets.withIndex()) {
            val next = phase + sampleRateHz.toLong() * intervalMicros
            val frames = (next / 1_000_000L).toInt()
            if (packet != Packet(packetNumber + i, frames, frames * bytesPerFrame) ||
                frames <= 0 || packet.bytes > maxPayloadBytes) return false
            phase = next % 1_000_000L
        }
        numerator = phase
        packetNumber += packets.size
        return true
    }
    fun commit(packet: Packet): Boolean = commitBatch(listOf(packet))

    /** Compatibility helper for tests and callers with immediate, guaranteed acceptance. */
    fun next(availablePcmBytes: Int): Packet? = propose(availablePcmBytes)?.also { commit(it) }
}

/** Shared, descriptor-only candidate selection used by the ordinary inspector, factory
 * and engine. It cannot authorize a claim, prove a rate readback, or identify the DAC
 * on the Android audio route. Fail closed on equally matching alternates. */
object Wave2UsbExclusiveProfilePolicy {
    enum class Cadence { EXPLICIT, IMPLICIT, SYNCHRONOUS, ADAPTIVE }
    data class AdvertisedProfile(val protocol: UacSpecVersion, val channels: Int,
        val subslotBytes: Int, val validBits: Int, val cadence: Cadence,
        val discreteRates: List<Int> = emptyList(), val continuousRates: IntRange? = null,
        val rateRequiresReadback: Boolean = true, val masterVolumeWritable: Boolean = false,
        val masterMuteWritable: Boolean = false, val stereoVolumeWritable: Boolean = false)

    fun cadence(a: Wave2Uac2Topology.IsoOutAlternate): Cadence? = when {
        a.endpointSyncType == 1 && a.implicitFeedback != null &&
            a.feedbackEndpointAddress == null && a.feedbackPacketBytes == null -> Cadence.IMPLICIT
        a.endpointSyncType == 1 && a.implicitFeedback == null &&
            a.feedbackEndpointAddress != null && a.feedbackPacketBytes in setOf(3, 4) -> Cadence.EXPLICIT
        a.endpointSyncType in 2..3 && a.implicitFeedback == null &&
            a.feedbackEndpointAddress == null && a.feedbackPacketBytes == null ->
            if (a.endpointSyncType == 3) Cadence.SYNCHRONOUS else Cadence.ADAPTIVE
        else -> null
    }
    fun cadence(a: Wave2Uac1Topology.Alternate): Cadence? = when {
        a.sync == 1 && a.feedback != null -> Cadence.EXPLICIT
        a.sync in 2..3 && a.feedback == null -> if (a.sync == 3) Cadence.SYNCHRONOUS else Cadence.ADAPTIVE
        else -> null
    }
    private fun integerLayout(channels: Int, subslot: Int, bits: Int) = channels in 1..2 &&
        ((subslot == 2 && bits == 16) || (subslot == 3 && bits == 24) ||
            (subslot == 4 && bits in setOf(24, 32)))

    fun selectUac2(topology: Wave2Uac2Topology.Result, request: Wave2UsbExclusiveRequest): Wave2Uac2Topology.IsoOutAlternate? {
        if (!topology.valid || !topology.declaredUac2 || !integerLayout(request.channels, request.subslotBytes, request.validBits)) return null
        val a = topology.alternates.singleOrNull { it.channelCount == request.channels &&
            it.subslotBytes == request.subslotBytes && it.validBits == request.validBits } ?: return null
        return a.takeIf { cadence(it) != null && topology.controlInterfaceNumber != null &&
            topology.clocks[it.clockSourceId]?.frequencyControlReadable == true && fits(request, it.maxPayloadBytes) }
    }
    fun selectUac1(topology: Wave2Uac1Topology.Result, request: Wave2UsbExclusiveRequest): Wave2Uac1Topology.Alternate? {
        if (!topology.valid || request.serviceIntervalMicros != 1000 ||
            !integerLayout(request.channels, request.subslotBytes, request.validBits) || request.validBits != request.subslotBytes * 8) return null
        val a = topology.alternates.singleOrNull { it.channels == request.channels &&
            it.subslot == request.subslotBytes && it.bits == request.validBits && it.rates.supports(request.sampleRateHz) } ?: return null
        return a.takeIf { cadence(it) != null && fits(request, it.payload) &&
            (it.samplingFrequencyControl || (it.rates.continuous == null && it.rates.discrete == listOf(request.sampleRateHz))) }
    }
    private fun fits(r: Wave2UsbExclusiveRequest, maxPayload: Int) = runCatching {
        Wave2UsbIsoPcmPacer(r.sampleRateHz, r.channels, r.subslotBytes, r.serviceIntervalMicros, maxPayload)
    }.isSuccess

    /** Production inspector: lists only descriptor candidates, not negotiated clocks.
     * For UAC1 retain advertised rates, even if a particular rate may collide with another
     * alternate; exact selection must be repeated for each actual source and interval. */
    fun advertised(uac2: Wave2Uac2Topology.Result, uac1: Wave2Uac1Topology.Result): List<AdvertisedProfile> {
        if (uac2.declaredUac2) {
            if (!uac2.valid || uac2.controlInterfaceNumber == null) return emptyList()
            return uac2.alternates.groupBy { Triple(it.channelCount, it.subslotBytes, it.validBits) }.values.mapNotNull { group ->
                val a = group.singleOrNull() ?: return@mapNotNull null
                if (!integerLayout(a.channelCount, a.subslotBytes, a.validBits) ||
                    uac2.clocks[a.clockSourceId]?.frequencyControlReadable != true) return@mapNotNull null
                val mode = cadence(a) ?: return@mapNotNull null
                val volume = uac2.masterVolumeByTerminal[a.terminalLink]
                AdvertisedProfile(UacSpecVersion.UAC2, a.channelCount, a.subslotBytes, a.validBits, mode,
                    masterVolumeWritable = volume?.stereoChannels == false, masterMuteWritable = volume?.writableMute == true,
                    stereoVolumeWritable = volume?.stereoChannels == true)
            }
        }
        if (!uac1.valid) return emptyList()
        return uac1.alternates.mapNotNull { a ->
            if (!integerLayout(a.channels, a.subslot, a.bits) || a.bits != a.subslot * 8) return@mapNotNull null
            val mode = cadence(a) ?: return@mapNotNull null
            // Without clock control only a single fixed, declared rate is admissible.
            if (!a.samplingFrequencyControl && (a.rates.continuous != null || a.rates.discrete.size != 1)) return@mapNotNull null
            val rates = a.rates.discrete.filter { hz -> selectUac1(uac1,
                Wave2UsbExclusiveRequest("descriptor", 0, false, false, hz, a.channels, a.subslot, a.bits, 1000)) == a }
            val continuous = a.rates.continuous?.takeIf { uac1.alternates.count {
                it.channels == a.channels && it.subslot == a.subslot && it.bits == a.bits } == 1 }
            if (rates.isEmpty() && continuous == null) return@mapNotNull null
            AdvertisedProfile(UacSpecVersion.UAC1, a.channels, a.subslot, a.bits, mode,
                rates, continuous, a.samplingFrequencyControl,
                a.masterVolume?.stereoChannels == false, a.masterVolume?.writableMute == true, a.masterVolume?.stereoChannels == true)
        }.distinct()
    }
}

/** Explicitly scoped to a single already-authorized Android USB Host device and queue epoch. */
data class Wave2UsbExclusiveRequest(
    val deviceKey: String,
    val queueEpoch: Long,
    val localPlaybackAuthority: Boolean,
    val userConsented: Boolean,
    val sampleRateHz: Int,
    val channels: Int,
    val subslotBytes: Int,
    val validBits: Int,
    /** Measured USB service interval, not derived from endpoint bInterval alone. */
    val serviceIntervalMicros: Int,
)

/** Host actions must only operate on a connection opened for explicit user consent. */
interface Wave2UsbExclusiveHostPort {
    fun hasPermission(deviceKey: String): Boolean
    fun attached(deviceKey: String): Boolean
    /** Claim with force=false; no implicit kernel-driver detach or permission prompt. */
    fun claim(deviceKey: String, configuration: Int, interfaceNumber: Int, alternate: Int,
              endpointAddress: Int): Boolean
    /** Request-bound entry used by the engine. The Android implementation binds the
     * exact PCM and queue epoch to its live explicit lab authorization before claim. */
    fun claimForRequest(request: Wave2UsbExclusiveRequest, configuration: Int, interfaceNumber: Int,
        alternate: Int, endpointAddress: Int): Boolean =
        claim(request.deviceKey, configuration, interfaceNumber, alternate, endpointAddress)
    /** Bind every clock, endpoint and volume entity from the same preflight topology. */
    fun claimUac2ForRequest(request: Wave2UsbExclusiveRequest, topology: Wave2Uac2Topology.Result,
        alternate: Wave2Uac2Topology.IsoOutAlternate): Boolean = claimForRequest(request,
        alternate.configurationValue, alternate.interfaceNumber, alternate.alternateSetting, alternate.endpointAddress)
    fun claimUac1ForRequest(request: Wave2UsbExclusiveRequest, alternate: Wave2Uac1Topology.Alternate): Boolean =
        claimUac1(request.deviceKey, alternate)
    /** Claim only after revalidating the exact UAC1 descriptor on the owned handle. */
    fun claimUac1(deviceKey: String, alternate: Wave2Uac1Topology.Alternate): Boolean = false
    fun control(): Wave2Uac2ControlPort?
    /** Valid only while claim remains owned; never used to open a second USB path. */
    fun authorizedFileDescriptor(): Int? = null
    /** Streaming interface actually claimed on the same connection, for native alt-0 teardown. */
    fun claimedStreamingInterfaceNumber(): Int? = null
    /** Match descriptor and actually claimed Android alternate before arming IN URB. */
    fun claimedFeedbackEndpointMatches(endpointIn: Int, wordBytes: Int): Boolean = false
    /** Only a live dual-interface claim may return a cadence proof; default deny. */
    fun claimedImplicitCadence(): Wave2UsbImplicitCadenceSpec? = null
    /** Actual Android host returns a unique claim generation; legacy test ports may omit it. */
    fun claimGeneration(): Long? = null
    /** Transfer responsibility for alt-0 to the native ring before opening it. */
    fun beginNativeClaim(generation: Long?): Boolean = true
    /** null = open failed without creating a ring; false = cleanup unconfirmed. */
    fun endNativeClaim(generation: Long?, cleaned: Boolean?) = Unit
    /** True when release is pending or failed; never claim a clean close in that case. */
    fun cleanupOutstanding(): Boolean = false
    fun release()
}

/**
 * Native isochronous USBFS/JNI transport port. The production default below is unavailable;
 * Android UsbDeviceConnection.bulkTransfer/UsbRequest do NOT implement isochronous PCM.
 */
enum class Wave2UsbIsoSubmitResult { ACCEPTED, BACKPRESSURE, FATAL }

/** One serialized native host receipt; no assertion about the DAC FIFO or physical playout. */
data class Wave2UsbHostClockReceipt(val submittedBytes: Long, val completedBytes: Long,
    val lastReapNs: Long, val pendingOut: Int, val observedNs: Long)

/** Same-rate, same-service-interval implicit feedback. No raw capture PCM is exposed. */
data class Wave2UsbImplicitCadenceSpec(val interfaceIn: Int, val endpointIn: Int,
    val maxPacketIn: Int, val inFrameBytes: Int, val rate: Int, val intervalMicros: Int)

/** Terminal USBFS ledger in wire bytes. Success means full URB completion,
 * not contiguous playout or acoustic evidence. Null means no trustworthy receipt. */
data class Wave2UsbNativeTerminalReceipt(
    val submittedWireBytes: Long, val fullCompletionWireBytes: Long,
    val zeroCancellationWireBytes: Long, val otherReapedWireBytes: Long,
    val unreapedWireBytes: Long, val contiguousWireBytes: Long,
    val cleanupConfirmed: Boolean,
    val packetReportedOkBytes: Long, val packetReportedErrorBytes: Long,
    val packetReportedRemainderBytes: Long, val packetUnknownBytes: Long,
) {
    companion object {
        fun parse(raw: LongArray?, frameBytes: Int): Wave2UsbNativeTerminalReceipt? {
            if (raw == null || raw.size != 11 || frameBytes !in 2..32 || raw[6] !in 0L..1L ||
                (0..5).any { raw[it] < 0 || raw[it] % frameBytes != 0L } || raw[5] > raw[1]) return null
            var remaining = raw[0]
            for (i in 1..4) {
                if (raw[i] > remaining) return null
                remaining -= raw[i]
            }
            if (remaining != 0L || (raw[6] == 1L && raw[4] != 0L)) return null
            // Individual packet actual lengths may be non-frame-aligned after error.
            // These are reported bytes, not source PCM or contiguous clock credit.
            remaining = raw[0]
            for (i in 7..10) {
                if (raw[i] < 0 || raw[i] > remaining) return null
                remaining -= raw[i]
            }
            if (remaining != 0L || raw[7] < raw[1] || raw[9] < raw[2] || raw[10] < raw[4]) return null
            // The residual packet partition must fit the 'other reaped' URBs exactly.
            var other = raw[3]
            for (part in longArrayOf(raw[7] - raw[1], raw[8], raw[9] - raw[2], raw[10] - raw[4])) {
                if (part > other) return null
                other -= part
            }
            if (other != 0L) return null
            return Wave2UsbNativeTerminalReceipt(raw[0], raw[1], raw[2], raw[3], raw[4], raw[5], raw[6] == 1L,
                raw[7], raw[8], raw[9], raw[10])
        }
    }
}

interface Wave2UsbIsoTransportPort {
    val nativeIsoAvailable: Boolean
    /** Actual bus speed / bInterval mapping comes from native USBFS, never from UI. */
    fun observedServiceIntervalMicros(interfaceNumber: Int, alternate: Int, endpointAddress: Int,
                                      intervalExponent: Int): Int?
    val supportsExplicitFeedback: Boolean
    /** Fixed-rate schedulers need an independently validated wall-clock transport. */
    val supportsFixedRateScheduling: Boolean get() = false
    fun configureFixedRateScheduling(): Boolean = supportsFixedRateScheduling
    val packetsPerUrb: Int get() = 1
    fun submitBatchWithResult(pcm: ByteArray, offset: Int, lengths: IntArray, terminal: Boolean): Wave2UsbIsoSubmitResult =
        if (lengths.size == 1) submitWithResult(pcm, offset, lengths[0]) else Wave2UsbIsoSubmitResult.FATAL
    fun begin(deviceKey: String, endpointAddress: Int, maxPayload: Int,
              intervalMicros: Int, sampleRateHz: Int, channels: Int, subslotBytes: Int): Boolean
    /** True means accepted by the transport port, NOT acoustically observed output. */
    fun submit(pcmBytes: ByteArray, offset: Int, count: Int): Boolean
    /** Only explicit native ring-full may return BACKPRESSURE; errors close the lease. */
    fun submitWithResult(pcmBytes: ByteArray, offset: Int, count: Int): Wave2UsbIsoSubmitResult =
        if (submit(pcmBytes, offset, count)) Wave2UsbIsoSubmitResult.ACCEPTED
        else Wave2UsbIsoSubmitResult.FATAL
    /** Optional explicit async feedback; default refuses unsupported transports. */
    fun configureExplicitFeedback(endpointIn: Int, wordBytes: Int): Boolean = false
    /** High word: monotonically increasing feedback sequence; low: USB fixed-point sample rate. */
    fun latestFeedbackWord(): Long? = null
    // Production overrides with native submission timestamp (conservative age bound).
    fun latestFeedbackObservation(nowNanos: () -> Long): Pair<Long, Long>? = latestFeedbackWord()?.let { it to nowNanos() }
    fun sealInput(): Boolean = true
    val supportsImplicitFeedback: Boolean get() = false
    fun configureImplicitFeedback(spec: Wave2UsbImplicitCadenceSpec): Boolean = false
    /** null = terminal/unavailable, empty = no complete cadence yet. */
    fun previewImplicitCadence(): IntArray? = null
    fun sealImplicitInput(): Boolean = false
    fun observedUsbSpeed(): Int = 0
    /** Completed on USBFS host; not proof of DAC playback. */
    fun completedPcmBytes(): Long = -1L
    fun clockReceipt(): Wave2UsbHostClockReceipt? = null
    fun terminalFaultDetail(): String? = null
    fun terminalNativeReceipt(): Wave2UsbNativeTerminalReceipt? = null
    fun stop()
}

object Wave2UsbIsoUnavailable : Wave2UsbIsoTransportPort {
    override val nativeIsoAvailable = false
    override val supportsExplicitFeedback = false
    override fun observedServiceIntervalMicros(interfaceNumber: Int, alternate: Int,
        endpointAddress: Int, intervalExponent: Int): Int? = null
    override fun begin(deviceKey: String, endpointAddress: Int, maxPayload: Int,
        intervalMicros: Int, sampleRateHz: Int, channels: Int, subslotBytes: Int) = false
    override fun submit(pcmBytes: ByteArray, offset: Int, count: Int) = false
    override fun stop() = Unit
}

enum class Wave2UsbExclusivePhase { CLOSED, REJECTED, PREPARED, FAILED }

data class Wave2UsbExclusiveState(
    val phase: Wave2UsbExclusivePhase = Wave2UsbExclusivePhase.CLOSED,
    val queueEpoch: Long? = null,
    val deviceKey: String? = null,
    val reason: String? = null,
    /** At most evidence of native transport acceptance, NOT DAC bit-perfect output. */
    val packetsAcceptedByTransport: Long = 0,
    val bitPerfectVerified: Boolean = false,
)

/**
 * Fail-closed, single-writer session. No Compose calls, Media3 commands or autoplay.
 * Caller must serialize access on the player's playback thread. The native ISO port
 * is wired through the exclusive Media3 provider, behind the distribution gate.
 * In particular, PREPARED is not evidence of an audible output route.
 */
class Wave2UsbExclusiveEngine(
    private val host: Wave2UsbExclusiveHostPort,
    private val iso: Wave2UsbIsoTransportPort = Wave2UsbIsoUnavailable,
    private val monotonicNanos: () -> Long = System::nanoTime,
) {
    var state: Wave2UsbExclusiveState = Wave2UsbExclusiveState()
        private set
    // Object identity, not device/queue equality, distinguishes repeated prepares.
    internal class PcmLeaseToken {
        var bound = false
        var cleanupConfirmed = false
        var nativeTerminalReceipt: Wave2UsbNativeTerminalReceipt? = null
    }
    private var activePcmLease: PcmLeaseToken? = null
    internal fun bindPcmLease(): PcmLeaseToken {
        val token = checkNotNull(activePcmLease) { "USB engine not prepared" }
        check(state.phase == Wave2UsbExclusivePhase.PREPARED && !token.bound) { "USB PCM port already bound" }
        token.bound = true
        return token
    }
    internal fun ownsPcmLease(token: PcmLeaseToken): Boolean = activePcmLease === token &&
        state.phase == Wave2UsbExclusivePhase.PREPARED
    private var pacer: Wave2UsbIsoPcmPacer? = null
    private var authorizedPcmContract: Wave2UsbExclusiveRequest? = null
    private var asyncPacer: Wave2Uac2FeedbackPacer? = null
    private var explicitEndpoint: Pair<Int, Int>? = null
    private var explicitStarted = false
    private var implicitSpec: Wave2UsbImplicitCadenceSpec? = null
    private var implicitStarted = false
    private var masterVolumeTarget: Wave2Uac2MasterVolumeTarget? = null
    private var volumeClaimGeneration: Long? = null
    private var terminalPacketSubmitted = false
    // One owner, bounded scratch for expanding 6144 source bytes into 8192 wire bytes.
    private val packed24WireScratch = ByteArray(8192)

    private fun reject(reason: String): Wave2UsbExclusiveState {
        shutdown()
        if (state.phase != Wave2UsbExclusivePhase.FAILED)
            state = Wave2UsbExclusiveState(Wave2UsbExclusivePhase.REJECTED, reason = reason)
        return state
    }

    fun prepare(request: Wave2UsbExclusiveRequest, topology: Wave2Uac2Topology.Result): Wave2UsbExclusiveState {
        if (!topology.valid || !topology.declaredUac2) return reject("UAC2 descriptor topology invalid")
        val a = Wave2UsbExclusiveProfilePolicy.selectUac2(topology, request)
            ?: return reject("no unambiguous PCM alternate for requested format")
        val source = topology.clocks[a.clockSourceId] ?: return reject("clock source unknown")
        val controlInterface = topology.controlInterfaceNumber ?: return reject("AC control interface unknown")
        return prepareStream(request, a, topology.masterVolumeByTerminal[a.terminalLink], null, topology) { control, authorized ->
            val ranges = (Wave2Uac2ClockControl.readRanges(control, source.id, controlInterface)
                as? Wave2Uac2ClockControl.RangeResult.Available)?.ranges ?: return@prepareStream false
            authorized() && Wave2Uac2ClockControl.configure(control, source, controlInterface,
                request.sampleRateHz, ranges) is Wave2Uac2ClockControl.ConfigureResult.ConfirmedReadback
        }
    }

    /** Full-speed UAC1 subset; reuse the same native ring and rollback. */
    fun prepareUac1(request: Wave2UsbExclusiveRequest, topology: Wave2Uac1Topology.Result): Wave2UsbExclusiveState {
        if (!topology.valid || request.serviceIntervalMicros != 1000) return reject("UAC1 topology/interval unsupported")
        val a = Wave2UsbExclusiveProfilePolicy.selectUac1(topology, request)
            ?: return reject("no unambiguous UAC1 PCM alternate for requested rate")
        // Internal shared transport descriptor: UAC1 has no UAC2 clock source.
        val stream = Wave2Uac2Topology.IsoOutAlternate(a.configuration,a.interfaceNumber,a.alternate,a.endpoint,
            a.payload,a.interval,0,0,a.channels,a.subslot,a.bits,a.sync,a.feedback,if (a.feedback != null) 3 else null)
        return prepareStream(request, stream, a.masterVolume, a, null) { control, authorized ->
            Wave2Uac1EndpointClock.configure(control,a,request.sampleRateHz,authorized)
        }
    }

    private fun prepareStream(request: Wave2UsbExclusiveRequest, a: Wave2Uac2Topology.IsoOutAlternate,
        volumeTarget: Wave2Uac2MasterVolumeTarget?, uac1: Wave2Uac1Topology.Alternate?,
        uac2: Wave2Uac2Topology.Result?,
        negotiate: (Wave2Uac2ControlPort, () -> Boolean) -> Boolean): Wave2UsbExclusiveState {
        shutdown()
        if (state.phase == Wave2UsbExclusivePhase.FAILED) return state
        if (!iso.nativeIsoAvailable) return reject("native isochronous USB transport not installed")
        if (!request.localPlaybackAuthority || !request.userConsented || request.queueEpoch < 0 ||
            request.deviceKey.isBlank()) return reject("no local owner or user consent")
        if (!host.hasPermission(request.deviceKey) || !host.attached(request.deviceKey))
            return reject("USB permission missing or device detached")
        if (a.endpointSyncType != 1 && (a.endpointSyncType !in 2..3 || !iso.supportsFixedRateScheduling))
            return reject("USB synchronization mode has no validated transport")
        if (a.endpointSyncType in 2..3 && (a.feedbackEndpointAddress != null || a.feedbackPacketBytes != null))
            return reject("fixed endpoint has ambiguous feedback descriptor")
        val implicit = a.implicitFeedback
        if (implicit != null && (uac2 == null || a.endpointSyncType != 1 || a.feedbackEndpointAddress != null ||
                a.feedbackPacketBytes != null || !iso.supportsImplicitFeedback))
            return reject("unsupported or ambiguous implicit feedback clock")
        if (a.endpointSyncType == 1 && implicit == null && (a.feedbackEndpointAddress == null || !iso.supportsExplicitFeedback))
            return reject("asynchronous endpoint lacks supported feedback clock")
        val scheduler = try {
            Wave2UsbIsoPcmPacer(request.sampleRateHz, request.channels,
                request.subslotBytes, request.serviceIntervalMicros, a.maxPayloadBytes)
        } catch (_: IllegalArgumentException) { return reject("ISO interval or payload not supportable") }
        try {
            val claimed = if (uac1 != null) host.claimUac1ForRequest(request, uac1) else host.claimUac2ForRequest(request, requireNotNull(uac2), a)
            if (!claimed) return reject("USB interface cannot be claimed without force")
            val generation = host.claimGeneration()
            fun authorized() = host.hasPermission(request.deviceKey) && host.attached(request.deviceKey) &&
                host.claimGeneration() == generation
            if (uac1 != null && generation == null) return reject("UAC1 claim generation unavailable")
            if (!host.hasPermission(request.deviceKey) || !host.attached(request.deviceKey)) {
                return reject("USB authority lost during claim")
            }
            // R12: the USBFS speed ioctl needs the *claimed* UsbDeviceConnection fd.
            // Never query an unowned device path before host.claim().
            val observedInterval = iso.observedServiceIntervalMicros(a.interfaceNumber,
                a.alternateSetting, a.endpointAddress, a.intervalExponent)
            if (observedInterval == null || observedInterval != request.serviceIntervalMicros) {
                return reject("native bus interval disagrees with request")
            }
            if (uac1?.samplingFrequencyControl != false) {
                val control = host.control() ?: return reject("USB control endpoint absent")
                if (!authorized() || !negotiate(control,::authorized) || !authorized())
                    return reject("clock SET_CUR/GET_CUR not confirmed or USB authority lost")
            } else if (uac1.rates.discrete != listOf(request.sampleRateHz) ||
                uac1.rates.continuous != null || !authorized()) {
                return reject("UAC1 fixed frequency descriptor disagrees with request")
            }
            if (!iso.begin(request.deviceKey, a.endpointAddress, a.maxPayloadBytes,
                    request.serviceIntervalMicros, request.sampleRateHz, request.channels,
                    request.subslotBytes)) return reject("native ISO engine failed to begin")
            if (uac1 != null && iso.observedUsbSpeed() != 2) return reject("UAC1 requires observed full speed")
            if (implicit != null) {
                val spec = Wave2UsbImplicitCadenceSpec(implicit.interfaceNumber, implicit.endpointAddress,
                    implicit.maxPayloadBytes, implicit.bytesPerPcmFrame, request.sampleRateHz, request.serviceIntervalMicros)
                if (generation == null || host.claimedImplicitCadence() != spec ||
                    implicit.clockSourceId != a.clockSourceId || implicit.intervalExponent != a.intervalExponent ||
                    implicit.configurationValue != a.configurationValue || implicit.interfaceNumber == a.interfaceNumber)
                    return reject("implicit feedback pair not claimed and verified")
                // Do not start capture in READY_PAUSED. Start only on first PCM write.
                implicitSpec = spec
            } else if (a.endpointSyncType == 1) {
                val feedback = a.feedbackEndpointAddress
                    ?: return reject("asynchronous endpoint has no explicit feedback")
                val candidate = try {
                    Wave2Uac2FeedbackPacer(request.sampleRateHz, request.channels * request.subslotBytes,
                        request.serviceIntervalMicros, a.maxPayloadBytes, iso.observedUsbSpeed(), monotonicNanos)
                } catch (_: IllegalArgumentException) { return reject("unsupported feedback USB bus speed") }
                if (a.feedbackPacketBytes != candidate.wordBytes ||
                    !host.claimedFeedbackEndpointMatches(feedback, candidate.wordBytes)) {
                    return reject("feedback IN endpoint cannot be armed")
                }
                explicitEndpoint = feedback to candidate.wordBytes
                asyncPacer = candidate
            }
            else if (!iso.configureFixedRateScheduling()) return reject("native rational cadence unavailable")
            if (!authorized()) return reject("USB authority lost after ISO setup")
            pacer = scheduler
            authorizedPcmContract = request
            masterVolumeTarget = volumeTarget
            volumeClaimGeneration = generation
            activePcmLease = PcmLeaseToken()
            state = Wave2UsbExclusiveState(Wave2UsbExclusivePhase.PREPARED,
                queueEpoch = request.queueEpoch, deviceKey = request.deviceKey,
                reason = if (uac1?.samplingFrequencyControl == false)
                    "ISO transport prepared at fixed declared UAC1 rate; no clock readback or PCM sink certification"
                else "ISO transport prepared; no PCM sink certification")
            return state
        } catch (_: Exception) {
            return reject("USB prepare threw; safely closed")
        }
    }

    data class PacketAcceptance(val accepted: Boolean, val bytesConsumed: Int, val packetNumber: Long?)

    /**
     * The only supported entry point for a future decoded PCM sink. It refuses
     * unreported SRC, DSP, speed changes, depth expansion or channel mixing.
     * Existing submit() is a low-level transport primitive and is NOT the
     * Media3 sink; callers must not skip this contract in a production adapter.
     */
    fun submitExactDecodedPcm(
        pcm: ByteArray, offset: Int, remainingBytes: Int, deviceKey: String,
        queueEpoch: Long, observed: Wave2UsbPcmInputContract, terminalInput: Boolean = false,
    ): PacketAcceptance {
        val request = authorizedPcmContract
            ?: return PacketAcceptance(false, 0, null)
        if (state.phase != Wave2UsbExclusivePhase.PREPARED ||
            request.queueEpoch != queueEpoch || request.deviceKey != deviceKey) {
            return PacketAcceptance(false, 0, null)
        }
        val frameBytes = observed.channelCount * observed.encoding.storageBytes
        if (!Wave2UsbPcmDirectGate.matches(observed, request) || frameBytes <= 0 ||
            offset < 0 || remainingBytes < 0 || offset > pcm.size || remainingBytes > pcm.size - offset ||
            offset % frameBytes != 0 || remainingBytes % frameBytes != 0 ||
            !Wave2UsbPcmDirectGate.validPadding(observed.encoding,pcm,offset,remainingBytes)) {
            reject("decoded PCM differs from the exclusive transport contract")
            return PacketAcceptance(false, 0, null)
        }
        if (observed.encoding.storageBytes == request.subslotBytes)
            return submitPacket(pcm, offset, remainingBytes, deviceKey, queueEpoch, terminalInput)
        // Repack only proven valid bits: packed24 -> wire32 or native MSB32
        // -> packed16/24. No quantization, rounding, gain or sample changes.
        val wireFrame = request.channels * request.subslotBytes
        val frames = minOf(remainingBytes / frameBytes, packed24WireScratch.size / wireFrame)
        if (frames == 0) return PacketAcceptance(false, 0, null)
        val sourceBytes = frames * frameBytes
        val wireBytes = frames * wireFrame
        var src = offset
        var dst = 0
        val sourceWidth = observed.encoding.storageBytes
        val wireWidth = request.subslotBytes
        val validWidth = observed.encoding.validBits / 8
        while (src < offset + sourceBytes) {
            repeat(wireWidth-validWidth) { packed24WireScratch[dst++] = 0 }
            src += sourceWidth-validWidth
            repeat(validWidth) { packed24WireScratch[dst++] = pcm[src++] }
        }
        val result = submitPacket(packed24WireScratch, 0, wireBytes, deviceKey, queueEpoch,
            terminalInput && sourceBytes == remainingBytes)
        if (!result.accepted) return result
        val consumed = Wave2UsbPcmDirectGate.sourceByteCount(result.bytesConsumed.toLong(), frameBytes, wireFrame)
        if (consumed == null || consumed !in 1L..sourceBytes.toLong()) {
            reject("wire/source PCM accounting disagreement")
            return PacketAcceptance(false, 0, null)
        }
        return result.copy(bytesConsumed = consumed.toInt())
    }

    /** Translate raw native OUT byte receipts into the decoder's byte domain. */
    internal fun decodedByteCount(wireBytes: Long, source: Wave2UsbPcmInputContract?): Long? {
        val request = authorizedPcmContract ?: return null
        if (source == null) return wireBytes.takeIf { it == 0L }
        if (!Wave2UsbPcmDirectGate.matches(source, request)) return null
        return Wave2UsbPcmDirectGate.sourceByteCount(wireBytes,
            source.channelCount * source.encoding.storageBytes, request.channels * request.subslotBytes)
    }

    /** Lease validation can close the session on revocation, including staged PCM. */
    fun hasLivePcmAuthority(deviceKey: String, queueEpoch: Long, failureReason: String = "USB PCM authority revoked"): Boolean {
        if (state.phase != Wave2UsbExclusivePhase.PREPARED ||
            state.deviceKey != deviceKey || state.queueEpoch != queueEpoch) return false
        val live = runCatching { host.attached(deviceKey) && host.hasPermission(deviceKey) &&
            (volumeClaimGeneration == null || host.claimGeneration() == volumeClaimGeneration) &&
            (implicitSpec == null || host.claimedImplicitCadence() == implicitSpec) }.getOrDefault(false)
        if (!live) reject(failureReason)
        return live
    }

    fun acceptsExactPcm(deviceKey: String, queueEpoch: Long, observed: Wave2UsbPcmInputContract): Boolean {
        val request = authorizedPcmContract ?: return false
        return !terminalPacketSubmitted && hasLivePcmAuthority(deviceKey, queueEpoch) &&
            Wave2UsbPcmDirectGate.matches(observed, request)
    }

    /** One isochronous interval at a time; no source mutation if the request is stale. */
    fun submit(pcm: ByteArray, offset: Int, remainingBytes: Int, deviceKey: String,
               queueEpoch: Long): PacketAcceptance = submitPacket(pcm, offset, remainingBytes, deviceKey, queueEpoch, false)

    private fun submitPacket(pcm: ByteArray, offset: Int, remainingBytes: Int, deviceKey: String,
               queueEpoch: Long, terminalInput: Boolean): PacketAcceptance {
        fun no() = PacketAcceptance(false, 0, null)
        if (terminalPacketSubmitted || !hasLivePcmAuthority(deviceKey, queueEpoch)) return no()
        if (offset < 0 || remainingBytes < 0 || offset > pcm.size || remainingBytes > pcm.size - offset) {
            return no()
        }
        if (remainingBytes == 0) return no()
        val scheduler = pacer ?: return no()
        if (offset % scheduler.bytesPerFrame != 0 || remainingBytes % scheduler.bytesPerFrame != 0) {
            reject("unaligned wire PCM"); return no()
        }
        val async = asyncPacer
        val limit = iso.packetsPerUrb.takeIf { it in 1..8 } ?: return no()
        if (async != null) {
            if (!explicitStarted) {
                val endpoint = explicitEndpoint ?: run { reject("explicit feedback descriptor missing"); return no() }
                async.arm()
                if (!host.claimedFeedbackEndpointMatches(endpoint.first, endpoint.second) ||
                    !runCatching { iso.configureExplicitFeedback(endpoint.first, endpoint.second) }.getOrDefault(false)) {
                    reject("explicit feedback IN arm failed"); return no()
                }
                explicitStarted = true
            }
            if (!refreshExplicitFeedback(async)) return no()
        }
        val implicit = implicitSpec
        val implicitBatch = if (implicit != null) {
            if (!implicitStarted) {
                if (!runCatching { iso.configureImplicitFeedback(implicit) }.getOrDefault(false)) { reject("implicit feedback IN arm failed"); return no() }
                implicitStarted = true
            }
            val offered = runCatching { iso.previewImplicitCadence() }.getOrNull() ?: run { reject("implicit cadence unavailable"); return no() }
            val contract = authorizedPcmContract ?: run { reject("implicit PCM contract missing"); return no() }
            val frameBytes = contract.channels * contract.subslotBytes
            if (frameBytes <= 0 || offered.size > limit || offered.any { it <= 0 || it % frameBytes != 0 }) {
                reject("invalid implicit cadence"); return no()
            }
            val prefix = mutableListOf<Int>()
            var left = remainingBytes
            for (bytes in offered) {
                if (left == 0 || (left < bytes && !terminalInput)) break
                prefix += bytes
                left -= minOf(left, bytes)
            }
            prefix
        } else null
        val asyncBatch = async?.previewBatch(remainingBytes, limit, terminalInput)
        val fixedBatch = if (async == null && implicit == null) scheduler.previewBatch(remainingBytes, limit, terminalInput) else null
        val nominal = implicitBatch ?: asyncBatch?.map { it.bytes } ?: fixedBatch?.map { it.bytes } ?: return no()
        if (nominal.isEmpty()) return no()
        var remaining = remainingBytes
        val lengths = IntArray(nominal.size) { i -> minOf(nominal[i], remaining).also { remaining -= it } }
        val packetBytes = lengths.sum()
        val terminal = terminalInput && remaining == 0
        val packetNumber = if (implicit != null) state.packetsAcceptedByTransport else
            asyncBatch?.firstOrNull()?.number ?: fixedBatch?.firstOrNull()?.number ?: return no()
        if (state.packetsAcceptedByTransport > Long.MAX_VALUE - lengths.size) { reject("USB packet count overflow"); return no() }
        return try {
            when (iso.submitBatchWithResult(pcm, offset, lengths, terminal)) {
                Wave2UsbIsoSubmitResult.BACKPRESSURE -> no()
                Wave2UsbIsoSubmitResult.FATAL -> { reject(iso.terminalFaultDetail() ?: "native ISO transport rejected batch"); no() }
                Wave2UsbIsoSubmitResult.ACCEPTED -> {
                    if (!hasLivePcmAuthority(deviceKey, queueEpoch, "USB authority lost while native transport accepted batch")) no()
                    else {
                        // Commit only after acceptance. Failed commit is terminal, never replay accepted bytes.
                        val committed = if (implicit != null) true /* Native queue commits on submit. */
                            else if (async != null) async.commitBatch(asyncBatch!!) else scheduler.commitBatch(fixedBatch!!)
                        if (!committed) { reject("PCM pacer changed during native batch"); no() }
                        else {
                            terminalPacketSubmitted = terminal
                            state = state.copy(packetsAcceptedByTransport = state.packetsAcceptedByTransport + lengths.size)
                            PacketAcceptance(true, packetBytes, packetNumber)
                        }
                    }
                }
            }
        } catch (_: Exception) { reject("native ISO transport failure"); no() }
    }

    /** Seal an empty staging tail after the last whole interval; no more PCM may enter. */
    internal fun sealPcmInput(deviceKey: String, queueEpoch: Long): Boolean {
        if (!hasLivePcmAuthority(deviceKey, queueEpoch)) return false
        if (terminalPacketSubmitted) return true
        if (!runCatching { iso.sealInput() && (!implicitStarted || iso.sealImplicitInput()) }.getOrDefault(false)) {
            reject("USB input seal failed"); return false
        }
        if (!hasLivePcmAuthority(deviceKey, queueEpoch)) return false
        terminalPacketSubmitted = true
        return true
    }

    private fun refreshExplicitFeedback(async: Wave2Uac2FeedbackPacer): Boolean {
        if (async.feedbackDeadlineExceeded()) { reject("USB explicit feedback deadline exceeded"); return false }
        val feedback = try { iso.latestFeedbackObservation(monotonicNanos) } catch (_: Exception) {
            reject("USB feedback read failed"); return false
        }
        iso.terminalFaultDetail()?.let { reject(it); return false }
        feedback?.let { async.observe(it.first, it.second) }
        return true
    }

    /** Host-verified USBFS transfer progress, still not audible DAC output. */
    fun completedPcmBytes(deviceKey: String, queueEpoch: Long): Long? =
        readCompletion(deviceKey, queueEpoch) { iso.completedPcmBytes().takeIf { it >= 0L } }

    fun clockReceipt(deviceKey: String, queueEpoch: Long): Wave2UsbHostClockReceipt? =
        readCompletion(deviceKey, queueEpoch) { iso.clockReceipt() }

    private fun <T: Any> readCompletion(deviceKey: String, queueEpoch: Long, read: () -> T?): T? {
        if (state.phase != Wave2UsbExclusivePhase.PREPARED ||
            state.deviceKey != deviceKey || state.queueEpoch != queueEpoch) return null
        if (!hasLivePcmAuthority(deviceKey, queueEpoch, "USB authority revoked before completion receipt")) return null
        val async = asyncPacer
        if (async != null && explicitStarted && !terminalPacketSubmitted && !refreshExplicitFeedback(async)) return null
        val receipt = try { read() } catch (_: Exception) { null }
        val fault = runCatching { iso.terminalFaultDetail() }.getOrElse { "USB completion fault unreadable" }
        if (receipt == null || fault != null) {
            reject(fault ?: "USB completion receipt missing or authority revoked")
            return null
        }
        return if (hasLivePcmAuthority(deviceKey, queueEpoch)) receipt else null
    }

    /** Explicit laboratory user action only; caller must serialize on the engine owner thread.
     * No control writes during preparation. A failed or uncertain write closes the session. */
    fun setMasterVolumeFromUserGesture(deviceKey: String, queueEpoch: Long, requestedDb: Double,
                                       ceilingDb: Double, stillAuthorized: () -> Boolean): Wave2Uac2MasterVolumeControl.Result {
        val target = masterVolumeTarget ?: return Wave2Uac2MasterVolumeControl.Result.Rejected("no unambiguous master volume")
        val generation = volumeClaimGeneration ?: return Wave2Uac2MasterVolumeControl.Result.Rejected("claim generation unavailable")
        fun authorized() = state.phase == Wave2UsbExclusivePhase.PREPARED &&
            state.deviceKey == deviceKey && state.queueEpoch == queueEpoch &&
            host.claimGeneration() == generation && host.attached(deviceKey) && host.hasPermission(deviceKey) &&
            stillAuthorized()
        if (!runCatching { authorized() }.getOrDefault(false))
            return Wave2Uac2MasterVolumeControl.Result.Rejected("volume authority unavailable")
        val port = runCatching { host.control() }.getOrNull()
            ?: return Wave2Uac2MasterVolumeControl.Result.Rejected("control unavailable")
        val result = Wave2Uac2MasterVolumeControl.setVolume(port, target, requestedDb, ceilingDb, authorized = ::authorized)
        if ((result is Wave2Uac2MasterVolumeControl.Result.Rejected && result.writeAttempted) ||
            !runCatching { authorized() }.getOrDefault(false)) {
            reject("master volume authority lost or write unconfirmed")
            return Wave2Uac2MasterVolumeControl.Result.Rejected("master volume session closed",
                result is Wave2Uac2MasterVolumeControl.Result.Confirmed ||
                (result is Wave2Uac2MasterVolumeControl.Result.Rejected && result.writeAttempted))
        }
        return result
    }

    /** Explicit stopped-owner startup transaction: lower or preserve hardware gain,
     * never raise it or unmute. It is register evidence only, not SPL or route proof.
     * Call before publishing the prepared lease; all failures close the USB claim. */
    internal fun confirmStartupAttenuation(deviceKey: String, queueEpoch: Long,
        ceilingDb: Double, stillAuthorized: () -> Boolean): Boolean {
        val target = masterVolumeTarget
        val generation = volumeClaimGeneration
        fun authorized() = state.phase == Wave2UsbExclusivePhase.PREPARED &&
            state.deviceKey == deviceKey && state.queueEpoch == queueEpoch && generation != null &&
            host.claimGeneration() == generation && host.attached(deviceKey) && host.hasPermission(deviceKey) &&
            stillAuthorized()
        val result = runCatching {
            if (target == null || !authorized() || state.packetsAcceptedByTransport != 0L || implicitStarted) return@runCatching null
            val port = host.control() ?: return@runCatching null
            Wave2UacStartupVolume.prepare(port, target, ceilingDb, ::authorized)
        }.getOrNull()
        if (result != true ||
            !runCatching { authorized() }.getOrDefault(false)) {
            reject("startup master attenuation not confirmed")
            return false
        }
        return true
    }

    fun setMasterMuteFromUserGesture(deviceKey: String, queueEpoch: Long, muted: Boolean,
                                       ceilingDb: Double, stillAuthorized: () -> Boolean): Wave2Uac2MasterMuteControl.Result {
        val target = masterVolumeTarget ?: return Wave2Uac2MasterMuteControl.Result.Rejected("no unambiguous master mute")
        val generation = volumeClaimGeneration ?: return Wave2Uac2MasterMuteControl.Result.Rejected("claim generation unavailable")
        fun authorized() = state.phase == Wave2UsbExclusivePhase.PREPARED &&
            state.deviceKey == deviceKey && state.queueEpoch == queueEpoch &&
            host.claimGeneration() == generation && host.attached(deviceKey) && host.hasPermission(deviceKey) &&
            stillAuthorized()
        if (!runCatching { authorized() }.getOrDefault(false))
            return Wave2Uac2MasterMuteControl.Result.Rejected("mute authority unavailable")
        val port = runCatching { host.control() }.getOrNull()
            ?: return Wave2Uac2MasterMuteControl.Result.Rejected("control unavailable")
        val result = Wave2Uac2MasterMuteControl.setMute(port, target, muted, ceilingDb, ::authorized)
        if ((result is Wave2Uac2MasterMuteControl.Result.Rejected && result.writeAttempted) ||
            !runCatching { authorized() }.getOrDefault(false)) {
            reject("master mute authority lost or write unconfirmed")
            return Wave2Uac2MasterMuteControl.Result.Rejected("master mute session closed",
                result is Wave2Uac2MasterMuteControl.Result.Confirmed ||
                (result is Wave2Uac2MasterMuteControl.Result.Rejected && result.writeAttempted))
        }
        return result
    }

    fun onDetached(deviceKey: String) {
        if (state.deviceKey == deviceKey) reject("device detached")
    }

    /** Close requires no queue mutation and no automatic Android-speaker resume. */
    fun shutdown() {
        val closingLease = activePcmLease
        activePcmLease = null
        val stopOk = runCatching { iso.stop() }.isSuccess
        closingLease?.nativeTerminalReceipt = if (stopOk) runCatching { iso.terminalNativeReceipt() }.getOrNull() else null
        val releaseOk = runCatching { host.release() }.isSuccess
        val clean = stopOk && releaseOk && runCatching { !host.cleanupOutstanding() }.getOrDefault(false)
        closingLease?.cleanupConfirmed = clean
        pacer = null
        authorizedPcmContract = null
        asyncPacer = null
        explicitEndpoint = null
        explicitStarted = false
        implicitSpec = null
        implicitStarted = false
        masterVolumeTarget = null
        volumeClaimGeneration = null
        terminalPacketSubmitted = false
        state = if (clean) Wave2UsbExclusiveState() else Wave2UsbExclusiveState(
            Wave2UsbExclusivePhase.FAILED, reason = "USB cleanup incomplete; new claim blocked")
    }
}
