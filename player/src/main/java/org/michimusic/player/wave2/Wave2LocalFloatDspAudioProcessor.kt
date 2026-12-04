package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

/** Local headphone bus, AFTER RTP. Keeps the negotiated sink format invariant.
 * Optional negotiated SRC changes rate only during configure/flush, before final quantization.
 * The existing PEQ and crossfeed instances are the only filters; neither is
 * separately installed in Media3. No float conversion on a revoked/bypass route.
 * PCM32 with the service upstream uses a private Double bus and one final integer rounding.
 */
@OptIn(UnstableApi::class)
class Wave2LocalFloatDspAudioProcessor(
    private val peq: BaseAudioProcessor,
    private val crossfeed: BaseAudioProcessor,
    private val captureAuthority: () -> Authority?,
    private val processedByChild: () -> Boolean,
    private val resetChildState: () -> Unit,
    seed: Long,
    private val elapsedNanos: () -> Long = System::nanoTime,
    private val upstream: Wave2LocalDspUpstream? = null,
    private val captureRendererPeriod: () -> RendererPeriod? = { null },
    private val authorizeRendererSource: ((Any, Any) -> Boolean)? = null,
    private val suppressChildEvidence: () -> Unit = {},
) : BaseAudioProcessor() {
    /** Main-thread analytics binding for a specific service occurrence.
     * periodId must be the complete MediaPeriodId, not just its periodUid. */
    data class RendererPeriod(val sessionId: String, val mediaEpoch: Long, val periodId: Any)
    data class Authority(val ownerRevision: Long, val sessionId: String, val mediaEpoch: Long,
        val routeGeneration: Long, val routeId: Int, val observedAtMs: Long,
        val profileRevision: Long, val dither: Boolean, val srcTargetHz: Int = 0) {
        fun samePlayback(other: Authority) = ownerRevision == other.ownerRevision &&
            sessionId == other.sessionId && mediaEpoch == other.mediaEpoch &&
            routeGeneration == other.routeGeneration && routeId == other.routeId && observedAtMs == other.observedAtMs
    }
    /** Only a completed local integer output buffer proves final quantization. */
    data class QuantizationReceipt(val authority: Authority, val targetBits: Int,
        val frames: Long, val overRangeSamples: Long, val observedAtNanos: Long) {
        val ditherApplied: Boolean get() = targetBits in setOf(16, 24) && authority.dither
    }
    /** Published only once the entire local bus accepts the output, not merely when a child runs. */
    data class CrossfeedReceipt(val authority: Authority, val frames: Long,
        val targetAmount: Double, val endAmount: Double, val sampleRateHz: Int, val observedAtNanos: Long) {
        val settled: Boolean get() = kotlin.math.abs(targetAmount - endAmount) <= 0.0001
    }
    data class SrcReceipt(val authority: Authority, val inputRateHz: Int, val outputRateHz: Int,
        val outputFrames: Long, val observedAtNanos: Long,
        val pcmEncoding: Int, val pcm32SaturatedSamples: Long)
    private data class SrcBinding(val ownerRevision: Long, val sessionId: String,
        val routeGeneration: Long, val routeId: Int, val target: Int) {
        fun matches(a: Authority?) = a != null && a.ownerRevision == ownerRevision &&
            a.sessionId == sessionId && a.routeGeneration == routeGeneration && a.routeId == routeId && a.srcTargetHz == target
    }
    /** Format-changing processing cannot fall back to source bytes in an already negotiated sink. */
    open class SrcOutputFailure(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
    class SrcAuthorizationRevoked : SrcOutputFailure("Local SRC authorization revoked; reconfigure output")
    class LocalGainAuthorizationRevoked : SrcOutputFailure("Local PCM gain/route changed; reconfigure output")
    private val evidenceLock = Any()
    private var evidenceEpoch = 0L
    private var observationActive = false
    private var evidence: QuantizationReceipt? = null
    private var crossfeedEvidence: CrossfeedReceipt? = null
    private var srcEvidence: SrcReceipt? = null
    private var pendingSrc: SrcBinding? = null
    private var activeSrc: SrcBinding? = null
    private var src: Wave2OptionalPcmSrcAudioProcessor? = null
    private var activeOutputFormat: AudioProcessor.AudioFormat? = null
    fun currentSrcReceipt(): SrcReceipt? {
        if (!rendererEvidenceAllowed()) return null
        val candidate = synchronized(evidenceLock) { if (observationActive) srcEvidence else null } ?: return null
        if (elapsedNanos() - candidate.observedAtNanos !in 0L..2_000_000_000L ||
            captureAuthority() != candidate.authority) return null
        return synchronized(evidenceLock) { candidate.takeIf { observationActive && srcEvidence === candidate } }
    }
    private fun requireSrcAuthority(authority: Authority?) {
        if (activeSrc?.matches(authority) == false) {
            invalidateQuantizationEvidence()
            throw SrcAuthorizationRevoked()
        }
    }

    fun setObservationActive(active: Boolean) = synchronized(evidenceLock) {
        if (observationActive != active) {
            observationActive = active
            evidenceEpoch++
            evidence = null
            crossfeedEvidence = null
            srcEvidence = null
        }
    }
    fun invalidateQuantizationEvidence() = synchronized(evidenceLock) {
        evidenceEpoch++
        evidence = null
        crossfeedEvidence = null
        srcEvidence = null
    }
    fun currentQuantizationReceipt(): QuantizationReceipt? {
        if (!rendererEvidenceAllowed()) return null
        val candidate = synchronized(evidenceLock) { if (observationActive) evidence else null } ?: return null
        val now = elapsedNanos()
        if (now - candidate.observedAtNanos !in 0L..2_000_000_000L || captureAuthority() != candidate.authority) return null
        return synchronized(evidenceLock) { candidate.takeIf { observationActive && evidence === candidate } }
    }
    fun currentCrossfeedReceipt(): CrossfeedReceipt? {
        if (!rendererEvidenceAllowed()) return null
        val candidate = synchronized(evidenceLock) { if (observationActive) crossfeedEvidence else null } ?: return null
        val now = elapsedNanos()
        if (now - candidate.observedAtNanos !in 0L..2_000_000_000L || captureAuthority() != candidate.authority) return null
        return synchronized(evidenceLock) { candidate.takeIf { observationActive && crossfeedEvidence === candidate } }
    }
    private fun publishCompletedBuffer(epoch: Long, renderAuthority: Authority, frames: Long,
        bits: Int?, over: Long, mix: Wave2CrossfeedAudioProcessor.BufferMix?, childFrames: Long = frames) {
        val authority = receiptAuthority(renderAuthority) ?: return
        val time = elapsedNanos()
        synchronized(evidenceLock) {
            if (!observationActive || epoch != evidenceEpoch) return
            val previous = evidence?.takeIf { it.authority == authority && it.targetBits == bits }
            evidence = bits?.let { QuantizationReceipt(authority, it,
                Math.addExact(previous?.frames ?: 0L, frames),
                Math.addExact(previous?.overRangeSamples ?: 0L, over), time) }
            val old = crossfeedEvidence?.takeIf { it.authority == authority &&
                mix != null && it.targetAmount == mix.targetAmount && it.sampleRateHz == mix.sampleRateHz }
            crossfeedEvidence = mix?.let { CrossfeedReceipt(authority,
                Math.addExact(old?.frames ?: 0L, childFrames), it.targetAmount, it.endAmount, it.sampleRateHz, time) }
        }
    }
    private val seeds = Random(seed)
    private var activeFormat: AudioProcessor.AudioFormat? = null
    private var quantizer: Wave2FinalPcmQuantizer? = null
    private var ditherForBuffer = false
    private var previousAuthority: Authority? = null
    private var rendererBoundaryDrain = false
    private var rendererContinuityEligible = false
    private var processingPeriod: Any? = null
    private var previousPeriod: RendererPeriod? = null
    private var boundaryPredecessor: Any? = null
    private var boundarySuccessor: Any? = null
    private data class SrcCarry(val successor: Authority, val period: RendererPeriod,
        val deferredFrames: Long, val mixedFrames: Long)
    private var srcCarry: SrcCarry? = null
    private var carryDrained = false
    private var mixedHistoryFrames = 0L
    private var committedCarryPeriod: RendererPeriod? = null
    private fun sameSrcContract(a: Authority, b: Authority) = a.ownerRevision == b.ownerRevision &&
        a.sessionId == b.sessionId && a.routeId > 0 && a.routeId == b.routeId &&
        a.routeGeneration == b.routeGeneration && a.srcTargetHz == b.srcTargetHz &&
        a.profileRevision == b.profileRevision && a.dither == b.dither
    private fun sameSuccessor(a: Authority, b: Authority) = sameSrcContract(a, b) && a.mediaEpoch == b.mediaEpoch
    /** Called from the precision sink on the playback thread after the last
     * output buffer of a content occurrence is consumed by Media3. */
    private data class SourceScope(val period: Any, val key: Any, val serial: Long)
    private var serial = 0L
    private var announcedScope: SourceScope? = null
    @Volatile private var acceptedScope: SourceScope? = null
    @JvmOverloads fun setRendererProcessingPeriod(id: Any?, sourceKey: Any? = null) {
        processingPeriod = id
        val prior = announcedScope
        announcedScope = if (authorizeRendererSource == null || id == null || sourceKey == null) null
            else if (prior?.period == id && prior.key == sourceKey) prior
            else SourceScope(id, sourceKey, Math.addExact(serial, 1L).also { serial = it })
    }
    fun commitRendererGainSource(periodId: Any?, sourceKey: Any?) {
        if (processingPeriod != periodId || announcedScope?.key != sourceKey) setRendererProcessingPeriod(periodId, sourceKey)
        val next = announcedScope
        if (acceptedScope != next) invalidateQuantizationEvidence()
        acceptedScope = next
        upstream?.selectRendererGain(periodId, sourceKey)
    }
    // This epoch is render-local and never exported in a receipt. Main may advance
    // before or after this PCM without changing its processing contract.
    private fun processingAuthority(successor: Boolean = false): Authority? {
        val raw = captureAuthority() ?: return null
        val scope = if (successor) announcedScope else acceptedScope
        if (scope == null) return raw
        if (authorizeRendererSource?.invoke(scope.period, scope.key) != true) return if (activeSrc == null) raw else null
        return raw.copy(mediaEpoch = scope.serial)
    }
    private fun boundPeriod(authority: Authority, successor: Boolean = false): RendererPeriod? {
        val scope = if (successor) announcedScope else acceptedScope
        if (scope != null) return RendererPeriod(authority.sessionId, scope.serial, scope.period)
            .takeIf { authority.mediaEpoch == scope.serial }
        return captureRendererPeriod()?.takeIf {
            it.sessionId == authority.sessionId && it.mediaEpoch == authority.mediaEpoch && it.periodId == processingPeriod
        }
    }
    private fun carryStillCurrent(carry: SrcCarry, now: Authority?): Boolean = now != null &&
        sameSuccessor(carry.successor, now) && boundPeriod(now, successor = true) == carry.period &&
        (authorizeRendererSource == null || acceptedScope?.let { authorizeRendererSource?.invoke(it.period, it.key) } == true)
    // This method may be used by evidence readers on Main. It never changes DSP state.
    fun rendererEvidenceAllowed(): Boolean {
        val scope = acceptedScope ?: return true
        val actual = captureRendererPeriod() ?: return false
        return actual.periodId == scope.period && authorizeRendererSource?.invoke(scope.period, scope.key) == true && acceptedScope === scope && captureRendererPeriod() == actual
    }
    private fun receiptAuthority(render: Authority): Authority? {
        val scope = acceptedScope ?: return render.takeIf { captureAuthority() == it }
        if (render.mediaEpoch != scope.serial || !rendererEvidenceAllowed()) return null
        val raw = captureAuthority() ?: return null
        return raw.takeIf { it.copy(mediaEpoch = scope.serial) == render && acceptedScope === scope &&
            captureRendererPeriod()?.let { p -> p.periodId == scope.period && p.sessionId == it.sessionId && p.mediaEpoch == it.mediaEpoch } == true && rendererEvidenceAllowed() }
    }
    private fun suppressUnboundEvidence() {
        if (!rendererEvidenceAllowed()) { invalidateQuantizationEvidence(); suppressChildEvidence() }
    }
    @JvmOverloads fun markRendererSourceBoundary(continuityEligible: Boolean = false,
        predecessor: Any? = null, successor: Any? = null) {
        // A second boundary before consuming the first is not evidence of adjacency.
        if (srcCarry != null || rendererBoundaryDrain) throw SrcAuthorizationRevoked()
        rendererBoundaryDrain = true
        rendererContinuityEligible = continuityEligible && predecessor != null && successor != null && predecessor != successor
        boundaryPredecessor = predecessor; boundarySuccessor = successor
    }
    fun discardRendererSourceBoundary() {
        rendererBoundaryDrain = false
        rendererContinuityEligible = false
        srcCarry = null; carryDrained = false; mixedHistoryFrames = 0L; committedCarryPeriod = null
        previousPeriod = null; boundaryPredecessor = null; boundarySuccessor = null
        announcedScope = null; acceptedScope = null; processingPeriod = null
    }
    /** Only the generated sink's timing-resync drain may arm this transaction.
     * Only identical PCM geometry/output reuse, never hardware-output change,
     * parameter drain or seek. */
    fun armRendererTimestampContinuity(): Boolean {
        val now = processingAuthority(successor = true)
        val existing = srcCarry
        if (existing != null) {
            if (!carryStillCurrent(existing, now)) throw SrcAuthorizationRevoked()
            return true // nonblocking output drain can retry this entry
        }
        val prior = previousAuthority ?: return false
        if (authorizeRendererSource != null && (acceptedScope?.let { authorizeRendererSource?.invoke(it.period, it.key) } != true || announcedScope == null)) return false
        if (!rendererBoundaryDrain || !rendererContinuityEligible || now == null ||
            prior.mediaEpoch == Long.MAX_VALUE || now.mediaEpoch != prior.mediaEpoch + 1L ||
            !sameSrcContract(prior, now) || activeSrc?.matches(now) != true ||
            pendingSrc != activeSrc) return false
        val old = previousPeriod ?: return false
        val next = boundPeriod(now, successor = true) ?: return false
        if (old.sessionId != prior.sessionId || old.mediaEpoch != prior.mediaEpoch ||
            old.periodId != boundaryPredecessor || next.periodId != boundarySuccessor) return false
        val window = src?.continuityWindow() ?: return false
        srcCarry = SrcCarry(now, next, window.first, window.second)
        carryDrained = false
        invalidateQuantizationEvidence()
        return true
    }
    fun requireNoRendererCarry() { if (srcCarry != null) throw SrcAuthorizationRevoked() }
    fun rendererCarryDeferredUs(): Long = srcCarry?.let {
        Math.multiplyExact(it.deferredFrames, 1_000_000L) / checkNotNull(activeSrc).target
    } ?: 0L
    fun rendererCarryMixedFrames(): Long = srcCarry?.mixedFrames ?: 0L
    private fun suppressMixedOutput(frames: Long): Boolean {
        if (mixedHistoryFrames <= 0 || frames <= 0) return false
        mixedHistoryFrames = (mixedHistoryFrames - frames).coerceAtLeast(0L)
        if (mixedHistoryFrames == 0L) committedCarryPeriod = null
        invalidateQuantizationEvidence()
        return true
    }
    private var scratch = ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (inputAudioFormat.channelCount !in 1..8 || inputAudioFormat.sampleRate !in 8_000..384_000 ||
            encoding !in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        // Media3 may configure the next stream before the previous stream drains.
        // Do not mutate the child filter banks until the outer flush commits format.
        upstream?.configure(inputAudioFormat)
        val authority = captureAuthority()
        val target = authority?.srcTargetHz ?: 0
        pendingSrc = if (authority != null && target in setOf(44100, 48000, 88200, 96000, 176400, 192000) &&
            target != inputAudioFormat.sampleRate && inputAudioFormat.sampleRate <= 192000) {
            SrcBinding(authority.ownerRevision, authority.sessionId, authority.routeGeneration,
                authority.routeId, target)
        } else null
        return if (pendingSrc == null) inputAudioFormat else
            AudioProcessor.AudioFormat(target, inputAudioFormat.channelCount, encoding)
    }
    override fun onFlush() {
        val carry = srcCarry
        val now = if (carry != null) processingAuthority(successor = true) else null
        val preserve = carry != null && carryDrained && carryStillCurrent(carry, now) &&
            activeFormat == inputAudioFormat && pendingSrc == activeSrc && src != null
        if (carry != null && !preserve) {
            discardRendererSourceBoundary(); src?.reset(); invalidateQuantizationEvidence()
            throw SrcAuthorizationRevoked()
        }
        rendererBoundaryDrain = false
        rendererContinuityEligible = false
        srcCarry = null; carryDrained = false
        boundaryPredecessor = null; boundarySuccessor = null
        mixedHistoryFrames = if (preserve) checkNotNull(carry).mixedFrames else 0L
        committedCarryPeriod = if (preserve) checkNotNull(carry).period else null
        if (authorizeRendererSource != null) acceptedScope = if (preserve) announcedScope else null
        invalidateQuantizationEvidence()
        val format = inputAudioFormat
        if (format.sampleRate <= 0 || format.channelCount <= 0) return
        activeSrc = pendingSrc
        val outputFormat = activeSrc?.let { AudioProcessor.AudioFormat(it.target, format.channelCount, format.encoding) } ?: format
        if (activeFormat != format || activeOutputFormat != outputFormat) {
            val bits = when (format.encoding) { C.ENCODING_PCM_16BIT -> 16; C.ENCODING_PCM_24BIT -> 24; else -> 0 }
            val internalFormat = if (bits == 0) format else
                AudioProcessor.AudioFormat(format.sampleRate, format.channelCount, C.ENCODING_PCM_FLOAT)
            check(peq.configure(internalFormat) == internalFormat && crossfeed.configure(internalFormat) == internalFormat)
            src?.reset()
            src = activeSrc?.let { binding -> Wave2OptionalPcmSrcAudioProcessor(binding.target, preserveInt32 = true).also {
                check(it.configure(internalFormat) == AudioProcessor.AudioFormat(binding.target,
                    format.channelCount, if (format.encoding == C.ENCODING_PCM_32BIT) C.ENCODING_PCM_32BIT else C.ENCODING_PCM_FLOAT))
            } }
            quantizer?.reset()
            quantizer = if (bits == 0) null else Wave2FinalPcmQuantizer(bits,
                seeds.nextLong().let { if (it == 0L) 1L else it }, { ditherForBuffer }).also {
                val quantizerInput = AudioProcessor.AudioFormat(outputFormat.sampleRate,
                    format.channelCount, C.ENCODING_PCM_FLOAT)
                check(it.configure(quantizerInput) == outputFormat)
            }
            activeFormat = format
            activeOutputFormat = outputFormat
        }
        // Child gain/IIR state remains per-occurrence. The SRC consumes the
        // already processed PCM; keeping its history is safe even if the last
        // predecessor buffer used PEQ/crossfeed. No new samples are synthesized
        // by the child reset, and no predecessor child receipt survives it.
        upstream?.flush()
        peq.flush(); crossfeed.flush(); if (!preserve) src?.flush(); quantizer?.flush()
        previousAuthority = if (preserve) now else null
        previousPeriod = if (preserve) checkNotNull(carry).period else null
    }
    override fun onReset() {
        discardRendererSourceBoundary()
        invalidateQuantizationEvidence()
        upstream?.reset()
        peq.reset(); crossfeed.reset(); quantizer?.reset()
        processingPeriod = null
        announcedScope = null; acceptedScope = null
        src?.reset(); src = null; pendingSrc = null; activeSrc = null; activeOutputFormat = null
        quantizer = null; activeFormat = null; previousAuthority = null
        scratch = ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN)
    }
    private fun copyOriginal(input: ByteBuffer) {
        invalidateQuantizationEvidence()
        val bytes = input.remaining()
        val legacy = upstream?.legacy(input) ?: input
        check(legacy.remaining() == bytes)
        val out = replaceOutputBuffer(bytes)
        out.put(legacy); out.flip()
    }
    private fun abandon(input: ByteBuffer) {
        resetChildState()
        if (upstream != null) { upstream.invalidate(); invalidateQuantizationEvidence(); throw LocalGainAuthorizationRevoked() }
        if (activeSrc != null) { invalidateQuantizationEvidence(); throw SrcAuthorizationRevoked() }
        previousAuthority = null
        copyOriginal(input)
    }
    override fun queueInput(inputBuffer: ByteBuffer) {
        try {
            processInput(inputBuffer)
            suppressUnboundEvidence()
        } catch (error: RuntimeException) {
            invalidateQuantizationEvidence()
            upstream?.invalidate()
            if ((activeSrc != null || upstream != null) && error !is SrcOutputFailure) throw SrcOutputFailure("Local PCM processing failed", error)
            throw error // do not conceal a renderer failure or claim previous PCM
        }
    }
    private fun processInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        // An armed handoff snapshots the actual SRC lookahead. If an upstream
        // processor still offers PCM, the snapshot cannot describe the drain.
        requireNoRendererCarry()
        val encoding = inputAudioFormat.encoding
        val sampleBytes = when (encoding) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; else -> 4 }
        val bytes = inputBuffer.remaining()
        check(inputAudioFormat.channelCount in 1..8 && bytes % (sampleBytes * inputAudioFormat.channelCount) == 0 && bytes <= 16 * 1024 * 1024)
        val epoch = synchronized(evidenceLock) { evidenceEpoch }
        val authority = processingAuthority()
        requireSrcAuthority(authority)
        if (authority == null) {
            if (upstream != null) {
                if (previousAuthority != null) resetChildState()
                previousAuthority = null
                copyOriginal(inputBuffer)
            } else if (previousAuthority != null) abandon(inputBuffer) else copyOriginal(inputBuffer)
            return
        }
        if (mixedHistoryFrames > 0 && boundPeriod(authority) != committedCarryPeriod) throw SrcAuthorizationRevoked()
        val previous = previousAuthority
        if (src != null && previous != null &&
            (previous.mediaEpoch != authority.mediaEpoch || previous.profileRevision != authority.profileRevision ||
                previous.dither != authority.dither)) {
            invalidateQuantizationEvidence()
            throw SrcAuthorizationRevoked()
        }
        if (previousAuthority?.samePlayback(authority) == false) {
            resetChildState()
            // A new occurrence without flush must not inherit old sinc history.
            if (src != null && previousAuthority?.mediaEpoch != authority.mediaEpoch) {
                invalidateQuantizationEvidence(); throw SrcAuthorizationRevoked()
            }
        }
        previousAuthority = authority
        previousPeriod = boundPeriod(authority)
        if (encoding == C.ENCODING_PCM_32BIT && upstream != null) {
            processLocalDouble(inputBuffer, authority, epoch, bytes)
            return
        }
        val q = quantizer
        // Standalone legacy fixtures without an upstream retain their original contract.
        val floatGainPath = upstream != null && encoding != C.ENCODING_PCM_32BIT
        val original = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val source = if (upstream != null && !floatGainPath) upstream.legacy(original).order(ByteOrder.LITTLE_ENDIAN) else original
        val internalBytes = if (q != null) bytes / sampleBytes * 4 else bytes
        check(internalBytes <= 16 * 1024 * 1024) { "Unbounded local DSP buffer" }
        val staged = if (q == null && !floatGainPath) source else {
            if (scratch.capacity() < internalBytes) scratch = ByteBuffer.allocateDirect(internalBytes).order(ByteOrder.LITTLE_ENDIAN)
            scratch.clear()
            while (source.hasRemaining()) {
                val value = if (encoding == C.ENCODING_PCM_FLOAT) source.float else if (sampleBytes == 2) source.short.toInt() / 32768f else {
                    val low = source.get().toInt() and 255
                    val mid = source.get().toInt() and 255
                    val high = source.get().toInt()
                    ((high shl 16) or (mid shl 8) or low) / 8388608f
                }
                scratch.putFloat(value)
            }
            scratch.flip(); scratch
        }
        val gain = if (floatGainPath) {
            upstream!!.observeLocalInput(bytes)
            upstream.localFloat(staged, inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        } else null
        peq.queueInput(staged)
        val equalized = peq.getOutput()
        check(!staged.hasRemaining() && equalized.remaining() == internalBytes) { "PEQ changed frame count" }
        crossfeed.queueInput(equalized)
        val processed = crossfeed.getOutput()
        check(!equalized.hasRemaining() && processed.remaining() == internalBytes) { "Crossfeed changed frame count" }
        // Control/route revocation mid-buffer must discard private DSP output and
        // its receipts, rather than return a mixture of the old and new route.
        if (processingAuthority() != authority) { abandon(inputBuffer); return }
        if (!processedByChild() && src == null && gain?.changed != true) {
            // Unity gain must not introduce dither or a second execution of ReplayGain.
            if (gain != null && (!gain.isCurrent() || !gain.commit() || processingAuthority() != authority)) {
                abandon(inputBuffer); return
            }
            if (upstream != null) {
                invalidateQuantizationEvidence()
                val out = replaceOutputBuffer(bytes)
                // The PCM32 legacy path may already have applied gain/mute.
                out.put(if (floatGainPath) inputBuffer.duplicate() else processed); out.flip()
                if (processingAuthority() != authority) { out.limit(0); abandon(inputBuffer); return }
                inputBuffer.position(inputBuffer.limit()); return
            }
            copyOriginal(inputBuffer); return
        }
        val converted = src?.let { adapter ->
            adapter.queueInput(processed)
            check(!processed.hasRemaining()) { "SRC did not consume complete input" }
            adapter.getOutput()
        } ?: processed
        if (src != null && processingAuthority() != authority) { abandon(inputBuffer); return }
        if (!converted.hasRemaining()) {
            if (gain != null && (!gain.isCurrent() || !gain.commit() || processingAuthority() != authority)) { abandon(inputBuffer); return }
            inputBuffer.position(inputBuffer.limit())
            return // SRC may retain a bounded lookahead until a subsequent input or EOS.
        }
        val expectedBytes = if (q == null) converted.remaining() else converted.remaining() / 4 * sampleBytes
        val oldOver = q?.currentEvidence()?.overRangeSamples ?: 0L
        val final = if (q == null) converted else {
            ditherForBuffer = authority.dither
            q.queueInput(converted)
            val result = q.getOutput()
            check(!converted.hasRemaining() && result.remaining() == expectedBytes) { "Quantizer changed frame count" }
            result
        }
        if (processingAuthority() != authority || gain?.isCurrent() == false) { abandon(inputBuffer); return }
        val out = replaceOutputBuffer(expectedBytes)
        out.put(final); out.flip()
        if (gain != null && !gain.commit()) { out.position(0); out.limit(0); abandon(inputBuffer); return }
        val quantized = q?.let { checkNotNull(it.currentEvidence()) }
        val mix = (crossfeed as? Wave2CrossfeedAudioProcessor)?.lastBufferMix
        if (processingAuthority() == authority && gain?.isCurrent() != false) {
            val outputFrames = (expectedBytes / (sampleBytes * inputAudioFormat.channelCount)).toLong()
            val inputFrames = (bytes / (sampleBytes * inputAudioFormat.channelCount)).toLong()
            if (!suppressMixedOutput(outputFrames)) {
                publishCompletedBuffer(epoch, authority, outputFrames,
                    quantized?.targetBits, (quantized?.overRangeSamples ?: 0L) - oldOver, mix, inputFrames)
                publishSrc(epoch, authority, outputFrames)
            }
        } else {
            invalidateQuantizationEvidence()
            out.position(0); out.limit(0)
            if (upstream != null || src != null) { abandon(inputBuffer); return }
            copyOriginal(inputBuffer); return
        }
        inputBuffer.position(inputBuffer.limit())
    }
    /** PCM32 local path: only the final PCM32 write rounds. The same PEQ and
     * crossfeed banks process Double scratch, never a synthetic Media3 encoding. */
    private fun processLocalDouble(input: ByteBuffer, authority: Authority, epoch: Long, bytes: Int) {
        val producer = checkNotNull(upstream)
        val eq = peq as? Wave2DoublePcmStage ?: error("PEQ lacks private Double path")
        val cf = crossfeed as? Wave2DoublePcmStage ?: error("Crossfeed lacks private Double path")
        val width = 4 * inputAudioFormat.channelCount
        val size = Math.multiplyExact(bytes, 2)
        check(size <= 16 * 1024 * 1024) { "Unbounded Double DSP buffer" }
        if (scratch.capacity() < size) scratch = ByteBuffer.allocateDirect(size).order(ByteOrder.LITTLE_ENDIAN)
        scratch.clear()
        val original = input.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        while (original.hasRemaining()) scratch.putDouble(original.int / 2_147_483_648.0)
        scratch.flip()
        producer.observeLocalInput(bytes)
        val gain = producer.localDouble(scratch, inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        eq.queueLocalDouble(scratch)
        val equalized = peq.getOutput()
        check(!scratch.hasRemaining() && equalized.remaining() == size)
        cf.queueLocalDouble(equalized)
        val processed = crossfeed.getOutput().order(ByteOrder.LITTLE_ENDIAN)
        check(!equalized.hasRemaining() && processed.remaining() == size)
        fun current() = processingAuthority() == authority && gain.isCurrent()
        if (!current()) { abandon(input); return }
        val adapter = src
        val transparent = !gain.changed && !processedByChild() && adapter == null
        var saturated = 0L
        val final = if (adapter != null) {
            adapter.queueLocalDouble(processed)
            check(!processed.hasRemaining())
            saturated = adapter.lastOutputSaturatedSamples
            adapter.getOutput()
        } else if (transparent) input.duplicate() else {
            // Quantize into private scratch first. No dither is claimed for 32-bit PCM.
            scratch.clear()
            while (processed.hasRemaining()) {
                val value = processed.double
                check(value.isFinite()) { "Non-finite PCM32 at final quantization" }
                val rounded = Math.round(value * 2_147_483_648.0)
                val clamped = rounded.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                if (rounded != clamped) saturated++
                scratch.putInt(clamped.toInt())
            }
            scratch.flip(); scratch
        }
        if (!current()) { abandon(input); return }
        val count = final.remaining()
        check(count % width == 0)
        if (!gain.commit() || !current()) { abandon(input); return }
        if (count != 0) {
            val out = replaceOutputBuffer(count)
            out.put(final); out.flip()
            if (!current()) { out.position(0); out.limit(0); abandon(input); return }
            val mix = (crossfeed as? Wave2CrossfeedAudioProcessor)?.lastBufferMix
            // Actual final rounding is observable, but never 32-bit TPDF.
            if (!suppressMixedOutput((count / width).toLong())) {
                publishCompletedBuffer(epoch, authority, (count / width).toLong(),
                    if (transparent) null else 32, saturated, mix, (bytes / width).toLong())
                publishSrc(epoch, authority, (count / width).toLong())
            }
        }
        input.position(input.limit())
    }
    private fun publishSrc(epoch: Long, renderAuthority: Authority, frames: Long) {
        val authority = receiptAuthority(renderAuthority) ?: return
        val binding = activeSrc ?: return
        val observed = elapsedNanos()
        synchronized(evidenceLock) {
            if (observationActive && epoch == evidenceEpoch) {
                val previous = srcEvidence?.takeIf { it.authority == authority && it.inputRateHz == inputAudioFormat.sampleRate && it.outputRateHz == binding.target }
                srcEvidence = SrcReceipt(authority, inputAudioFormat.sampleRate, binding.target,
                    Math.addExact(previous?.outputFrames ?: 0L, frames), observed,
                    inputAudioFormat.encoding, Math.addExact(previous?.pcm32SaturatedSamples ?: 0L,
                        src?.lastOutputSaturatedSamples ?: 0L))
            }
        }
    }
    override fun onQueueEndOfStream() {
        val boundary = rendererBoundaryDrain
        rendererBoundaryDrain = false
        rendererContinuityEligible = false
        try {
            upstream?.endOfInput()
            val carry = srcCarry
            if (carry != null) {
                val now = processingAuthority(successor = true)
                if (!carryStillCurrent(carry, now)) throw SrcAuthorizationRevoked()
                // Finish the outer Media3 drain, NOT the sinc run. No padding or
                // speculative new output. The next qualified flush commits the carry.
                carryDrained = true
                invalidateQuantizationEvidence()
            } else drainSrc(boundary)
        } catch (error: RuntimeException) {
            invalidateQuantizationEvidence()
            if (activeSrc != null && error !is SrcOutputFailure) throw SrcOutputFailure("Local SRC drain failed", error)
            throw error
        }
    }
    private fun drainSrc(rendererBoundary: Boolean) {
        val adapter = src ?: return
        val authority = processingAuthority()
        requireSrcAuthority(authority)
        checkNotNull(authority)
        // Media3 has consumed the old occurrence's final input. Main may already
        // identify the next track. A confirmed renderer boundary can drain the
        // old sinc tail, but only to the identical authorized output and profile.
        // This does NOT preserve sinc history across the subsequent flush.
        val prior = previousAuthority
        val changedOccurrence = prior != null && prior.mediaEpoch != authority.mediaEpoch
        val mayDrainOld = changedOccurrence && rendererBoundary && prior != null &&
            prior.mediaEpoch < Long.MAX_VALUE && authority.mediaEpoch == prior.mediaEpoch + 1L &&
            prior.ownerRevision == authority.ownerRevision && prior.sessionId == authority.sessionId &&
            prior.routeId > 0 && prior.routeGeneration == authority.routeGeneration && prior.routeId == authority.routeId &&
            prior.srcTargetHz == authority.srcTargetHz && prior.profileRevision == authority.profileRevision &&
            prior.dither == authority.dither
        if (mixedHistoryFrames > 0 && !mayDrainOld && boundPeriod(authority) != committedCarryPeriod) throw SrcAuthorizationRevoked()
        if (prior != null && ((changedOccurrence && !mayDrainOld) ||
                prior.profileRevision != authority.profileRevision || prior.dither != authority.dither)) {
            invalidateQuantizationEvidence()
            throw SrcAuthorizationRevoked()
        }
        if (mayDrainOld) { upstream?.invalidate(); invalidateQuantizationEvidence() }
        val epoch = synchronized(evidenceLock) { evidenceEpoch }
        adapter.queueEndOfStream()
        val tail = adapter.getOutput()
        if (!tail.hasRemaining()) return
        val q = quantizer
        val oldOver = q?.currentEvidence()?.overRangeSamples ?: 0L
        ditherForBuffer = authority.dither
        val final = if (q == null) tail else { q.queueInput(tail); q.getOutput() }
        if (processingAuthority() != authority) { invalidateQuantizationEvidence(); throw SrcAuthorizationRevoked() }
        val bytes = final.remaining()
        val out = replaceOutputBuffer(bytes); out.put(final); out.flip()
        if (processingAuthority() != authority) { out.position(0); out.limit(0); invalidateQuantizationEvidence(); throw SrcAuthorizationRevoked() }
        // Old delayed samples are delivered to the unchanged sink but have no
        // current-occurrence receipt. Main must not attribute them to the successor.
        val quantized = q?.let { checkNotNull(it.currentEvidence()) }
        val frames = (bytes / ((quantized?.targetBits ?: 32) / 8 * inputAudioFormat.channelCount)).toLong()
        if (mayDrainOld || rendererBoundary || suppressMixedOutput(frames)) { invalidateQuantizationEvidence(); return }
        val wide = upstream != null && inputAudioFormat.encoding == C.ENCODING_PCM_32BIT
        publishCompletedBuffer(epoch, authority, frames, if (wide) 32 else quantized?.targetBits,
            if (wide) adapter.lastOutputSaturatedSamples else (quantized?.overRangeSamples ?: 0L) - oldOver, null, 0L)
        publishSrc(epoch, authority, frames)
    }
}
