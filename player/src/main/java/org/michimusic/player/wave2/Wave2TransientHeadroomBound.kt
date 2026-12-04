package org.michimusic.player.wave2

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/** Bound on the L1 impulse norm of the exact-real system defined by the stored
 * Double coefficients. Includes the complete IIR tail, not a sampled sine peak.
 * Directed outward intervals protect the coefficient algebra. The separate 1 dB
 * engineering margin is not a formal proof of the renderer's finite precision,
 * an input above unity, resampler overshoot, or downstream analogue clipping.
 */
object Wave2TransientHeadroomBound {
    private data class I(val lo: Double, val hi: Double) {
        operator fun plus(b: I) = I(Math.nextDown(lo + b.lo), Math.nextUp(hi + b.hi))
        operator fun minus(b: I) = I(Math.nextDown(lo - b.hi), Math.nextUp(hi - b.lo))
        operator fun times(b: I): I {
            val x = doubleArrayOf(lo*b.lo, lo*b.hi, hi*b.lo, hi*b.hi)
            return I(Math.nextDown(x.min()), Math.nextUp(x.max()))
        }
        fun magnitude() = maxOf(abs(lo), abs(hi))
        fun sqrtNonNegative(): I = I(Math.nextDown(sqrt(lo.coerceAtLeast(0.0))).coerceAtLeast(0.0), Math.nextUp(sqrt(hi.coerceAtLeast(0.0))))
        fun dividePositive(b: I): I? {
            if (!(b.lo > 0.0) || !b.hi.isFinite()) return null
            return this * I(Math.nextDown(1.0 / b.hi), Math.nextUp(1.0 / b.lo))
        }
        companion object { fun p(x: Double) = I(x, x) }
    }
    private fun upSum(a:Double,b:Double) = Math.nextUp(a+b)
    private fun upProduct(a:Double,b:Double) = Math.nextUp(a*b)
    private fun geometric(amplitude:Double,radius:Double):Double? {
        val gap = Math.nextDown(1.0-radius)
        if (gap <= 0.0 || !gap.isFinite() || !amplitude.isFinite()) return null
        return Math.nextUp(amplitude/gap).takeIf(Double::isFinite)
    }

    fun singleGainUpper(c: Wave2DspHeadroomOracle.BiquadCoeffs): Double? {
        if (!c.isStable()) return null
        // Exact unity transfer avoids artificial roundoff expansion for neutral filters.
        if (c.b0 == 1.0 && c.b1 == c.a1 && c.b2 == c.a2) return 1.0
        if (c.b0 == 0.0 && c.b1 == 0.0 && c.b2 == 0.0) return 0.0
        val a1=I.p(c.a1); val a2=I.p(c.a2); val b0=I.p(c.b0)
        val h1=I.p(c.b1)-a1*b0
        val h2=I.p(c.b2)-a1*h1-a2*b0
        val two=I.p(2.0)
        val disc=a1*a1-I.p(4.0)*a2
        val tail:Double = when {
            disc.hi < 0.0 -> {
                // h[n>=1]=rho^(n-1)(h1 cos(kθ)+B sin(kθ)),
                // B=(2h2+a1 h1)/sqrt(4a2-a1²).
                val rho=a2.sqrtNonNegative().hi
                val d=I(-disc.hi,-disc.lo).sqrtNonNegative()
                val b=(two*h2+a1*h1).dividePositive(d) ?: return null
                val aa=h1.magnitude();val bb=b.magnitude()
                val amplitude=Math.nextUp(sqrt(upSum(upProduct(aa,aa),upProduct(bb,bb))))
                geometric(amplitude,rho) ?: return null
            }
            disc.lo > 0.0 -> {
                val separation=disc.sqrtNonNegative()
                val negA=I(-a1.hi,-a1.lo)
                val r1=(negA+separation)*I.p(.5)
                val r2=(negA-separation)*I.p(.5)
                val p=(h2-r2*h1).dividePositive(separation) ?: return null
                val q=(r1*h1-h2).dividePositive(separation) ?: return null
                upSum(geometric(p.magnitude(),r1.magnitude()) ?: return null,
                    geometric(q.magnitude(),r2.magnitude()) ?: return null)
            }
            else -> {
                // Repeated/near-coincident poles: g[k]=Σ r1^j r2^(k-j),
                // |g[k]|≤(k+1)rho^k. No division by a tiny pole separation.
                val realRadius=upProduct(upSum(abs(c.a1),disc.sqrtNonNegative().hi),.5)
                val complexRadius=if (c.a2>0) a2.sqrtNonNegative().hi else 0.0
                val rho=maxOf(realRadius,complexRadius)
                val gap=Math.nextDown(1.0-rho)
                if (!(gap>0.0)) return null
                val square=Math.nextDown(gap*gap)
                if (!(square>0.0)) return null
                Math.nextUp(upSum(h1.magnitude(),(h2+a1*h1).magnitude())/square)
            }
        }
        return upSum(abs(c.b0),tail).takeIf { it.isFinite() && it>=0.0 }
    }
    /** Cascaded convolution has L1 gain at most the product of the individual bounds. */
    fun cascadeGainUpper(bank: List<Wave2DspHeadroomOracle.BiquadCoeffs>): Double? {
        if (bank.size>16) return null
        var gain=1.0
        for(c in bank) { gain=upProduct(gain,singleGainUpper(c) ?: return null);if (!gain.isFinite()) return null }
        return gain
    }
    fun reserveDb(bands:List<Wave2FilterBand>,sampleRate:Int):Float? {
        if (sampleRate !in 8_000..384_000 || bands.size>16 || bands.any {
                !it.frequencyHz.isFinite() || !it.gainDb.isFinite() || !it.q.isFinite() }) return null
        val bank=try { bands.filter { it.enabled && it.gainDb!=0.0 }.map { Wave2DspHeadroomOracle.designRbj(it,sampleRate) } }
            catch (_:IllegalArgumentException){return null}
        if (bank.isEmpty()) return 0f
        val bound=cascadeGainUpper(bank) ?: return null
        val reserve=(20.0*log10(bound.coerceAtLeast(1.0))+1.0).toFloat()
        return Math.nextUp(reserve).takeIf { it.isFinite() && it>=0f && it<=600f }
    }
}
