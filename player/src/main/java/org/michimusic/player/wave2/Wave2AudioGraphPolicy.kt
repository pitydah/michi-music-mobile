package org.michimusic.player.wave2

/** Pure architecture gate, not a runtime DSP processing graph. */
data class Wave2AudioGraphRequest(
    val bitPerfectRequested: Boolean,
    val isLocalEndpoint: Boolean,
    val replayGain: Boolean,
    val peq: Boolean,
    val crossfeed: Boolean,
    val sampleRateConversion: Boolean,
    val dithering: Boolean,
    val softwareVolume: Boolean,
    /** Distinguish a remote host (no local decode) from Michi Stream (local RTP decode). */
    val remoteHostOwnsDecoder: Boolean = false,
)

enum class Wave2AudioGraphConflict {
    REMOTE_ENDPOINT, DSP_CONFLICTS_WITH_BIT_PERFECT,
    REPLAYGAIN_CONFLICTS_WITH_BIT_PERFECT, CONVERSION_CONFLICTS_WITH_BIT_PERFECT,
    SOFTWARE_VOLUME_CONFLICTS_WITH_BIT_PERFECT, USB_RUNTIME_NOT_CERTIFIED,
}

object Wave2AudioGraphPolicy {
    fun conflicts(request: Wave2AudioGraphRequest): Set<Wave2AudioGraphConflict> {
        if (!request.bitPerfectRequested) return emptySet()
        return buildSet {
            if (!request.isLocalEndpoint) add(Wave2AudioGraphConflict.REMOTE_ENDPOINT)
            if (request.peq || request.crossfeed) add(Wave2AudioGraphConflict.DSP_CONFLICTS_WITH_BIT_PERFECT)
            if (request.replayGain) add(Wave2AudioGraphConflict.REPLAYGAIN_CONFLICTS_WITH_BIT_PERFECT)
            if (request.sampleRateConversion || request.dithering) add(Wave2AudioGraphConflict.CONVERSION_CONFLICTS_WITH_BIT_PERFECT)
            if (request.softwareVolume) add(Wave2AudioGraphConflict.SOFTWARE_VOLUME_CONFLICTS_WITH_BIT_PERFECT)
            // Product policy: no bit-perfect claim until evidence + ADR revision.
            add(Wave2AudioGraphConflict.USB_RUNTIME_NOT_CERTIFIED)
        }
    }
}

/** Order contract for the future real-time host; these are descriptive, not executable nodes. */
enum class Wave2AudioStage {
    DECODER, REPLAYGAIN_PREAMP, RTP_TAP, PERSONAL_PEQ, PERSONAL_CROSSFEED,
    SAMPLE_RATE_CONVERSION, TPDF_DITHER, OUTPUT_SINK, NETWORK_SINK,
}

fun Wave2AudioGraphRequest.plannedStages(): List<Wave2AudioStage> {
    check(!bitPerfectRequested) { "No uncertified bit-perfect processing graph may be constructed" }
    if (remoteHostOwnsDecoder) return emptyList() // Remote authority owns its own signal graph.
    return buildList {
        add(Wave2AudioStage.DECODER)
        if (replayGain) add(Wave2AudioStage.REPLAYGAIN_PREAMP)
        add(Wave2AudioStage.RTP_TAP)
        if (isLocalEndpoint) {
            if (peq) add(Wave2AudioStage.PERSONAL_PEQ)
            if (crossfeed) add(Wave2AudioStage.PERSONAL_CROSSFEED)
        }
        if (isLocalEndpoint) {
            if (sampleRateConversion) add(Wave2AudioStage.SAMPLE_RATE_CONVERSION)
            if (dithering) add(Wave2AudioStage.TPDF_DITHER)
            add(Wave2AudioStage.OUTPUT_SINK)
        } else {
            add(Wave2AudioStage.NETWORK_SINK) // Michi Stream: RTP originates before personal DSP.
        }
    }
}
