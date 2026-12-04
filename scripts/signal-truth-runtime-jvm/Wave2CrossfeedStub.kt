package org.michimusic.player.wave2

/** Only the shape required by the offline Signal Truth tracker tests.
 * Production uses Wave2CrossfeedAudioProcessor in :player, not this stub.
 */
class Wave2CrossfeedAudioProcessor {
    var isApplied: Boolean = false
    var framesProcessed: Long = 0L
    fun invalidateOccurrenceEvidence() = invalidateRenderEvidence()
    fun invalidateRenderEvidence() {
        isApplied = false
        framesProcessed = 0L
    }
}
