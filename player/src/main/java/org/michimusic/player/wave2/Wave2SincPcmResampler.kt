package org.michimusic.player.wave2

import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.min
import kotlin.math.sin

/**
 * R15 optional PCM SRC kernel: polyphase 128-tap Kaiser-windowed low-pass sinc,
 * clocked with exact integer phase. State is preserved across Media3 buffers;
 * bounded 4096-frame ring (no track-sized allocations). This is DSP and MUST
 * appear as a sample-rate-conversion stage in Signal Truth if ever enabled.
 *
 * Installed only by negotiated opt-in local DSP; no implicit SRC, bit-perfect claim,
 * artificial silence insertion, or transition between unlike PCM formats.
 */
class Wave2SincPcmResampler(
    val inputRateHz: Int,
    val outputRateHz: Int,
    val channels: Int,
) {
    init {
        require(inputRateHz in 8_000..192_000 && outputRateHz in 8_000..192_000)
        require(inputRateHz != outputRateHz) { "no SRC needed for identical clocks" }
        require(channels in 1..8)
    }
    private val radius = 64
    private val kaiserBeta = 12.0
    private val kaiserDenominator = besselI0(kaiserBeta)
    private val phaseCount = 1024
    private val capacity = 4096
    private val samples = DoubleArray(capacity * channels)
    private val coefficients = Array(phaseCount) { phase ->
        val fraction = phase.toDouble() / phaseCount
        val frequency = min(1.0, outputRateHz.toDouble() / inputRateHz) * 0.93
        val coefficients = DoubleArray(radius * 2)
        for (k in coefficients.indices) {
            val x = k - (radius - 1) - fraction
            val normalized = x / radius
            val window = if (kotlin.math.abs(normalized) >= 1.0) 0.0 else
                besselI0(kaiserBeta * sqrt((1.0 - normalized * normalized).coerceAtLeast(0.0))) / kaiserDenominator
            val radians = PI * x * frequency
            val sinc = if (kotlin.math.abs(radians) < 1e-10) 1.0 else sin(radians) / radians
            coefficients[k] = window * frequency * sinc
        }
        val sum = coefficients.sum()
        DoubleArray(coefficients.size) { coefficients[it] / sum }
    }
    private var framesReceived: Long = 0L
    private var framesProduced: Long = 0L
    private var finished = false
    val inputFrames: Long get() = framesReceived
    val outputFrames: Long get() = framesProduced
    val isFinished: Boolean get() = finished

    /** Number of already accepted output frames still withheld by lookahead.
     * No finalization or phase change. Used by the sink checkpoint only at unity speed. */
    fun deferredOutputFrames(): Long = requiredOutputSamples(0, true).toLong() / channels

    /** Conservative output prefix whose 128-tap window can touch pre-boundary input.
     * The first tap is floor(phase) - (radius - 1); all taps must be on the new side
     * before current-occurrence evidence can be published. */
    fun oldHistoryOutputFrames(): Long {
        check(!finished)
        val threshold = Math.addExact(framesReceived, (radius - 1).toLong())
        val firstClean = Math.addExact(Math.multiplyExact(threshold, outputRateHz.toLong()),
            inputRateHz - 1L) / inputRateHz
        return (firstClean - framesProduced).coerceAtLeast(0L)
    }

    /** Compute exact output capacity before consuming input or changing phase. */
    fun requiredOutputSamples(sampleCount: Int, endOfStream: Boolean = false): Int {
        check(!finished) { "SRC input after end-of-stream" }
        require(sampleCount >= 0 && sampleCount % channels == 0) { "partial PCM frame" }
        val total = Math.addExact(framesReceived, (sampleCount / channels).toLong())
        val target = if (endOfStream) Math.addExact(Math.multiplyExact(total, outputRateHz.toLong()), inputRateHz / 2L) / inputRateHz
            else if (total <= radius) 0L else Math.addExact(Math.multiplyExact(total - radius, outputRateHz.toLong()), inputRateHz - 1L) / inputRateHz
        val count = Math.multiplyExact((target - framesProduced).coerceAtLeast(0L), channels.toLong())
        require(count <= Int.MAX_VALUE) { "SRC output too large" }
        return count.toInt()
    }

    /** Compatibility API for offline callers. Renderer uses caller-owned scratch. */
    fun process(pcm: FloatArray, endOfStream: Boolean = false): FloatArray {
        val out = FloatArray(requiredOutputSamples(pcm.size, endOfStream))
        processInto(pcm, pcm.size, out, endOfStream)
        return out
    }

    /** Writes only the required prefix; no allocation of source/output arrays here. */
    fun processInto(pcm: FloatArray, sampleCount: Int, out: FloatArray, endOfStream: Boolean = false): Int {
        val expected = requiredOutputSamples(sampleCount, endOfStream)
        require(sampleCount <= pcm.size && expected <= out.size && pcm !== out) { "SRC scratch too small or aliased" }
        for (i in 0 until sampleCount) require(pcm[i].isFinite()) { "non-finite PCM is invalid" }
        return processCore(sampleCount, endOfStream, { pcm[it].toDouble() }, { i, sample -> out[i] = sample.toFloat() })
    }

    /** Preserve all signed PCM32 integer input bits until the final rounding.
     * Coefficients, history and accumulation are Double, not a Float32 round trip. */
    fun processDoubleInto(pcm: DoubleArray, sampleCount: Int, out: DoubleArray, endOfStream: Boolean = false): Int {
        val expected = requiredOutputSamples(sampleCount, endOfStream)
        require(sampleCount <= pcm.size && expected <= out.size && pcm !== out) { "SRC scratch too small or aliased" }
        for (i in 0 until sampleCount) require(pcm[i].isFinite()) { "non-finite PCM is invalid" }
        return processCore(sampleCount, endOfStream, { pcm[it] }, { i, sample -> out[i] = sample })
    }

    private inline fun processCore(sampleCount: Int, endOfStream: Boolean,
        read: (Int) -> Double, write: (Int, Double) -> Unit): Int {
        val expected = requiredOutputSamples(sampleCount, endOfStream)
        var used = 0
        var offset = 0
        while (offset < sampleCount) {
            val at = ((framesReceived % capacity).toInt() * channels)
            for (channel in 0 until channels) samples[at + channel] = read(offset++)
            framesReceived++
            used = emitReady(false, used, write)
        }
        if (endOfStream) {
            finished = true
            used = emitReady(true, used, write)
        }
        check(used == expected) { "SRC output sizing mismatch" }
        return used
    }

    private inline fun emitReady(eof: Boolean, initial: Int, write: (Int, Double) -> Unit): Int {
        var used = initial
        val totalAtEof = if (eof) (framesReceived * outputRateHz.toLong() + inputRateHz / 2L) /
            inputRateHz else Long.MAX_VALUE
        while (true) {
            if (eof && framesProduced >= totalAtEof) break
            val whole = (framesProduced / outputRateHz) * inputRateHz +
                (framesProduced % outputRateHz) * inputRateHz / outputRateHz
            val fracUnits = (framesProduced % outputRateHz) * inputRateHz % outputRateHz
            if (!eof && whole + radius >= framesReceived) break
            val phase = (fracUnits * phaseCount / outputRateHz).toInt()
            val weights = coefficients[phase]
            val first = whole - (radius - 1)
            for (channel in 0 until channels) {
                var value = 0.0
                for (i in weights.indices) {
                    val at = first + i
                    if (at >= 0 && at < framesReceived) {
                        check(at >= framesReceived - capacity) { "SRC source history overwritten" }
                        value += samples[((at % capacity).toInt() * channels) + channel] * weights[i]
                    }
                }
                write(used++, value)
            }
            framesProduced++
        }
        return used
    }

    private fun besselI0(x: Double): Double {
        var sum = 1.0
        var term = 1.0
        for (i in 1..40) {
            val q = x / (2.0 * i)
            term *= q * q
            sum += term
            if (term <= sum * 1e-15) break
        }
        return sum
    }

    fun reset() {
        framesReceived = 0L
        framesProduced = 0L
        finished = false
        samples.fill(0.0)
    }
}
