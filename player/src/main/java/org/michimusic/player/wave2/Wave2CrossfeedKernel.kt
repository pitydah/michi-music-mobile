package org.michimusic.player.wave2

import kotlin.math.PI
import kotlin.math.exp

/**
 * Stereo crossfeed kernel. Routed by Wave2CrossfeedAudioProcessor in W2-R3;
 * Stereo interleaved normalized float PCM only. Low-passes the opposite ear
 * at ~650Hz and mixes at conservative gain, with unity-bounded coefficients.
 * the host must route-gate local headphones, reset on flush/seek, and bypass
 * on transparent, exclusive, or remote playback. No claims of bit-perfect.
 */
class Wave2CrossfeedKernel(sampleRateHz: Int, amount: Double = 0.15) {
    private var rate: Int = sampleRateHz
    private var mixTarget: Double = amount
    private var mixCurrent: Double = amount
    /** Audio-thread snapshot at the end of a rendered buffer. */
    internal val currentAmount: Double get() = mixCurrent
    private var mixSmoothing = amountSmoothing(sampleRateHz)
    private var alpha: Double = smoothing(rate)
    private var lowLeft = 0.0
    private var lowRight = 0.0
    /** Mutable output owned exclusively by the Media3 renderer thread. */
    var frameLeft: Double = 0.0
        private set
    var frameRight: Double = 0.0
        private set

    init { require(sampleRateHz in 8_000..384_000); require(amount in 0.0..0.3) }

    fun configure(sampleRateHz: Int, amount: Double = mixTarget) {
        require(sampleRateHz in 8_000..384_000 && amount in 0.0..0.3)
        rate = sampleRateHz
        mixTarget = amount
        mixCurrent = amount
        mixSmoothing = amountSmoothing(rate)
        alpha = smoothing(rate)
        reset()
    }

    fun reset() {
        lowLeft = 0.0; lowRight = 0.0; frameLeft = 0.0; frameRight = 0.0
        mixCurrent = mixTarget
    }

    /** No allocation or filter reset: glide over ~10ms while moving the strength control. */
    fun setAmount(amount: Double) {
        require(amount.isFinite() && amount in 0.0..0.3)
        mixTarget = amount
    }

    /** Stereo frame processing with no Pair/array allocation in audio callbacks. */
    fun processStereoFrame(left: Double, right: Double) {
        val cleanLeft = if (left.isFinite()) left else 0.0
        val cleanRight = if (right.isFinite()) right else 0.0
        mixCurrent += (mixTarget - mixCurrent) * mixSmoothing
        val mix = mixCurrent
        if (mix == 0.0) {
            frameLeft = cleanLeft
            frameRight = cleanRight
            return
        }
        lowLeft += alpha * (cleanLeft - lowLeft)
        lowRight += alpha * (cleanRight - lowRight)
        val g = mix / (1.0 + mix)
        val cross = g * (lowRight - lowLeft)
        frameLeft = cleanLeft + cross
        frameRight = cleanRight - cross
    }

    /** No allocations, no locks, no blocking; input/output may be the same array. */
    fun process(input: FloatArray, output: FloatArray, offset: Int = 0, frames: Int = (input.size - offset) / 2, active: Boolean = true) {
        require(offset >= 0 && frames >= 0 && offset % 2 == 0)
        val end = offset.toLong() + frames.toLong() * 2
        require(end <= input.size && end <= output.size)
        for (i in 0 until frames) {
            val index = offset + i * 2
            val left = input[index].toDouble()
            val right = input[index + 1].toDouble()
            if (!active || (mixTarget == 0.0 && mixCurrent == 0.0)) {
                // A true bypass is sample-identical and does not advance IIR state.
                output[index] = input[index]
                output[index + 1] = input[index + 1]
                continue
            }
            processStereoFrame(left, right)
            output[index] = frameLeft.toFloat()
            output[index + 1] = frameRight.toFloat()
        }
    }

    private fun smoothing(rate: Int) = 1.0 - exp(-2.0 * PI * 650.0 / rate)
    private fun amountSmoothing(rate: Int) = 1.0 - exp(-1.0 / (0.010 * rate))
}
