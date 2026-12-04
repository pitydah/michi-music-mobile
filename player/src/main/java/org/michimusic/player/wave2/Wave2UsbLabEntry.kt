package org.michimusic.player.wave2

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** A one-shot, in-process instrumented lab request. With neither independent clock
 * source the native host operational estimate is selected; volume evidence remains independently required.
 * The controller admits only the Precision Sink to avoid the stock ramp/DSP path.
 * Explicit wire width selects packed PCM24 or PCM24-in-32 without guessing. */
internal class Wave2UsbLabEntry(
    val consent: Wave2Tier2OwnerRuntime.Context,
    val deviceKey: String,
    val source: Wave2UsbPcmInputContract,
    val serviceIntervalMicros: Int,
    volumeProbe: Wave2LabVolumeSafetyProbe?,
    private val independentClock: (() -> Long?)? = null,
    val allowImplicitFeedbackCapture: Boolean = false,
    val wireSubslotBytes: Int = source.encoding.storageBytes,
    // Separate explicit authorization to lower master hardware gain before Play.
    // Null keeps the existing instrument-only lab path; never auto-unmute.
    val startupAttenuationCeilingDb: Double? = null,
    private val characterization: Wave2UsbCharacterizationGrant? = null,
    private val registerAdmission: Wave2UsbRegisterAdmission? = null,
    val compressedSelection: Wave2UsbCompressedSelection? = null,
    private val signedPlayout: Wave2UsbIndependentPlayout? = null,
) {
    private val consumed = AtomicBoolean(false)
    private val safety = volumeProbe?.let { Wave2LabVolumeEvidence(consent.deviceAddress, deviceKey, it) }
    val production: Boolean get() = registerAdmission != null
    /** Separate non-distributable native-codec qualification, not ordinary admission. */
    val nativeQualification: Boolean get() = signedPlayout != null && safety != null &&
        !production && characterization == null && independentClock == null &&
        startupAttenuationCeilingDb?.let { it.isFinite() && it <= 0.0 } == true &&
        compressedSelection?.let { it.nativeProjection && !it.metadataOnly && it.source == source &&
            signedPlayout.matches(consent, deviceKey, source, it.signature, wireSubslotBytes, serviceIntervalMicros) } == true
    fun matchesCadence(mode: String): Boolean = registerAdmission?.let {
        it.cadence.name == mode && (it.cadence == Wave2UsbExclusiveProfilePolicy.Cadence.IMPLICIT) == allowImplicitFeedbackCapture
    } ?: true
    fun matchesProductionDevice(key: String, id: Int, vid: Int, pid: Int): Boolean =
        registerAdmission?.let { it.deviceKey == key && it.usbDeviceId == id && it.vendorId == vid && it.productId == pid } ?: true
    val descriptorSha256: String? get() = characterization?.payload?.descriptorSha256 ?: registerAdmission?.descriptorSha256
    private val registerMonitor = AtomicReference<Wave2UsbRegisterVolumeMonitor?>(null)
    private data class ActiveVolume(val muteSupported: Boolean,
        val apply: (Wave2UacActiveVolume.Command) -> Wave2UacActiveVolume.Receipt?)
    private val activeVolume = AtomicReference<ActiveVolume?>(null)
    private val volumeCommand = AtomicReference<Wave2UacActiveVolume.Command?>(null)
    private val volumeMessage = AtomicReference<String?>(null)
    internal data class VolumeUi(val raw: Int, val pending: Boolean, val muteSupported: Boolean, val message: String?)
    internal fun volumeUi(now: Long): VolumeUi? {
        val control = activeVolume.get() ?: return null
        val raw = registerMonitor.get()?.observedRaw(now) ?: return null
        return if (current(now) && activeVolume.get() === control) VolumeUi(raw, volumeCommand.get() != null, control.muteSupported, volumeMessage.get()) else null
    }
    internal fun bindActiveVolume(muteSupported: Boolean,
        apply: (Wave2UacActiveVolume.Command) -> Wave2UacActiveVolume.Receipt?): Boolean =
        !revoked.get() && registerMonitor.get() != null && activeVolume.compareAndSet(null, ActiveVolume(muteSupported, apply))
    internal fun queueVolume(action: Wave2UacActiveVolume.Action, expectedRaw: Int, now: Long): Boolean {
        val control = activeVolume.get() ?: return false
        if (!current(now) || registerMonitor.get()?.observedRaw(now) != expectedRaw ||
            (!control.muteSupported && action in setOf(Wave2UacActiveVolume.Action.MUTE, Wave2UacActiveVolume.Action.UNMUTE))) return false
        val cmd = Wave2UacActiveVolume.Command(action, expectedRaw, now)
        if (!volumeCommand.compareAndSet(null, cmd)) return false
        if (!current(now)) { volumeCommand.compareAndSet(cmd, null); return false }
        return true
    }
    private val transport = AtomicReference<Wave2UsbTransportObservation?>(null)
    private val revoked = AtomicBoolean(false)
    private val interruption = AtomicReference<String?>(null)
    private val terminalPcm = AtomicReference<Wave2UsbTerminalPcmReceipt?>(null)
    internal fun observeTerminalPcm(receipt: Wave2UsbTerminalPcmReceipt) {
        // Only the terminal diagnostic from this one-shot entry; never live authority.
        if (revoked.get()) terminalPcm.compareAndSet(null, receipt)
    }
    internal fun terminalPcmSnapshot(): Wave2UsbTerminalPcmReceipt? =
        if (revoked.get()) terminalPcm.get() else null
    fun interruptionReason(): String? = interruption.get()
    fun interrupt(reason: String) {
        interruption.compareAndSet(null, reason)
        revoke()
    }
    internal fun observeTransport(accepted: Long, submitted: Long, completed: Long, pending: Int,
        positionUs: Long, atElapsedMs: Long, cadence: String) {
        val frame = source.channelCount * source.encoding.storageBytes
        if (!current(atElapsedMs) || frame <= 0 || completed < 0 || completed > submitted ||
            submitted > accepted || accepted % frame != 0L || submitted % frame != 0L ||
            completed % frame != 0L || pending !in 0..16 || positionUs < 0L ||
            (pending == 0) != (submitted == completed) || cadence !in setOf("EXPLICIT", "IMPLICIT", "SYNCHRONOUS", "ADAPTIVE")) return
        val previous = transport.get()
        if (previous != null && atElapsedMs >= previous.observedElapsedMs && atElapsedMs - previous.observedElapsedMs < 100L) return
        val value = Wave2UsbTransportObservation(source.sampleRateHz, source.channelCount,
            source.encoding.validBits, wireSubslotBytes * 8, accepted / frame, submitted / frame,
            completed / frame, pending, positionUs, atElapsedMs, cadence)
        while (!revoked.get()) {
            val old = transport.get()
            if (old != null && (value.observedElapsedMs < old.observedElapsedMs ||
                value.completedFrames < old.completedFrames || value.submittedFrames < old.submittedFrames ||
                value.acceptedFrames < old.acceptedFrames || value.positionUs < old.positionUs)) return
            if (transport.compareAndSet(old, value)) {
                if (revoked.get()) transport.compareAndSet(value, null)
                return
            }
        }
    }
    internal fun transportSnapshot(now: Long): Wave2UsbTransportObservation? =
        if (!current(now)) null else transport.get()?.takeIf {
            now >= it.observedElapsedMs && now - it.observedElapsedMs <= 1500L && !revoked.get()
        }?.let {
            val raw = registerMonitor.get()?.observedRaw(now)
            if (!current(now)) null else it.copy(registerRawQ88 = raw,
                volumeAuthority = if (production) "UAC_REGISTER_OPERATIONAL_ONLY"
                    else if (characterization != null) "OFFLINE_FIXTURE_PLUS_UAC_REGISTER"
                    else if (raw != null) "LIVE_INSTRUMENT_PLUS_UAC_REGISTER" else "LIVE_INSTRUMENT_ONLY")
        }
    val wireSpec get() = UsbLabPcmSpec(source.sampleRateHz, wireSubslotBytes,
        source.encoding.validBits, serviceIntervalMicros)
    fun consume(precision: Boolean = false) = consent.valid() && deviceKey.isNotBlank() &&
        (compressedSelection == null || (precision && compressedSelection.source == source &&
            (!compressedSelection.metadataOnly || production) && (!compressedSelection.nativeProjection || production || nativeQualification) &&
            (!compressedSelection.rawExact || (production && usesOperationalClock)))) &&
        (signedPlayout == null || nativeQualification) &&
        Wave2UsbPcmDirectGate.signatureMatchesEncoding(compressedSelection?.signature,source.encoding) &&
        (precision || source.encoding == Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE) &&
        Wave2UsbPcmDirectGate.wireLayoutMatches(source.encoding, wireSubslotBytes, source.encoding.validBits) &&
        source.channelCount in 1..2 && source.processorCount == 0 && source.validTrim &&
        (!source.hasTrim || (production && precision && usesOperationalClock)) &&
        source.playbackSpeedNumerator == 1 && source.playbackSpeedDenominator == 1 &&
        wireSpec.valid() &&
        (startupAttenuationCeilingDb == null || (startupAttenuationCeilingDb.isFinite() && startupAttenuationCeilingDb <= 0.0)) &&
        ((safety != null && characterization == null && registerAdmission == null) ||
            (safety == null && characterization != null && registerAdmission == null &&
                characterization.matches(consent, deviceKey, source, wireSubslotBytes, serviceIntervalMicros,
                    startupAttenuationCeilingDb) && usesOperationalClock) ||
            (safety == null && characterization == null && registerAdmission != null && usesOperationalClock &&
                registerAdmission.matches(consent, source, deviceKey, wireSubslotBytes, serviceIntervalMicros,
                    startupAttenuationCeilingDb))) && consumed.compareAndSet(false, true) &&
        (characterization?.claim(this) != false) && (registerAdmission?.claim(this) != false) &&
        (signedPlayout?.claim() != false)
    /** Check the exact raw occurrence before handing over the sole renderer. */
    fun matchesRawSource(mime: String?, encoding: Int, rate: Int, channels: Int,
        delay: Int, padding: Int): Boolean = mime == "audio/raw" &&
        compressedSelection == null && source.encoding.nativePaddingBytes == 0 &&
        encoding == source.encoding.media3Encoding && rate == source.sampleRateHz &&
        channels == source.channelCount && delay == source.encoderDelay && padding == source.encoderPadding && source.validTrim &&
        Wave2UsbPcmDirectGate.wireLayoutMatches(source.encoding, wireSubslotBytes, source.encoding.validBits)
    /** Instrument worker only; renderer consumes the cached observation. */
    fun refreshVolume(now: Long): Boolean = refreshVolume { now }
    fun refreshVolume(now: () -> Long): Boolean {
        if (revoked.get() || !consumed.get() ||
            (safety?.refresh(now) ?: (characterization?.current(now()) ?: (registerAdmission?.current(this) == true))) != true) {
            revoke(); return false
        }
        if (signedPlayout?.refresh(now) == false) { revoke(); return false }
        val cmd = volumeCommand.get()
        val monitor = registerMonitor.get()
        if (cmd != null) {
            val at = now()
            if (!current(at) || monitor == null) { revoke(); return false }
            if (at < cmd.issuedAt || at - cmd.issuedAt > 1000L) {
                volumeMessage.set("Gesto UAC expirado")
            } else {
                val result = runCatching { activeVolume.get()?.apply?.invoke(cmd) }.getOrNull()
                if (result == null || !current(now()) || !monitor.acceptVerified(result.raw, now())) {
                    revoke(); return false
                }
                volumeMessage.set(result.message)
                volumeCommand.compareAndSet(cmd, null)
                return current(now())
            }
            volumeCommand.compareAndSet(cmd, null)
        }
        if (monitor?.refresh(now) == false) { revoke(); return false }
        return preparationCurrent(now())
    }
    // A signed offline characterization authorizes only the controlled fixture's
    // preparation. The claimed UAC register monitor must be bound BEFORE any PCM.
    fun preparationCurrent(now: Long): Boolean = !revoked.get() && consumed.get() &&
        (safety?.current(now) ?: (characterization?.let { it.ownedBy(this) && it.current(now) }
            ?: (registerAdmission?.current(this) == true))) &&
        (registerMonitor.get()?.current(now) != false) && (signedPlayout?.positionUs(now) != null || signedPlayout == null)
    fun current(now: Long): Boolean = preparationCurrent(now) &&
        ((characterization == null && !production && signedPlayout == null) || registerMonitor.get() != null)
    /** Install only after startup attenuation and readback on the claimed handle. */
    fun bindRegisterMonitor(ceilingDb: Double, now: () -> Long, read: () -> Int?): Boolean {
        if (!preparationCurrent(now()) || startupAttenuationCeilingDb != ceilingDb) return false
        val monitor = Wave2UsbRegisterVolumeMonitor(ceilingDb, read)
        if (!monitor.refresh(now) || !preparationCurrent(now()) || !registerMonitor.compareAndSet(null, monitor)) {
            monitor.revoke(); revoke(); return false
        }
        return current(now())
    }
    val usesOperationalClock: Boolean get() = independentClock == null && signedPlayout == null
    internal val usesSignedPlayout: Boolean get() = signedPlayout != null
    private data class CorroboratedPlayout(val frames: Long, val atMs: Long)
    private val corroboratedPlayout = AtomicReference<CorroboratedPlayout?>(null)
    /** Diagnostic only; called after the output verifies the signed and host prefixes.
     * Raw signed cache remains private to admission/clock, not UI proof. */
    internal fun observeCorroboratedPlayout(frames: Long, now: Long) {
        val measured = signedPlayoutFrames(now) ?: return
        if (frames !in 0L..measured || now < 0L) return
        val next = CorroboratedPlayout(frames, now)
        while (!revoked.get()) {
            val old = corroboratedPlayout.get()
            if (old != null && (frames < old.frames || now < old.atMs)) return
            if (corroboratedPlayout.compareAndSet(old, next)) {
                if (revoked.get()) corroboratedPlayout.compareAndSet(next, null)
                return
            }
        }
    }
    internal fun independentPlayoutSnapshot(now: Long): Long? {
        if (signedPlayoutFrames(now) == null) return null
        val s = corroboratedPlayout.get() ?: return null
        if (now < s.atMs || now - s.atMs > 1500L || revoked.get()) return null
        val seconds = s.frames / source.sampleRateHz
        val rest = s.frames % source.sampleRateHz * 1_000_000L / source.sampleRateHz
        return if (seconds > (Long.MAX_VALUE - rest) / 1_000_000L || !current(now)) null else seconds * 1_000_000L + rest
    }
    internal fun signedPlayoutFrames(now: Long): Long? = if (current(now)) signedPlayout?.frames(now) else null
    fun preparationClock(now: Long): Long? = if (!preparationCurrent(now)) null else readIndependent(now)
    fun clock(now: Long): Long? = if (!current(now)) null else readIndependent(now)
    private fun readIndependent(now: Long): Long? = if (signedPlayout != null)
        signedPlayout.positionUs(now) else runCatching { independentClock?.invoke()?.takeIf { it >= 0L } }.getOrNull()
    fun revoke() { revoked.set(true); signedPlayout?.revoke(); corroboratedPlayout.set(null); volumeCommand.set(null); activeVolume.set(null); volumeMessage.set(null); transport.set(null); safety?.revoke(); characterization?.revoke(); registerAdmission?.revoke(); registerMonitor.get()?.revoke() }
}

/** Independently instrumented, one-shot playout clock. Only a trusted local
 * laboratory operator supplies the public key and exchange. The instrument must
 * measure AFTER the challenge and count frames from zero for this exact session.
 * Signatures authenticate assertions, not calibration or physical audibility.
 * No USBFS counter, wall-clock interpolation or feedback is used here. */
internal class Wave2UsbIndependentPlayout(
    private val context: Wave2Tier2OwnerRuntime.Context, private val deviceKey: String,
    private val source: Wave2UsbPcmInputContract, private val sourceSignature: String,
    private val subslot: Int, private val interval: Int,
    private val key: java.security.PublicKey,
    private val exchange: (Challenge) -> Response?,
) {
    internal data class Challenge(val context: Wave2Tier2OwnerRuntime.Context,
        val deviceKey: String, val rate: Int, val channels: Int, val encoding: String,
        val sourceSignature: String, val subslot: Int, val interval: Int,
        val sessionId: String, val sequence: Long, val nonce: ByteArray)
    internal data class Response(val playedFrames: Long, val signature: ByteArray)
    private data class Sample(val sequence: Long, val frames: Long, val started: Long, val positionUs: Long)
    private val sessionId = java.util.UUID.randomUUID().toString()
    private val random = java.security.SecureRandom()
    private val claimed = AtomicBoolean(false)
    private val revoked = AtomicBoolean(false)
    private val refreshing = AtomicBoolean(false)
    private val sample = AtomicReference<Sample?>(null)
    init {
        require(context.valid() && context.serviceSessionId.length <= 512 && context.deviceAddress.length <= 512)
        require(deviceKey.isNotBlank() && deviceKey.length <= 512 && sourceSignature.length in 1..128)
        require(source.sampleRateHz in 8000..384000 && source.channelCount in 1..2 && source.processorCount == 0 && !source.hasTrim)
        require(!sourceSignature.startsWith("rawcue:") && Wave2UsbPcmDirectGate.signatureMatchesEncoding(sourceSignature, source.encoding) &&
            Wave2UsbPcmDirectGate.wireLayoutMatches(source.encoding, subslot, source.encoding.validBits) && interval in 125..16000 && interval % 125 == 0)
        require(key is java.security.interfaces.ECPublicKey && key.params.curve.field.fieldSize == 256)
    }
    fun matches(c: Wave2Tier2OwnerRuntime.Context, device: String, pcm: Wave2UsbPcmInputContract,
        signature: String, width: Int, cadence: Int): Boolean = !revoked.get() && context == c && deviceKey == device &&
        source == pcm && sourceSignature == signature && subslot == width && interval == cadence
    /** Export only the reviewed, immutable scope before preflight. No key, nonce,
     * lease ID, signed evidence or activation is exported by this digest. */
    fun scopeSha256(): String? {
        if (revoked.get() || claimed.get()) return null
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(scopeBytes(
            Challenge(context,deviceKey,source.sampleRateHz,source.channelCount,source.encoding.name,
                sourceSignature,subslot,interval,sessionId,1L,ByteArray(32))))
        return digest.joinToString("") { "%02x".format(it.toInt() and 255) }
            .takeIf { !revoked.get() && !claimed.get() }
    }
    fun claim(): Boolean = !revoked.get() && claimed.compareAndSet(false,true) && !revoked.get()
    fun revoke() { revoked.set(true); sample.set(null) }
    private fun fail(): Boolean { revoke(); return false }
    /** Worker only; renderer reads cached samples, never blocks on the instrument. */
    fun refresh(now: () -> Long): Boolean {
        if (revoked.get() || !claimed.get() || !refreshing.compareAndSet(false,true)) return fail()
        try {
            val started = now()
            val previous = sample.get()
            if (started < 0 || previous?.let { started < it.started || started-it.started > MAX_AGE_MS || it.sequence == Long.MAX_VALUE } == true) return fail()
            val nonce = ByteArray(32).also(random::nextBytes)
            val challenge = Challenge(context,deviceKey,source.sampleRateHz,source.channelCount,source.encoding.name,
                sourceSignature,subslot,interval,sessionId,(previous?.sequence ?: 0L)+1L,nonce)
            val response = runCatching { exchange(challenge.copy(nonce=nonce.copyOf())) }.getOrNull() ?: return fail()
            val ended = now()
            if (revoked.get() || ended < started || ended-started > MAX_EXCHANGE_MS ||
                response.playedFrames < 0 || (previous == null && response.playedFrames != 0L) ||
                (previous != null && response.playedFrames < previous.frames) || response.signature.size !in 8..128) return fail()
            val valid = runCatching { java.security.Signature.getInstance("SHA256withECDSA").run {
                initVerify(key); update(signedBytes(challenge,response)); verify(response.signature.copyOf())
            } }.getOrDefault(false)
            val finished = now()
            val frames = response.playedFrames
            val seconds = frames / source.sampleRateHz
            val rest = frames % source.sampleRateHz * 1000000L / source.sampleRateHz
            if (!valid || revoked.get() || finished < ended || finished-started > MAX_EXCHANGE_MS ||
                previous?.let { finished-it.started > MAX_AGE_MS } == true || seconds > (Long.MAX_VALUE-rest)/1000000L) return fail()
            val next = Sample(challenge.sequence,frames,started,seconds*1000000L+rest)
            if (!sample.compareAndSet(previous,next) || revoked.get()) return fail()
            return true
        } finally { refreshing.set(false) }
    }
    private fun currentSample(now: Long): Sample? {
        if (revoked.get() || !claimed.get()) return null
        val value = sample.get() ?: return null
        if (now < value.started || now-value.started > MAX_AGE_MS) { revoke(); return null }
        return value.takeIf { !revoked.get() }
    }
    fun positionUs(now: Long): Long? = currentSample(now)?.positionUs
    // Preserve the signed integer count to the Media3 boundary. Its diagnostic
    // timestamp is still truncated; Media3 must not round that timestamp back to frames.
    fun frames(now: Long): Long? = currentSample(now)?.frames
    companion object {
        const val MAX_AGE_MS = 1500L
        const val MAX_EXCHANGE_MS = 250L
        /** Exact canonical big-endian DataOutput encoding. Separate domain from volume. */
        internal fun scopeBytes(c: Challenge): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            java.io.DataOutputStream(out).use { d ->
                d.writeUTF("Michi/Wave2/IndependentUsbPlayout/v1")
                with(c.context) { d.writeLong(ownerRevision); d.writeUTF(serviceSessionId); d.writeLong(mediaEpoch)
                    d.writeLong(routeGeneration); d.writeInt(deviceId); d.writeUTF(deviceAddress) }
                d.writeUTF(c.deviceKey); d.writeInt(c.rate); d.writeInt(c.channels); d.writeUTF(c.encoding)
                d.writeUTF(c.sourceSignature); d.writeInt(c.subslot); d.writeInt(c.interval)
            }
            return out.toByteArray()
        }
        internal fun challengeBytes(c: Challenge): ByteArray {
            require(c.nonce.size == 32)
            val out = java.io.ByteArrayOutputStream()
            java.io.DataOutputStream(out).use { d ->
                d.write(scopeBytes(c)); d.writeUTF(c.sessionId); d.writeLong(c.sequence); d.write(c.nonce)
            }
            return out.toByteArray()
        }
        internal fun signedBytes(c: Challenge, r: Response): ByteArray =
            challengeBytes(c) + java.nio.ByteBuffer.allocate(8).putLong(r.playedFrames).array()
    }
}

/** Host receipt only: source-domain frame counts, not DAC conversion or bit-perfect proof. */
data class Wave2UsbTransportObservation internal constructor(
    val sampleRateHz: Int, val channels: Int, val validBits: Int, val wireBits: Int,
    val acceptedFrames: Long, val submittedFrames: Long, val completedFrames: Long,
    val pendingOutUrbs: Int, val positionUs: Long, val observedElapsedMs: Long, val cadence: String,
    val registerRawQ88: Int? = null, val volumeAuthority: String = "UNAVAILABLE",
) {
    val authority get() = "HOST_USBFS_REAP_OPERATIONAL"
    val provesPhysicalDacPlayout get() = false
}

/** Operational register authority, not SPL evidence. IO only in refresh; current is lock-free. */
internal class Wave2UsbRegisterVolumeMonitor(ceilingDb: Double, private val read: () -> Int?) {
    private val ceiling = if (ceilingDb.isFinite() && ceilingDb in -127.99609375..0.0)
        kotlin.math.floor(ceilingDb * 256.0).toInt() else null
    private sealed interface State {
        data object Empty : State
        data object Revoked : State
        data class Observed(val raw: Int, val at: Long) : State
    }
    private val state = AtomicReference<State>(State.Empty)
    fun revoke() { state.set(State.Revoked) }
    fun current(now: Long): Boolean {
        while (true) {
            val old = state.get()
            if (old !is State.Observed) return false
            if (now >= old.at && now - old.at <= 1500L) return true
            if (state.compareAndSet(old, State.Revoked)) return false
        }
    }
    fun observedRaw(now: Long): Int? = if (!current(now)) null else (state.get() as? State.Observed)?.raw
    /** Only the serialized control worker may publish the verified transaction. */
    fun acceptVerified(raw: Int, now: Long): Boolean {
        val old = state.get() as? State.Observed ?: return false
        if (ceiling == null || raw !in -32768..ceiling || now < old.at || now - old.at > 1500L ||
            (now == old.at && raw != old.raw)) { revoke(); return false }
        return state.compareAndSet(old, State.Observed(raw, now)) && current(now)
    }
    fun refresh(now: () -> Long): Boolean {
        val old = state.get()
        if (old == State.Revoked) return false
        val start = now()
        if (start < 0L || (old is State.Observed && (start < old.at || start - old.at > 1500L))) {
            revoke(); return false
        }
        val raw = runCatching(read).getOrNull()
        val end = now()
        if (ceiling == null || raw == null || raw !in -32768..ceiling || end < start || end - start > 500L ||
            (old is State.Observed && (end - old.at > 1500L || (end == old.at && raw != old.raw)))) {
            revoke(); return false
        }
        if (!state.compareAndSet(old, State.Observed(raw, end))) { revoke(); return false }
        return current(end)
    }
}

/** Signed one-session characterization for a controlled NON-LISTENING fixture with an
 * independent fixed physical limiter. The operator must ensure the physical chain is
 * unchanged. No bundled key, default profile, persistent grant or physical SPL claim.
 * This is deliberately distinct from Wave2LabVolumeSafetyObservation. */
internal class Wave2UsbCharacterizationGrant private constructor(val payload: Payload) {
    internal data class Payload(
        val context: Wave2Tier2OwnerRuntime.Context, val deviceKey: String,
        val descriptorSha256: String, val fixtureId: String, val bindingNonce: String,
        val rate: Int, val channels: Int, val encoding: Int, val wireSubslot: Int,
        val intervalMicros: Int, val ceilingQ88: Int,
        val issuedElapsedMs: Long, val expiresElapsedMs: Long,
        val independentFixedLimiterAttested: Boolean, val nonListeningFixtureAttested: Boolean,
    )
    private val revoked = AtomicBoolean(false)
    private val owner = AtomicReference<Any?>(null)
    fun claim(value: Any) = !revoked.get() && owner.compareAndSet(null, value)
    fun ownedBy(value: Any) = owner.get() === value
    fun revoke() { revoked.set(true) }
    fun current(now: Long): Boolean {
        if (revoked.get()) return false
        if (now < payload.issuedElapsedMs || now >= payload.expiresElapsedMs) { revoke(); return false }
        return true
    }
    fun matches(context: Wave2Tier2OwnerRuntime.Context, key: String, source: Wave2UsbPcmInputContract,
        wireSubslot: Int, intervalMicros: Int, ceiling: Double?): Boolean = !revoked.get() &&
        payload.context == context && payload.deviceKey == key && source.sampleRateHz == payload.rate &&
        source.channelCount == payload.channels && source.encoding.media3Encoding == payload.encoding &&
        wireSubslot == payload.wireSubslot && intervalMicros == payload.intervalMicros &&
        ceiling == payload.ceilingQ88 / 256.0
    companion object {
        private const val MAX_LIFETIME_MS = 30 * 60 * 1000L
        internal fun bytes(p: Payload): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            java.io.DataOutputStream(out).use { d ->
                d.writeUTF("Michi/Wave2/OfflineUsbCharacterization/v1")
                with(p.context) { d.writeLong(ownerRevision); d.writeUTF(serviceSessionId); d.writeLong(mediaEpoch)
                    d.writeLong(routeGeneration); d.writeInt(deviceId); d.writeUTF(deviceAddress) }
                d.writeUTF(p.deviceKey); d.writeUTF(p.descriptorSha256); d.writeUTF(p.fixtureId); d.writeUTF(p.bindingNonce)
                d.writeInt(p.rate); d.writeInt(p.channels); d.writeInt(p.encoding); d.writeInt(p.wireSubslot)
                d.writeInt(p.intervalMicros); d.writeInt(p.ceilingQ88); d.writeLong(p.issuedElapsedMs); d.writeLong(p.expiresElapsedMs)
                d.writeBoolean(p.independentFixedLimiterAttested); d.writeBoolean(p.nonListeningFixtureAttested)
            }
            return out.toByteArray()
        }
        fun verify(p: Payload, signature: ByteArray, trustedKey: java.security.PublicKey, now: Long): Wave2UsbCharacterizationGrant? {
            if (trustedKey !is java.security.interfaces.ECPublicKey || trustedKey.params.curve.field.fieldSize != 256 ||
                signature.size !in 8..128 || !p.context.valid() || p.context.deviceAddress.length > 512 ||
                p.context.serviceSessionId.length > 512 || p.deviceKey.isBlank() || p.deviceKey.length > 512 ||
                !p.descriptorSha256.matches(Regex("[0-9a-f]{64}")) || p.fixtureId.isBlank() || p.fixtureId.length > 128 ||
                !p.bindingNonce.matches(Regex("[0-9a-f-]{36}")) ||
                p.rate !in 8000..384000 || p.channels !in 1..2 || p.wireSubslot !in 2..4 ||
                p.encoding !in setOf(2,21,22) || p.intervalMicros !in 125..16000 || p.intervalMicros % 125 != 0 ||
                p.ceilingQ88 !in -32767..0 || p.issuedElapsedMs < 0 || p.expiresElapsedMs <= p.issuedElapsedMs ||
                p.expiresElapsedMs - p.issuedElapsedMs > MAX_LIFETIME_MS || now < p.issuedElapsedMs || now >= p.expiresElapsedMs ||
                !p.independentFixedLimiterAttested || !p.nonListeningFixtureAttested) return null
            val valid = runCatching { java.security.Signature.getInstance("SHA256withECDSA").run {
                initVerify(trustedKey); update(bytes(p)); verify(signature.copyOf())
            } }.getOrDefault(false)
            return if (valid) Wave2UsbCharacterizationGrant(p) else null
        }
    }
}

/** Deployment only. Do not replace with a preference, DEBUG flag or user ticket.
 * Source wiring is reviewed independently of this release gate. */
internal object Wave2UsbProductionReleaseGate {
    fun approved(): Boolean = false
}

/** Build-scope admission only. Per-session permission, source/owner, attenuation,
 * claim, UAC monitor and explicit Play remain mandatory. No release override. */
internal object Wave2UsbSessionAdmissionPolicy {
    fun ordinaryOptIn(debug: Boolean, optIn: Boolean, legacyLab: Boolean,
        nativeQualification: Boolean, tier2Provision: Boolean): Boolean =
        debug && optIn && !legacyLab && !nativeQualification && !tier2Provision
}

/** One-shot authority for the future ordinary USBFS path. It authorizes a register
 * ceiling, never SPL or the physical output. The UI must confirm it explicitly;
 * there is no full-scale or no-FU alternative. All PCM requires a live UAC monitor. */
internal class Wave2UsbRegisterAdmission(
    private val context: Wave2Tier2OwnerRuntime.Context, private val source: Wave2UsbPcmInputContract,
    val deviceKey: String, val descriptorSha256: String, val wireSubslot: Int, val intervalMicros: Int,
    val vendorId: Int, val productId: Int, val usbDeviceId: Int,
    val cadence: Wave2UsbExclusiveProfilePolicy.Cadence,
    private val ordinaryRuntimeAllowed: () -> Boolean = { false },
) {
    // Initial engineering policy, NOT a safe SPL value; must be validated in G4.
    val ceilingDb = -40.0
    private val revoked = AtomicBoolean(false)
    private val owner = AtomicReference<Any?>(null)
    private fun runtimeAllowed(): Boolean = runCatching { ordinaryRuntimeAllowed() }.getOrDefault(false)
    fun matches(c: Wave2Tier2OwnerRuntime.Context, pcm: Wave2UsbPcmInputContract, key: String,
        subslot: Int, interval: Int, ceiling: Double?): Boolean = runtimeAllowed() &&
        !revoked.get() && c == context && pcm == source && key == deviceKey && subslot == wireSubslot &&
        interval == intervalMicros && ceiling == ceilingDb && descriptorSha256.matches(Regex("[0-9a-f]{64}"))
    /** Fresh descriptor scan may select another alternate/rate for an explicit
     * different occurrence, never a different DAC or new implicit ISO IN consent.
     * The old admission's revoked state is intentional; this compares identities only. */
    fun canReplace(previous: Wave2UsbRegisterAdmission, differentOccurrence: Boolean): Boolean =
        this !== previous && !revoked.get() && owner.get() == null &&
        context.ownerRevision == previous.context.ownerRevision && context.serviceSessionId == previous.context.serviceSessionId &&
        context.routeGeneration == previous.context.routeGeneration && context.deviceId == previous.context.deviceId &&
        context.deviceAddress == previous.context.deviceAddress && deviceKey == previous.deviceKey && usbDeviceId == previous.usbDeviceId &&
        vendorId == previous.vendorId && productId == previous.productId &&
        descriptorSha256 == previous.descriptorSha256 && ceilingDb == previous.ceilingDb &&
        (if (differentOccurrence) cadence != Wave2UsbExclusiveProfilePolicy.Cadence.IMPLICIT &&
            previous.cadence != Wave2UsbExclusiveProfilePolicy.Cadence.IMPLICIT
        else source == previous.source && cadence == previous.cadence && wireSubslot == previous.wireSubslot &&
            intervalMicros == previous.intervalMicros)
    fun claim(entry: Any): Boolean {
        if (!runtimeAllowed() || revoked.get() || !owner.compareAndSet(null, entry)) return false
        if (!current(entry)) { revoke(); return false }
        return true
    }
    fun current(entry: Any): Boolean = runtimeAllowed() && !revoked.get() && owner.get() === entry
    fun revoke() { revoked.set(true) }
}

/** Per-handoff state shared by Main and the playback thread. CLEAN means no
 * renderer swap was attempted and every opened USB resource was reclaimed.
 * A timeout may cancel a queued command, never a command already executing. */
internal class Wave2UsbHandoffAttempt {
    private enum class State { NOT_QUEUED, QUEUED, RUNNING, SWAP_ATTEMPTED, CLEAN, UNCERTAIN }
    private val state = AtomicReference(State.NOT_QUEUED)
    fun queue(): Boolean = state.compareAndSet(State.NOT_QUEUED, State.QUEUED)
    fun begin(): Boolean = state.compareAndSet(State.QUEUED, State.RUNNING)
    fun beginSwap(): Boolean = state.compareAndSet(State.RUNNING, State.SWAP_ATTEMPTED)
    fun finishBeforeSwap(clean: Boolean) {
        state.compareAndSet(State.RUNNING, if (clean) State.CLEAN else State.UNCERTAIN)
    }
    fun cancelBeforeExecution() {
        if (!state.compareAndSet(State.NOT_QUEUED, State.CLEAN))
            state.compareAndSet(State.QUEUED, State.CLEAN)
    }
    fun cleanWithoutSwap(): Boolean = state.get() == State.CLEAN
}
