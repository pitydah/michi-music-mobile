package org.michimusic.player.wave2

import androidx.media3.extractor.Extractor

/** Only to typecheck the unused optional native branch of the stock factory.
 * Native lossless behavior is exercised by mega-wave-lossless-jvm, not here. */
internal object Wave2NativeLossless { const val available = false }
internal class Wave2NativeLosslessExtractor(delegate: Extractor) : Extractor by delegate {
    init { error("Native lossless is not available in the AIFF-only harness") }
}

/** Host harness checks only that the AIFF extractor is prepended to stock.
 * AAC gapless behavior has its own host harness and is not exercised here. */
internal class Wave2AacGaplessExtractor(delegate: Extractor) : Extractor by delegate
