package org.michimusic.player.wave2
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
internal object Wave2NativeLossless { var available = false }
internal class Wave2AiffExtractorsFactory : ExtractorsFactory { override fun createExtractors() = emptyArray<Extractor>() }
internal class Wave2NativeLosslessExtractor(val delegate: Extractor, val exactCue: Wave2CueExactPcmWindow? = null,
    val confirmExactCue: ((String, Wave2CueExactPcmWindow.Bounds) -> Boolean)? = null,
    val confirmAlacMetadata: ((String) -> Boolean)? = null) : Extractor

internal class MichiAiffCleanRoomExtractor(val exactCue: Wave2CueExactPcmWindow?,
    val confirmExactCue: ((Wave2AiffPcm.AudioInfo, Wave2CueExactPcmWindow.Bounds) -> Boolean)?, val rawMarker: ((Int,Int,Int) -> String?)? = null, val confirmGeometry: ((Wave2RawCueGeometry.Aiff)->Boolean)? = null,
    val onExactFailure: (() -> Unit)? = null) : Extractor

internal class MichiWavExactExtractor(val exactCue: Wave2CueExactPcmWindow,
    val confirmExactCue: (Wave2WavPcm.AudioInfo, Wave2CueExactPcmWindow.Bounds) -> Boolean, val rawMarker: ((Int,Int,Int) -> String?)? = null, val onExactFailure: (() -> Unit)? = null) : Extractor
