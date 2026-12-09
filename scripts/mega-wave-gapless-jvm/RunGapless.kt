package org.michimusic.player.wave2

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private object R16Checks {
    var count = 0
    fun yes(ok: Boolean, name: String) {
        if (!ok) error("R16_GAPLESS:$name")
        count++
    }
}
private fun track(id: String, rate: Int = 44100, channels: Int = 2, delay: Int = 0,
    padding: Int = 0) = Wave2GaplessPcmStitcher.Track(id, rate, channels, delay, padding, true)
private fun waveform(frames: Int, channels: Int = 2, phase: Int = 0): FloatArray =
    FloatArray(frames * channels) { i ->
        val frame = phase + i / channels
        (sin(frame * 2.0 * PI / 61.0) * if (i % channels == 0) .75 else .25).toFloat()
    }
private fun concat(vararg parts: FloatArray) = parts.fold(floatArrayOf()) { a, b -> a + b }
private fun oneShot(input: FloatArray, trim: Int, pad: Int): FloatArray =
    input.copyOfRange(trim * 2, input.size - pad * 2)

fun main() {
    val a = waveform(503)
    val b = waveform(715, phase = 503)
    val expected = concat(oneShot(a, 11, 17), oneShot(b, 7, 23))
    for (target in listOf(44100, 48000, 96000, 16000)) {
        val joined = Wave2GaplessPcmStitcher(44100, 2, target)
        joined.beginTrack(track("occA", delay = 11, padding = 17))
        val outputs = mutableListOf<FloatArray>()
        outputs += joined.push(a.copyOfRange(0, 14))
        outputs += joined.push(a.copyOfRange(14, 62))
        outputs += joined.push(a.copyOfRange(62, 670))
        outputs += joined.push(a.copyOfRange(670, a.size))
        R16Checks.yes(joined.endTrack(), "first closed $target")
        joined.beginTrack(track("occB", delay = 7, padding = 23))
        outputs += joined.push(b.copyOfRange(0, 4))
        outputs += joined.push(b.copyOfRange(4, 302))
        outputs += joined.push(b.copyOfRange(302, b.size))
        R16Checks.yes(joined.endTrack(), "second closed $target")
        outputs += joined.finishStream()
        val actual = outputs.fold(floatArrayOf()) { acc, c -> acc + c }
        val reference = if (target == 44100) expected else
            Wave2SincPcmResampler(44100, target, 2).process(expected, endOfStream = true)
        R16Checks.yes(actual.contentEquals(reference), "album PCM equals continuous SRC $target")
        R16Checks.yes(joined.keptInputFrames == expected.size / 2L, "exact kept frames $target")
        R16Checks.yes(joined.tracksCompleted == 2L, "two authentic tracks $target")
        R16Checks.yes(joined.isClosed, "EOS only after whole album $target")
        R16Checks.yes(runCatching { joined.push(floatArrayOf()) }.isFailure, "no PCM after EOS $target")
        R16Checks.yes(runCatching { joined.beginTrack(track("C")) }.isFailure, "no new track after EOS $target")
        R16Checks.yes(actual.all { it.isFinite() }, "no NaN $target")
    }
    run {
        val st = Wave2GaplessPcmStitcher(48000, 1)
        st.beginTrack(track("tail", 48000, 1, 0, 4))
        R16Checks.yes(st.push(floatArrayOf(1f,2f,3f)).isEmpty(), "padding spans chunk")
        R16Checks.yes(st.push(floatArrayOf(4f,5f,6f)).contentEquals(floatArrayOf(1f,2f)), "bounded tail exposes first")
        R16Checks.yes(st.endTrack(), "track valid")
        R16Checks.yes(st.finishStream().isEmpty(), "no fake padding")
    }
    run {
        val st = Wave2GaplessPcmStitcher(48000, 1)
        st.beginTrack(track("short", 48000, 1, 4, 4))
        st.push(floatArrayOf(1f,2f,3f))
        R16Checks.yes(!st.endTrack(), "corrupt truncated track rejected")
        R16Checks.yes(st.isFaulted, "fault sticky")
        R16Checks.yes(runCatching { st.finishStream() }.isFailure, "no completed fake album")
        R16Checks.yes(runCatching { st.beginTrack(track("retry",48000,1)) }.isFailure, "no stale retry")
    }
    run {
        val st = Wave2GaplessPcmStitcher(48000, 1)
        st.beginTrack(track("x",48000,1))
        R16Checks.yes(runCatching{st.beginTrack(track("y",48000,1))}.isFailure, "active track exclusive")
        R16Checks.yes(runCatching{st.push(floatArrayOf(Float.NaN))}.isFailure, "invalid NaN")
        R16Checks.yes(st.push(floatArrayOf(1f,2f)).contentEquals(floatArrayOf(1f,2f)), "rejected input didn't corrupt state")
        R16Checks.yes(st.endTrack(), "finish valid")
        R16Checks.yes(runCatching{st.beginTrack(track("x",48000,1))}.isFailure, "no duplicate occurrence")
        R16Checks.yes(runCatching{st.beginTrack(track("y",44100,1))}.isFailure, "no format mismatch")
        R16Checks.yes(runCatching{st.beginTrack(track("y",48000,2))}.isFailure, "no channel mismatch")
        R16Checks.yes(runCatching{st.beginTrack(track("y",48000,1).copy(containsUntrimmedCodecPriming=false))}.isFailure,
            "no double trim of Media3 decoded PCM")
        R16Checks.yes(runCatching{st.beginTrack(track("y",48000,1,-1,0))}.isFailure, "no negative delay")
        R16Checks.yes(runCatching{st.beginTrack(track("y",48000,1,0,8193))}.isFailure, "padding bounded")
        R16Checks.yes(runCatching{st.beginTrack(track("  ",48000,1))}.isFailure, "nonblank occurrence")
        st.abort()
        R16Checks.yes(runCatching{st.finishStream()}.isFailure, "abort is terminal")
    }
    run {
        val st = Wave2GaplessPcmStitcher(44100, 2)
        st.beginTrack(track("partial"))
        R16Checks.yes(runCatching { st.push(floatArrayOf(1f)) }.isFailure, "reject half frame")
        R16Checks.yes(st.push(floatArrayOf(1f,2f)).contentEquals(floatArrayOf(1f,2f)), "partial rejection atomic")
        R16Checks.yes(st.endTrack(), "full frame accepted")
        R16Checks.yes(st.finishStream().isEmpty(), "direct stream no SRC padding")
    }
    run {
        val st = Wave2GaplessPcmStitcher(48000, 1)
        for (occ in listOf("alpha", "beta", "gamma")) {
            st.beginTrack(track(occ, 48000, 1))
            st.push(floatArrayOf(0.1f, 0.2f))
            R16Checks.yes(st.endTrack(), "completed occurrence $occ")
        }
        R16Checks.yes(runCatching { st.beginTrack(track("alpha",48000,1)) }.isFailure,
            "reject nonadjacent repeated occurrence")
        st.beginTrack(track("delta",48000,1))
        st.push(floatArrayOf(0.4f))
        R16Checks.yes(st.endTrack(), "new distinct occurrence remains allowed")
        st.finishStream()
    }
    run {
        val st = Wave2GaplessPcmStitcher(48000, 1)
        st.beginTrack(track("priming-only", 48000, 1, delay=2, padding=2))
        st.push(floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f))
        R16Checks.yes(!st.endTrack(), "no phantom silent occurrence after exact trim")
        R16Checks.yes(st.isFaulted, "zero kept PCM fails the gapless epoch")
    }
    R16Checks.yes(R16Checks.count >= 50, "adequate coverage")
    println("MEGA_WAVE_R16_GAPLESS_PCM=${R16Checks.count}/${R16Checks.count} PASS")
}
