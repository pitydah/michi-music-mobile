package org.michimusic.player.wave2

/** USB Host inventory facts, not a negotiated audio capability or an output lease. */
data class Wave2UsbHostEndpointFacts(val transferType: Int, val direction: Int)

data class Wave2UsbHostInterfaceFacts(
    val interfaceClass: Int,
    val interfaceSubclass: Int,
    val interfaceProtocol: Int,
    val alternateSetting: Int,
    val endpoints: List<Wave2UsbHostEndpointFacts>,
)

data class Wave2UsbHostClassification(
    val audioStreamingAlternates: Int,
    val isochronousOutputEndpoints: Int,
    val advertisesUac2Protocol: Boolean,
    val hasIsoOutCandidate: Boolean,
) {
    /** Presence of a candidate does NOT mean the backend can claim an exclusive lease. */
    val shouldInvestigate: Boolean get() = audioStreamingAlternates > 0
}

object Wave2UsbHostClassifier {
    private const val AUDIO_CLASS = 1
    private const val AUDIO_STREAMING_SUBCLASS = 2
    private const val ISOC_TRANSFER = 1
    private const val USB_OUT = 0
    private const val UAC2_PROTOCOL = 0x20

    fun classify(interfaces: List<Wave2UsbHostInterfaceFacts>): Wave2UsbHostClassification {
        var streaming = 0
        var isoOut = 0
        var uac2 = false
        for (intf in interfaces.take(64)) {
            if (intf.interfaceClass != AUDIO_CLASS || intf.interfaceSubclass != AUDIO_STREAMING_SUBCLASS) continue
            streaming++
            if (intf.interfaceProtocol == UAC2_PROTOCOL) uac2 = true
            for (endpoint in intf.endpoints.take(32)) {
                if (endpoint.transferType == ISOC_TRANSFER && endpoint.direction == USB_OUT) isoOut++
            }
        }
        return Wave2UsbHostClassification(streaming, isoOut, uac2, isoOut > 0)
    }
}

data class Wave2UsbHostDeviceEvidence(
    val vendorId: Int,
    val productId: Int,
    val permissionGranted: Boolean,
    val classification: Wave2UsbHostClassification,
) {
    init { require(vendorId in 0..65535 && productId in 0..65535) }

    val summary: String get() = when {
        !classification.shouldInvestigate -> "Sin interfaz AudioStreaming declarada"
        classification.hasIsoOutCandidate && !permissionGranted -> "Posible audio USB; permiso no concedido"
        classification.hasIsoOutCandidate -> "Endpoint isócrono OUT anunciado; sin negociación"
        else -> "AudioStreaming declarado; endpoint OUT no observado"
    }
}

data class Wave2UsbHostSnapshot(
    val hostApiAvailable: Boolean,
    val devices: List<Wave2UsbHostDeviceEvidence> = emptyList(),
    val error: String? = null,
    val limitsReached: Boolean = false,
) {
    val audioCandidates: List<Wave2UsbHostDeviceEvidence> get() =
        devices.filter { it.classification.shouldInvestigate }
}
