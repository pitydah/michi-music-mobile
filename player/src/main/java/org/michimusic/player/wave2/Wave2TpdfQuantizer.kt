package org.michimusic.player.wave2

import kotlin.math.floor

/**
 * R1 offline/test kernel for unbiased TPDF dithering on a bit-depth REDUCTION.
 * Thread-confined; not yet an AudioProcessor and never applied on bit-perfect routes.
 * Seeds are explicit for reproducible tests, not for cryptographic security.
 */
class Wave2TpdfQuantizer(seed: Long) {
    private var randomState = seed
    init { require(seed != 0L) { "PRNG seed cannot be zero" } }

    /** Maps normalized floating PCM to a signed N-bit target using ~1 LSB TPDF. */
    fun quantize(sample: Double, targetBitDepth: Int): Int {
        require(targetBitDepth == 16 || targetBitDepth == 24)
        require(sample.isFinite())
        val scale = if (targetBitDepth == 16) 32768.0 else 8388608.0
        // TPDF in (-1,1) quantization steps; never apply a second time to integer PCM.
        val tpdf = uniform() - uniform()
        val quantized = floor(sample.coerceIn(-1.0, 1.0) * scale + tpdf + 0.5).toLong()
        val minimum = -scale.toLong()
        val maximum = scale.toLong() - 1L
        return quantized.coerceIn(minimum, maximum).toInt()
    }

    companion object {
        fun roundWithoutDither(sample: Double, targetBitDepth: Int): Int {
            require(targetBitDepth == 16 || targetBitDepth == 24)
            require(sample.isFinite())
            val scale = if (targetBitDepth == 16) 32768.0 else 8388608.0
            return floor(sample.coerceIn(-1.0, 1.0) * scale + 0.5).toLong()
                .coerceIn(-scale.toLong(), scale.toLong() - 1L).toInt()
        }
    }

    private fun uniform(): Double {
        var x = randomState
        x = x xor (x shl 13)
        x = x xor (x ushr 7)
        x = x xor (x shl 17)
        randomState = x
        return (x ushr 11).toDouble() / 9_007_199_254_740_992.0
    }
}
