package org.michimusic.player.metrology

import org.michimusic.core.models.SignalLevelState
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/**
 * Clean-room ITU-R BS.1770-5 / EBU Tech 3341 K-weighted loudness meter (M, S, I).
 *
 * - Exact Double-precision K-weighting cascade:
 *   Stage 1: High-shelf pre-filter (f0 = 1681.97445 Hz, G = +4.0 dB, Q = 0.707175).
 *   Stage 2: Revised Low-Frequency B-weighting high-pass (f0 = 38.13547 Hz, Q = 0.500327).
 *   Computed via bilinear transform so 44.1, 48, 88.2, 96, and 192 kHz are all accurate.
 * - Channel weights: L/R/C = 1.0, LFE = 0.0, Ls/Rs (channels 4, 5 in 5.1) = 1.41.
 * - 100 ms step size, 400 ms gating blocks (75% overlap), 3.0 s short-term window.
 * - Strict `>` absolute gate (-70.0 LUFS) and relative gate (-10.0 LU).
 */
class SignalTruthLoudnessMeter(
    val sampleRateHz: Int,
    val channelCount: Int,
    val channelWeights: DoubleArray = defaultChannelWeights(channelCount),
    val channelLayoutConfirmed: Boolean = channelCount <= 2,
) {
    init {
        require(sampleRateHz >= 8_000) { "sampleRateHz must be >= 8000" }
        require(channelCount in 1..MAX_CHANNELS) { "channelCount must be in 1..$MAX_CHANNELS" }
        require(channelWeights.size == channelCount) { "channelWeights size must match channelCount" }
        require(channelWeights.all { it.isFinite() && it >= 0.0 }) { "channelWeights must be finite and >= 0" }
    }

    data class Snapshot(
        val levelState: SignalLevelState,
        val momentaryLufs: Double?,
        val shortTermLufs: Double?,
        val integratedLufs: Double?,
        val totalFrames: Long,
        val completedSteps: Long,
        val gatingBlockCount: Int,
        val invalidSamples: Long,
        val channelLayoutConfirmed: Boolean = true,
    )

    private data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double,
    )

    private class BiquadState {
        var x1 = 0.0
        var x2 = 0.0
        var y1 = 0.0
        var y2 = 0.0

        fun reset() {
            x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0
        }

        fun process(x: Double, c: BiquadCoeffs): Double {
            val y = c.b0 * x + c.b1 * x1 + c.b2 * x2 - c.a1 * y1 - c.a2 * y2
            x2 = x1; x1 = x
            y2 = y1; y1 = y
            return y
        }
    }

    private val shelfCoeffs: BiquadCoeffs = designPreFilterShelf(sampleRateHz.toDouble())
    private val rlbCoeffs: BiquadCoeffs = designRlbHighPass(sampleRateHz.toDouble())
    private val shelfStates = Array(channelCount) { BiquadState() }
    private val rlbStates = Array(channelCount) { BiquadState() }

    // 100 ms step accumulation
    private val stepFrames = (sampleRateHz / 10).coerceAtLeast(1)
    private var framesInStep = 0
    private val stepEnergyPerChannel = DoubleArray(channelCount)

    // Sliding history of 100 ms weighted energies: 4 steps = 400 ms (M), 30 steps = 3 s (S)
    private val recentStepEnergies = DoubleArray(SHORT_TERM_STEPS)
    private var recentWriteIdx = 0
    private var completedSteps = 0L

    // Guarded by stepLock (taken only 10x/sec in commitStep() and on reader-thread snapshot()).
    // Per-sample K-weighting biquad loops remain 100% lock-free.
    private val stepLock = Any()
    private var resetGeneration = 0L

    // Exact gating-block energy store up to 1 hour (36,000 blocks @ 100 ms steps) for zero
    // relative-gate quantization error at the -10.0 LU boundary; falls back cleanly to the
    // fixed-size O(1) histogram only if a continuous session exceeds 1 hour.
    // DeepSeek LOW-9: preallocated at construction for confirmed layouts so appendBlockEnergyLocked()
    // never performs a 288 KB lazy heap allocation on the audio thread.
    private var exactBlockEnergies: DoubleArray? = if (channelLayoutConfirmed) DoubleArray(EXACT_BLOCK_CAP) else null
    private var exactBlockCount = 0
    private var exactOverflow = false
    private val histCounts = LongArray(HIST_BIN_COUNT)
    private val histEnergySums = DoubleArray(HIST_BIN_COUNT)
    private var lastMomentaryLufs: Double? = null
    private var lastShortTermLufs: Double? = null
    private var lastIntegratedLufs: Double? = null
    private var histVersion: Long = 0L
    private var cachedIntegratedVersion: Long = -1L
    @Volatile private var anyNonZero = false
    @Volatile private var totalFrames = 0L
    @Volatile private var invalidSamples = 0L
    private var gatingBlockCount = 0

    fun reset() {
        for (ch in 0 until channelCount) {
            shelfStates[ch].reset()
            rlbStates[ch].reset()
        }
        framesInStep = 0
        stepEnergyPerChannel.fill(0.0)
        recentStepEnergies.fill(0.0)
        recentWriteIdx = 0
        synchronized(stepLock) {
            resetGeneration++
            completedSteps = 0L
            exactBlockCount = 0
            exactOverflow = false
            histCounts.fill(0L)
            histEnergySums.fill(0.0)
            gatingBlockCount = 0
            lastMomentaryLufs = null
            lastShortTermLufs = null
            lastIntegratedLufs = null
            histVersion = 0L
            cachedIntegratedVersion = -1L
            anyNonZero = false
            totalFrames = 0L
            invalidSamples = 0L
        }
    }

    fun processFrame(samples: DoubleArray, offset: Int = 0) {
        if (!channelLayoutConfirmed) {
            totalFrames++
            return
        }
        for (ch in 0 until channelCount) {
            val raw = samples[offset + ch]
            val x = if (raw.isFinite()) raw else {
                invalidSamples++
                0.0
            }
            if (x != 0.0) anyNonZero = true
            val s = shelfStates[ch].process(x, shelfCoeffs)
            val y = rlbStates[ch].process(s, rlbCoeffs)
            stepEnergyPerChannel[ch] += y * y
        }
        totalFrames++
        framesInStep++
        if (framesInStep >= stepFrames) {
            commitStep()
        }
    }

    fun processInterleaved(samples: DoubleArray, frameCount: Int, offset: Int = 0) {
        var idx = offset
        repeat(frameCount) {
            processFrame(samples, idx)
            idx += channelCount
        }
    }

    private fun commitStep() {
        var weightedMeanSquare = 0.0
        val invFrames = 1.0 / framesInStep.toDouble()
        for (ch in 0 until channelCount) {
            weightedMeanSquare += channelWeights[ch] * (stepEnergyPerChannel[ch] * invFrames)
            stepEnergyPerChannel[ch] = 0.0
        }
        framesInStep = 0

        recentStepEnergies[recentWriteIdx] = weightedMeanSquare
        recentWriteIdx = if (recentWriteIdx + 1 == SHORT_TERM_STEPS) 0 else recentWriteIdx + 1
        val nextSteps = completedSteps + 1L
        val mEnergy = if (nextSteps >= MOMENTARY_STEPS) averageLastSteps(MOMENTARY_STEPS) else null
        val sEnergy = if (nextSteps >= SHORT_TERM_STEPS) averageLastSteps(SHORT_TERM_STEPS) else null
        synchronized(stepLock) {
            completedSteps = nextSteps
            if (mEnergy != null) {
                lastMomentaryLufs = if (mEnergy > 0.0) energyToLufs(mEnergy) else null
                appendBlockEnergyLocked(mEnergy)
            }
            if (sEnergy != null) {
                lastShortTermLufs = if (sEnergy > 0.0) energyToLufs(sEnergy) else null
            }
        }
    }

    private fun averageLastSteps(count: Int): Double {
        var sum = 0.0
        var idx = recentWriteIdx - 1
        if (idx < 0) idx = SHORT_TERM_STEPS - 1
        repeat(count) {
            sum += recentStepEnergies[idx]
            idx--
            if (idx < 0) idx = SHORT_TERM_STEPS - 1
        }
        return sum / count.toDouble()
    }

    /** Pre-allocate the exact 1-hour gating block store off the audio thread (optional). */
    fun preallocateExactBuffer() {
        if (!channelLayoutConfirmed) return
        synchronized(stepLock) {
            if (exactBlockEnergies == null) exactBlockEnergies = DoubleArray(EXACT_BLOCK_CAP)
        }
    }

    /** Test-only entry point exercising the exact production appendBlockEnergy() path. */
    internal fun appendBlockEnergyForBenchmark(energy: Double) {
        synchronized(stepLock) {
            appendBlockEnergyLocked(energy)
        }
    }

    /** Test-only helper verifying exact vs histogram fallback state. */
    internal fun isUsingExactStore(): Boolean = synchronized(stepLock) { !exactOverflow }

    /** Test-only helper verifying preallocation without lazy audio-thread allocation. */
    internal fun isExactBufferAllocated(): Boolean = synchronized(stepLock) { exactBlockEnergies != null }

    private fun appendBlockEnergyLocked(energy: Double) {
        if (!channelLayoutConfirmed) return
        gatingBlockCount++
        if (energy <= ABSOLUTE_GATE_ENERGY) return
        val lufs = energyToLufs(energy)
        if (lufs <= ABSOLUTE_GATE_LUFS) return
        if (!exactOverflow) {
            val buf = exactBlockEnergies ?: DoubleArray(EXACT_BLOCK_CAP).also { exactBlockEnergies = it }
            if (exactBlockCount < buf.size) {
                buf[exactBlockCount++] = energy
            } else {
                exactOverflow = true
            }
        }
        val bin = ((lufs - ABSOLUTE_GATE_LUFS) * HIST_BINS_PER_LU).toInt().coerceIn(0, HIST_BIN_COUNT - 1)
        histCounts[bin]++
        histEnergySums[bin] += energy
        // ST-AUD06 / R42-AUD03: strictly O(1) on audio thread; integrated LUFS computes in snapshot().
        histVersion++
    }

    private fun computeIntegratedFromHistogram(counts: LongArray, sums: DoubleArray): Double? {
        var absSum = 0.0
        var absCount = 0L
        for (i in 0 until HIST_BIN_COUNT) {
            val c = counts[i]
            if (c > 0L) {
                absSum += sums[i]
                absCount += c
            }
        }
        if (absCount == 0L) return null
        val relativeThresholdLufs = energyToLufs(absSum / absCount.toDouble()) + RELATIVE_GATE_LU
        val relThresholdEnergy = 10.0.pow((relativeThresholdLufs + 0.691) / 10.0)
        var relSum = 0.0
        var relCount = 0L
        for (i in 0 until HIST_BIN_COUNT) {
            val c = counts[i]
            if (c > 0L) {
                val binMean = sums[i] / c.toDouble()
                if (binMean > relThresholdEnergy) {
                    relSum += sums[i]
                    relCount += c
                }
            }
        }
        return if (relCount > 0L) energyToLufs(relSum / relCount.toDouble()) else null
    }

    fun snapshot(): Snapshot {
        if (!channelLayoutConfirmed) {
            return synchronized(stepLock) {
                Snapshot(
                    levelState = SignalLevelState.SIN_DATOS,
                    momentaryLufs = null,
                    shortTermLufs = null,
                    integratedLufs = null,
                    totalFrames = totalFrames,
                    completedSteps = completedSteps,
                    gatingBlockCount = 0,
                    invalidSamples = invalidSamples,
                    channelLayoutConfirmed = false,
                )
            }
        }
        val frames: Long
        val steps: Long
        val blocks: Int
        val invalid: Long
        val nonZero: Boolean
        val momentary: Double?
        val shortTerm: Double?
        val resetGenSnap: Long
        val versionSnap: Long
        var cachedIntegrated: Double?
        val needsCompute: Boolean
        var exactSlice: DoubleArray? = null
        var histCountsCopy: LongArray? = null
        var histSumsCopy: DoubleArray? = null

        synchronized(stepLock) {
            frames = totalFrames
            steps = completedSteps
            blocks = gatingBlockCount
            invalid = invalidSamples
            nonZero = anyNonZero
            momentary = lastMomentaryLufs
            shortTerm = lastShortTermLufs
            resetGenSnap = resetGeneration
            versionSnap = histVersion
            cachedIntegrated = lastIntegratedLufs
            needsCompute = cachedIntegratedVersion != versionSnap
            if (needsCompute) {
                if (!exactOverflow && exactBlockCount <= EXACT_DIRECT_SNAPSHOT_LIMIT) {
                    val buf = exactBlockEnergies
                    if (buf != null && exactBlockCount > 0) {
                        exactSlice = buf.copyOf(exactBlockCount)
                    }
                } else {
                    histCountsCopy = histCounts.clone()
                    histSumsCopy = histEnergySums.clone()
                }
            }
        }

        // Compute integrated LUFS completely lock-free on the reader thread (or EOS).
        val integrated: Double? = if (!needsCompute) {
            cachedIntegrated
        } else {
            val computed = when {
                exactSlice != null -> integratedLufsFromBlockEnergies(exactSlice!!, exactSlice!!.size)
                histCountsCopy != null && histSumsCopy != null ->
                    computeIntegratedFromHistogram(histCountsCopy!!, histSumsCopy!!)
                else -> null
            }
            synchronized(stepLock) {
                if (resetGeneration == resetGenSnap && versionSnap >= cachedIntegratedVersion) {
                    lastIntegratedLufs = computed
                    cachedIntegratedVersion = versionSnap
                }
            }
            computed
        }

        val state = when {
            frames <= 0L -> SignalLevelState.SIN_DATOS
            !nonZero && invalid > 0L -> SignalLevelState.INVALIDO
            !nonZero -> SignalLevelState.CERO_MEDIDO
            steps < MOMENTARY_STEPS -> SignalLevelState.CALENTANDO
            integrated == null && (momentary == null || momentary <= ABSOLUTE_GATE_LUFS) ->
                SignalLevelState.BAJO_UMBRAL
            else -> SignalLevelState.VALOR_FINITO
        }
        return Snapshot(
            levelState = state,
            momentaryLufs = momentary,
            shortTermLufs = shortTerm,
            integratedLufs = integrated,
            totalFrames = frames,
            completedSteps = steps,
            gatingBlockCount = blocks,
            invalidSamples = invalid,
            channelLayoutConfirmed = true,
        )
    }

    companion object {
        const val MAX_CHANNELS = 8
        const val ABSOLUTE_GATE_LUFS = -70.0
        const val RELATIVE_GATE_LU = -10.0
        private const val EXACT_BLOCK_CAP = 36_000
        // R42-AUD03/05: Keep exact BS.1770-5 energy calculation for the full 1-hour buffer
        // now that snapshot() never runs on the audio thread.
        private const val EXACT_DIRECT_SNAPSHOT_LIMIT = EXACT_BLOCK_CAP
        private val ABSOLUTE_GATE_ENERGY = 10.0.pow((ABSOLUTE_GATE_LUFS + 0.691) / 10.0)
        private const val MOMENTARY_STEPS = 4
        private const val SHORT_TERM_STEPS = 30
        private const val HIST_BINS_PER_LU = 100
        private const val HIST_BIN_COUNT = 80 * HIST_BINS_PER_LU + 1 // -70.0 .. +10.0 LUFS

        /** Standard ITU-R BS.1770-5 channel weights. */
        fun defaultChannelWeights(channelCount: Int): DoubleArray = when (channelCount) {
            1 -> doubleArrayOf(1.0)
            2 -> doubleArrayOf(1.0, 1.0)
            3 -> doubleArrayOf(1.0, 1.0, 1.0)
            4 -> doubleArrayOf(1.0, 1.0, 1.41, 1.41)
            5 -> doubleArrayOf(1.0, 1.0, 1.0, 1.41, 1.41)
            // 5.1: L, R, C, LFE (0.0), Ls (1.41), Rs (1.41)
            6 -> doubleArrayOf(1.0, 1.0, 1.0, 0.0, 1.41, 1.41)
            else -> DoubleArray(channelCount) { idx ->
                when (idx) {
                    3 -> 0.0 // LFE
                    4, 5, 6, 7 -> 1.41 // surrounds
                    else -> 1.0
                }
            }
        }

        internal fun integratedLufsFromBlockEnergies(blocks: DoubleArray, count: Int = blocks.size): Double? {
            if (count <= 0) return null
            var absSum = 0.0
            var absCount = 0
            for (i in 0 until count) {
                val e = blocks[i]
                if (e > ABSOLUTE_GATE_ENERGY) {
                    absSum += e
                    absCount++
                }
            }
            if (absCount == 0) return null
            val relThresholdEnergy = (absSum / absCount.toDouble()) * RELATIVE_GATE_LINEAR
            var relSum = 0.0
            var relCount = 0
            for (i in 0 until count) {
                val e = blocks[i]
                if (e > ABSOLUTE_GATE_ENERGY && e > relThresholdEnergy) {
                    relSum += e
                    relCount++
                }
            }
            return if (relCount > 0) energyToLufs(relSum / relCount.toDouble()) else null
        }

        private val RELATIVE_GATE_LINEAR = 10.0.pow(RELATIVE_GATE_LU / 10.0)

        private fun energyToLufs(energy: Double): Double = -0.691 + 10.0 * log10(energy)

        private fun designPreFilterShelf(fs: Double): BiquadCoeffs {
            val f0 = 1681.974450955533
            val gainDb = 3.999843853973347
            val q = 0.7071752369554196
            val k = tan(PI * f0 / fs)
            val vh = 10.0.pow(gainDb / 20.0)
            val vb = vh.pow(0.4996667741545416)
            val a0 = 1.0 + k / q + k * k
            return BiquadCoeffs(
                b0 = (vh + vb * k / q + k * k) / a0,
                b1 = 2.0 * (k * k - vh) / a0,
                b2 = (vh - vb * k / q + k * k) / a0,
                a1 = 2.0 * (k * k - 1.0) / a0,
                a2 = (1.0 - k / q + k * k) / a0,
            )
        }

        private fun designRlbHighPass(fs: Double): BiquadCoeffs {
            val f0 = 38.13547087602444
            val q = 0.5003270373238773
            val k = tan(PI * f0 / fs)
            val a0 = 1.0 + k / q + k * k
            return BiquadCoeffs(
                b0 = 1.0,
                b1 = -2.0,
                b2 = 1.0,
                a1 = 2.0 * (k * k - 1.0) / a0,
                a2 = (1.0 - k / q + k * k) / a0,
            )
        }
    }
}
