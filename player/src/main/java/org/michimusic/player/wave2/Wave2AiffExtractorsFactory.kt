package org.michimusic.player.wave2

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory

/** Add one AIFF extractor before stock Media3 extractors; no second player/sink is created. */
@OptIn(UnstableApi::class)
internal class Wave2AiffExtractorsFactory : ExtractorsFactory {
    private val stock = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
    override fun createExtractors(): Array<Extractor> = adapt(stock.createExtractors(), false)
    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        adapt(stock.createExtractors(uri, responseHeaders), uri.scheme in setOf("file", "content"))

    private fun adapt(extractors: Array<Extractor>, local: Boolean): Array<Extractor> {
        val nativeEnabled = org.michimusic.player.BuildConfig.WAVE2_NATIVE_LOSSLESS
        if (nativeEnabled) check(Wave2NativeLossless.available) { "Native lossless build cannot load ABI 1" }
        val adapted = extractors.map { original ->
            val mp4 = original is androidx.media3.extractor.mp4.Mp4Extractor
            val inspected = if (mp4 && local) Wave2AacGaplessExtractor(original) else original
            if (nativeEnabled && (mp4 || original is androidx.media3.extractor.flac.FlacExtractor))
                Wave2NativeLosslessExtractor(inspected) else inspected
        }.toTypedArray()
        return arrayOf<Extractor>(MichiAiffCleanRoomExtractor(), *adapted)
    }
}
