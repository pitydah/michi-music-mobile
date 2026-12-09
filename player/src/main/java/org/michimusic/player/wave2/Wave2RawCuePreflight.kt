package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.PositionHolder

/** Bounded, stopped local metadata inspection. Uses exactly the playback
 * extractors' header logic, but never initializes their output. */
@OptIn(UnstableApi::class)
internal object Wave2RawCuePreflight {
    fun inspect(kind: String, window: Wave2CueExactPcmWindow,
        open: (Long, (ExtractorInput) -> Unit) -> Unit,
        checkpoint: () -> Unit = {}): Wave2RawCueGeometry {
        if (kind == "aiff") {
            var proof: Wave2RawCueGeometry.Aiff? = null
            checkpoint()
            open(0L) { input ->
                checkpoint()
                proof = MichiAiffCleanRoomExtractor(window,null).inspectHeader(input)
            }
            checkpoint()
            return requireNotNull(proof).also { require(it.validFor(window)) }
        }
        require(kind == "wav")
        val extractor = MichiWavExactExtractor(window,{_,_->error("inspection cannot confirm PCM")})
        val seek = PositionHolder()
        var position = 0L
        var steps = 0
        repeat(128) {
            checkpoint()
            open(position) { input ->
                require(input.position == position)
                while (true) {
                    checkpoint()
                    require(++steps <= 2048) { "WAV inspection step budget" }
                    when (extractor.inspectStep(input,seek)) {
                        Extractor.RESULT_END_OF_INPUT -> break
                        Extractor.RESULT_SEEK -> { position=seek.position; break }
                        Extractor.RESULT_CONTINUE -> Unit
                        else -> error("unexpected WAV inspection result")
                    }
                }
            }
            checkpoint()
            extractor.inspectedGeometry()?.let { require(it.validFor(window)); return it }
        }
        error("WAV inspection reopen budget")
    }
}
