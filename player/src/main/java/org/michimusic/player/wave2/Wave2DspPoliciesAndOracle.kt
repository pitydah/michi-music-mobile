package org.michimusic.player.wave2

import androidx.media3.common.C
import org.michimusic.core.models.AudioProcessingMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class GaplessTrimOwner { MEDIA3_NATIVE_ONLY, WAVE2_STITCHER_AUTHORIZED }

data class GaplessOwnershipDecision(
    val owner: GaplessTrimOwner,
    val allowWave2Stitcher: Boolean,
    val reason: String,
)

object Wave2GaplessOwnershipPolicy {
    private val nativeLosslessPcmMimes = setOf(
        "audio/flac", "audio/raw", "audio/wav", "audio/x-wav", "audio/aiff", "audio/alac",
    )

    fun decide(
        sampleMimeType: String?,
        media3EncoderDelay: Int,
        media3EncoderPadding: Int,
        containsUntrimmedCodecPriming: Boolean,
        isCueClippedItem: Boolean,
    ): GaplessOwnershipDecision {
        if (media3EncoderDelay > 0 || media3EncoderPadding > 0) {
            return GaplessOwnershipDecision(
                GaplessTrimOwner.MEDIA3_NATIVE_ONLY, false,
                "Media3 TrimmingAudioProcessor activo (delay=$media3EncoderDelay, padding=$media3EncoderPadding)",
            )
        }
        if (sampleMimeType?.lowercase().orEmpty() in nativeLosslessPcmMimes || isCueClippedItem) {
            return GaplessOwnershipDecision(
                GaplessTrimOwner.MEDIA3_NATIVE_ONLY, false,
                "Formato PCM puro o clip CUE gestionado por Media3",
            )
        }
        if (containsUntrimmedCodecPriming) {
            return GaplessOwnershipDecision(
                GaplessTrimOwner.WAVE2_STITCHER_AUTHORIZED, true,
                "Decodificador externo declaró priming/padding sin recortar",
            )
        }
        return GaplessOwnershipDecision(
            GaplessTrimOwner.MEDIA3_NATIVE_ONLY, false,
            "Conservador por defecto: Media3 es el propietario único de trims",
        )
    }
}

data class SrcActivationDecision(
    val active: Boolean,
    val inputSampleRate: Int,
    val outputSampleRate: Int,
    val bypassReason: String?,
)

data class TpdfActivationDecision(
    val active: Boolean,
    val targetBitDepth: Int,
    val bypassReason: String?,
)

object Wave2SrcAndTpdfPolicy {
    private val allowedTargetRates = setOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000)

    fun evaluateSrc(
        optInEnabled: Boolean,
        requestedTargetRateHz: Int?,
        inputSampleRateHz: Int,
        processingMode: AudioProcessingMode,
        isLocalPhoneAuthority: Boolean,
        isRtpTapActive: Boolean,
        isBitPerfectExclusiveActive: Boolean,
    ): SrcActivationDecision {
        if (!optInEnabled || requestedTargetRateHz == null) {
            return SrcActivationDecision(false, inputSampleRateHz, inputSampleRateHz, "SRC desactivado")
        }
        if (!isLocalPhoneAuthority || isRtpTapActive) {
            return SrcActivationDecision(false, inputSampleRateHz, inputSampleRateHz, "SRC bloqueado fuera de salida local o durante RTP")
        }
        if (processingMode == AudioProcessingMode.TRANSPARENT || isBitPerfectExclusiveActive) {
            return SrcActivationDecision(false, inputSampleRateHz, inputSampleRateHz, "Modo Sin efectos / Bit-Perfect prohíbe SRC")
        }
        if (inputSampleRateHz <= 0 || requestedTargetRateHz !in allowedTargetRates || inputSampleRateHz == requestedTargetRateHz) {
            return SrcActivationDecision(false, inputSampleRateHz, inputSampleRateHz, "Bypass exacto o tasa inválida")
        }
        return SrcActivationDecision(true, inputSampleRateHz, requestedTargetRateHz, null)
    }

    fun evaluateTpdf(
        optInEnabled: Boolean,
        upstreamEncoding: Int,
        sinkEncoding: Int,
        anyUpstreamDspModifiedSamples: Boolean,
        processingMode: AudioProcessingMode,
        isBitPerfectExclusiveActive: Boolean,
    ): TpdfActivationDecision {
        if (!optInEnabled || processingMode == AudioProcessingMode.TRANSPARENT || isBitPerfectExclusiveActive) {
            return TpdfActivationDecision(false, 0, "TPDF desactivado o prohibido en modo Transparente/Bit-Perfect")
        }
        if (!anyUpstreamDspModifiedSamples || upstreamEncoding != C.ENCODING_PCM_FLOAT) {
            return TpdfActivationDecision(false, 0, "Sin cuantización float procesado -> entero")
        }
        val bits = when (sinkEncoding) {
            C.ENCODING_PCM_16BIT -> 16
            C.ENCODING_PCM_24BIT -> 24
            else -> return TpdfActivationDecision(false, 0, "El sink no reduce profundidad a 16/24-bit entero")
        }
        return TpdfActivationDecision(true, bits, null)
    }
}

enum class Wave2FilterKind { PEAK, LOW_SHELF, HIGH_SHELF }

data class Wave2FilterBand(
    val id: String,
    val kind: Wave2FilterKind,
    val frequencyHz: Double,
    val gainDb: Double,
    val q: Double,
    val enabled: Boolean = true,
)

data class Wave2HeadroomAnalysis(
    val peqPeakBoostDb: Double,
    val recommendedAttenuationDb: Double,
    val androidSessionEqMustBeBypassed: Boolean,
)

object Wave2DspHeadroomOracle {
    data class BiquadCoeffs(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        fun isStable(): Boolean =
            listOf(b0, b1, b2, a1, a2).all(Double::isFinite) &&
                abs(a2) < 1.0 && (1.0 + a1 + a2) > 0.0 && (1.0 - a1 + a2) > 0.0

        fun magnitudeDb(hz: Double, sampleRate: Int): Double {
            val w = 2.0 * PI * hz / sampleRate
            // Multiply both polynomials by e^(jw): equivalent response, less cancellation near DC.
            val nr = (b0 + b2) * cos(w) + b1
            val ni = (b0 - b2) * sin(w)
            val dr = (1.0 + a2) * cos(w) + a1
            val di = (1.0 - a2) * sin(w)
            val num = nr * nr + ni * ni
            val den = dr * dr + di * di
            require(num > 0.0 && den > 0.0 && num.isFinite() && den.isFinite()) { "Invalid biquad response" }
            return 10.0 * log10(num / den)
        }
    }

    /** Coeficientes RBJ Audio EQ Cookbook verificados analíticamente en DC y Nyquist. */
    fun designRbj(band: Wave2FilterBand, sampleRate: Int): BiquadCoeffs {
        require(sampleRate in 8_000..384_000)
        val fc = band.frequencyHz.coerceIn(20.0, min(20_000.0, sampleRate * 0.46))
        val q = band.q.coerceIn(0.25, 18.0)
        val gainDb = band.gainDb.coerceIn(-24.0, 24.0)
        val w = 2.0 * PI * fc / sampleRate
        val c = cos(w)
        val s = sin(w)
        val a = 10.0.pow(gainDb / 40.0)
        val alpha = s / (2.0 * q)
        val k = 2.0 * sqrt(a) * alpha
        val raw = when (band.kind) {
            Wave2FilterKind.PEAK -> doubleArrayOf(
                1.0 + alpha * a, -2.0 * c, 1.0 - alpha * a,
                1.0 + alpha / a, -2.0 * c, 1.0 - alpha / a,
            )
            Wave2FilterKind.LOW_SHELF -> doubleArrayOf(
                a * ((a + 1.0) - (a - 1.0) * c + k),
                2.0 * a * ((a - 1.0) - (a + 1.0) * c),
                a * ((a + 1.0) - (a - 1.0) * c - k),
                (a + 1.0) + (a - 1.0) * c + k,
                -2.0 * ((a - 1.0) + (a + 1.0) * c),
                (a + 1.0) + (a - 1.0) * c - k,
            )
            Wave2FilterKind.HIGH_SHELF -> doubleArrayOf(
                a * ((a + 1.0) + (a - 1.0) * c + k),
                -2.0 * a * ((a - 1.0) + (a + 1.0) * c),
                a * ((a + 1.0) + (a - 1.0) * c - k),
                (a + 1.0) - (a - 1.0) * c + k,
                2.0 * ((a - 1.0) - (a + 1.0) * c),
                (a + 1.0) - (a - 1.0) * c - k,
            )
        }
        val a0 = raw[3]
        require(a0.isFinite() && abs(a0) > 1e-12)
        val coeffs = BiquadCoeffs(raw[0] / a0, raw[1] / a0, raw[2] / a0, raw[4] / a0, raw[5] / a0)
        require(coeffs.isStable())
        return coeffs
    }

    /** Bound the cascade's steady-state spectral gain between sampled frequencies.
     * The old additive reserve remains a fallback. No claim about transient peaks.
     * Evaluation is outside queueInput; bounded work even for 16 high-Q bands.
     */
    fun boundedSpectralReserveDb(
        bands: List<Wave2FilterBand>, sampleRate: Int, conservativeDb: Double,
    ): Double {
        require(conservativeDb.isFinite() && conservativeDb >= 0.0)
        if (sampleRate !in 8_000..384_000 || bands.size > 16 || conservativeDb == 0.0) return conservativeDb
        if (bands.any { !it.frequencyHz.isFinite() || !it.gainDb.isFinite() || !it.q.isFinite() }) return conservativeDb
        val bank = try {
            bands.filter { it.enabled && it.gainDb != 0.0 }.map { designRbj(it, sampleRate) }
        } catch (_: IllegalArgumentException) { return conservativeDb }
        if (bank.isEmpty()) return 0.0
        // t=sin²(w/2), covers DC through Nyquist. The magnitude squared
        // of each numerator/denominator is (s-2pt)^2 + 4d²t(1-t),
        // where s=c0+c1+c2, p=c0+c2, d=c0-c2. Bound terms separately.
        fun squareMin(a: Double, b: Double) = if (a * b <= 0.0) 0.0 else min(a * a, b * b)
        fun polyBounds(c0: Double, c1: Double, c2: Double, lo: Double, hi: Double): Pair<Double, Double> {
            val p = c0 + c2
            val s = p + c1
            val d = c0 - c2
            val a = s - 2.0 * p * lo
            val b = s - 2.0 * p * hi
            // Account for rounding in the near-DC cancellation of s and a/b.
            val eps = 32.0 * Math.ulp(1.0) * (abs(c0) + abs(c1) + abs(c2) + 1.0)
            val minAbs = sqrt(squareMin(a, b)).minus(eps).coerceAtLeast(0.0)
            val maxAbs = max(abs(a), abs(b)) + eps
            val u = lo * (1.0 - lo)
            val v = hi * (1.0 - hi)
            val minT = min(u, v).coerceAtLeast(0.0)
            val maxT = if (lo <= 0.5 && hi >= 0.5) 0.25 else max(u, v)
            val dMin = (abs(d) - eps).coerceAtLeast(0.0)
            val dMax = abs(d) + eps
            return (minAbs * minAbs + 4.0 * dMin * dMin * minT) * (1.0 - 1e-12) to
                (maxAbs * maxAbs + 4.0 * dMax * dMax * maxT) * (1.0 + 1e-12)
        }
        data class Cell(val lo: Double, val hi: Double, val upper: Double)
        fun upper(lo: Double, hi: Double): Double {
            var db = 0.0
            for (c in bank) {
                val n = polyBounds(c.b0, c.b1, c.b2, lo, hi).second
                val d = polyBounds(1.0, c.a1, c.a2, lo, hi).first
                if (d <= 0.0 || n <= 0.0 || !d.isFinite() || !n.isFinite()) return conservativeDb
                db += 10.0 * (log10(n) - log10(d))
            }
            return if (db.isFinite()) min(conservativeDb, db + 1e-8) else conservativeDb
        }
        fun sampled(t: Double): Double = try {
            val hz = sampleRate * kotlin.math.asin(sqrt(t)) / PI
            bank.sumOf { it.magnitudeDb(hz, sampleRate) }
        } catch (_: IllegalArgumentException) { 0.0 }
        val queue = java.util.PriorityQueue<Cell>(compareByDescending { it.upper })
        // Log-spaced t partitions avoid wasting work at high frequencies.
        val points = (listOf(0.0) + (0..96).map { 10.0.pow(-10.0 + 10.0 * it / 96.0) })
        var best = max(0.0, points.maxOf { sampled(it) })
        for ((lo, hi) in points.zipWithNext()) queue.add(Cell(lo, hi, upper(lo, hi)))
        repeat(2048) {
            val top = queue.peek() ?: return conservativeDb
            if (top.upper <= best + 0.15) return min(conservativeDb, max(0.0, top.upper) + 1.5)
            val mid = (top.lo + top.hi) * 0.5
            if (mid <= top.lo || mid >= top.hi) return conservativeDb
            queue.remove()
            best = max(best, sampled(mid))
            queue.add(Cell(top.lo, mid, upper(top.lo, mid)))
            queue.add(Cell(mid, top.hi, upper(mid, top.hi)))
        }
        // The remaining cells still cover the entire spectrum even if the budget expired.
        return min(conservativeDb, max(0.0, queue.peek()?.upper ?: conservativeDb) + 1.5)
    }

    fun analyzeChain(
        peqBands: List<Wave2FilterBand>,
        sampleRate: Int,
        replayGainDb: Double,
        preampDb: Double,
        crossfeedEnabled: Boolean,
        crossfeedNormalized: Boolean = true,
        safetyMarginDb: Double = 1.5,
        gridPoints: Int = 512,
    ): Wave2HeadroomAnalysis {
        require(gridPoints in 2..4096 && sampleRate in 8_000..384_000)
        val activeBands = peqBands.filter { it.enabled && it.gainDb.isFinite() && abs(it.gainDb) > 1e-4 }
        val stages = activeBands.map { designRbj(it, sampleRate) }
        val maxHz = min(20_000.0, sampleRate * 0.46)
        var maxPeqBoost = 0.0
        if (stages.isNotEmpty()) {
            for (i in 0 until gridPoints) {
                val t = i / (gridPoints - 1.0)
                val hz = 20.0 * (maxHz / 20.0).pow(t)
                val sumDb = stages.sumOf { it.magnitudeDb(hz, sampleRate) }
                if (sumDb > maxPeqBoost) maxPeqBoost = sumDb
            }
        }
        val cfBound = if (crossfeedEnabled && !crossfeedNormalized) 3.0 else 0.0
        val excursion = max(0.0, maxPeqBoost + (replayGainDb.takeIf { it.isFinite() } ?: 0.0) +
            (preampDb.takeIf { it.isFinite() } ?: 0.0) + cfBound)
        return Wave2HeadroomAnalysis(
            peqPeakBoostDb = maxPeqBoost,
            recommendedAttenuationDb = if (excursion > 0.0) excursion + safetyMarginDb.coerceAtLeast(0.0) else 0.0,
            androidSessionEqMustBeBypassed = activeBands.isNotEmpty(),
        )
    }
}
