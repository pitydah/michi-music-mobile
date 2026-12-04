package org.michimusic.player.wave2

/** A Bluetooth audio route is not proof that the current codec is LDAC, AAC or LC3. */
enum class Wave2WirelessTransport { A2DP, LE_AUDIO, NON_BLUETOOTH, UNKNOWN, REMOTE_HOST }
enum class Wave2CodecEvidence { NONE, USER_DECLARED, SYSTEM_NEGOTIATED, EXTERNAL_MEASURED }

data class Wave2WirelessSignalObservation(
    val transport: Wave2WirelessTransport,
    val routeObserved: Boolean,
    val negotiatedCodec: String? = null,
    val codecEvidence: Wave2CodecEvidence = Wave2CodecEvidence.NONE,
)

data class Wave2WirelessSignalPresentation(
    val routeLabel: String,
    val codecLabel: String,
    val confidenceNote: String,
    val isCodecVerified: Boolean,
    val isBluetoothRoute: Boolean,
)

/** Pure and fail-closed: no privileged API, guessed LDAC, or background Bluetooth scanning. */
object Wave2WirelessSignalPolicy {
    fun describe(isLocal: Boolean, input: Wave2WirelessSignalObservation): Wave2WirelessSignalPresentation {
        if (!isLocal || input.transport == Wave2WirelessTransport.REMOTE_HOST) {
            return Wave2WirelessSignalPresentation("Salida de receptor remoto", "No observado",
                "El teléfono no conoce ni certifica el códec Bluetooth del host remoto.", false, false)
        }
        val bluetooth = input.transport == Wave2WirelessTransport.A2DP ||
            input.transport == Wave2WirelessTransport.LE_AUDIO
        if (!input.routeObserved || input.transport == Wave2WirelessTransport.UNKNOWN) {
            return Wave2WirelessSignalPresentation("Ruta no confirmada", "No observado",
                "La detección o selección de auriculares no demuestra una ruta de salida efectiva.", false, false)
        }
        if (!bluetooth) {
            return Wave2WirelessSignalPresentation("Salida local no Bluetooth", "No aplica",
                "La transmisión Bluetooth no forma parte de esta ruta de audio.", false, false)
        }
        val route = if (input.transport == Wave2WirelessTransport.A2DP)
            "Bluetooth A2DP (ruta Android)" else "Bluetooth LE Audio (ruta Android)"
        val trusted = input.codecEvidence == Wave2CodecEvidence.SYSTEM_NEGOTIATED ||
            input.codecEvidence == Wave2CodecEvidence.EXTERNAL_MEASURED
        val codec = input.negotiatedCodec?.trim()?.takeIf { it.isNotBlank() && it.length <= 32 }
        // Do not elevate a user declaration, a device name or a speculative capability to a codec observation.
        if (!trusted || codec == null) return Wave2WirelessSignalPresentation(route,
            "Códec negociado no observable", "LDAC/AAC/SBC/LC3 no se infieren de la ruta: Android restringe la API A2DP de estado de códec.",
            false, true)
        // System negotiated is observed software state; external measured can be verified separately.
        return Wave2WirelessSignalPresentation(route, codec,
            if (input.codecEvidence == Wave2CodecEvidence.EXTERNAL_MEASURED)
                "Códec contrastado con una observación externa identificada; no demuestra bit-perfect."
            else "Códec informado por una fuente autorizada del sistema; no demuestra bit-perfect.",
            input.codecEvidence == Wave2CodecEvidence.EXTERNAL_MEASURED, true)
    }
}
