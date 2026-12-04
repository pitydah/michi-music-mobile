package org.michimusic.player.wave2
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer

private class Fake(override val isActive: Boolean = true, val behavior: Int = 0): AudioProcessor {
    private var out = ByteBuffer.allocate(0)
    var sawNonzero = false
    override fun configure(format: AudioProcessor.AudioFormat) = format
    override fun flush() {}
    override fun queueInput(input: ByteBuffer) {
        val count = input.remaining()
        if (behavior == 1) { out = ByteBuffer.allocate(count); return }
        while (input.hasRemaining()) if (input.get().toInt() != 0) sawNonzero = true
        out = ByteBuffer.allocate(if (behavior == 2) 0 else count)
    }
    override val output get() = out
}
fun main() {
    val fmt = AudioProcessor.AudioFormat(192000, 2, C.ENCODING_PCM_FLOAT)
    fun measure(p: Fake, f: AudioProcessor.AudioFormat = fmt, frames: Int = 64) =
        Wave2DspLatencyBenchmark.measureProcessor("host fake", p, f, frames, 1, 2)
    var count = 0
    fun test(name: String, body: () -> Unit) { body(); count++; println("PASS $name") }
    test("active nonzero input and finite metrics") { val p = Fake(); val r = measure(p); check(p.sawNonzero && r.meanUs.isFinite() && r.budgetUs > 0) }
    test("bypass rejected") { check(runCatching { measure(Fake(false)) }.isFailure) }
    test("partial input rejected") { check(runCatching { measure(Fake(behavior = 1)) }.isFailure) }
    test("empty output rejected") { check(runCatching { measure(Fake(behavior = 2)) }.isFailure) }
    test("unsupported encoding rejected") { check(runCatching { measure(Fake(), fmt.copy(encoding = -1)) }.isFailure) }
    test("invalid buffer rejected") { check(runCatching { measure(Fake(), frames = 0) }.isFailure) }
    println("$count/6 host benchmark contract tests PASS; no performance certification")
    verifyTier2IntegerSelection()
}

private fun verifyTier2IntegerSelection() {
    fun select(bits: Int, vararg encodings: Int) = Wave2Android14BitPerfectPolicy.selectProfile(
        34, true, false, org.michimusic.core.models.AudioProcessingMode.TRANSPARENT,
        false, 96000, bits, 12, encodings.map { HalBitPerfectProfileCandidate(96000, it, 12, true) }
    ).selectedProfile?.encoding
    check(select(24, 4) == null)
    check(select(32, 21, 2) == null)
    check(select(24, 22, 21, 4) == 21)
    check(select(24, 22) == 22)
    check(select(0, 21) == null)
    println("5/5 integer profile selection cases PASS (Android constants stub)")
}
