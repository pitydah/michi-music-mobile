package org.michimusic.player

/**
 * Result of asking the product owner whether a local Play may reach the engine.
 *
 * This is deliberately not a Boolean: a denial, a revoked context, and a
 * recovery transaction that already owns the Play all require different caller
 * behavior. Only [Allowed] lets the caller issue the final Play.
 */
internal sealed interface LocalPlayAdmission {
    /** The caller may execute exactly one Play after its own post-admission checks. */
    data object Allowed : LocalPlayAdmission

    /** No Play may be issued; the caller must leave recovery/pause state intact. */
    data object Rejected : LocalPlayAdmission

    /** Another authority owns the Play/recovery transaction; the caller must not play or pause. */
    data object PlaybackHandled : LocalPlayAdmission

    /**
     * A real asynchronous recovery transaction owns the eventual Play.
     * [transactionId] identifies it; the caller must not issue a second Play.
     */
    data class RecoveryPending(val transactionId: Long) : LocalPlayAdmission

    /** The controller, queue, route or session was revoked before dispatch. */
    data object Revoked : LocalPlayAdmission
}

/**
 * Typed reason explaining why a local Play or post-detach recovery was declined.
 * Never conflates missing destination, stale occurrence, active rebuild, or missing gesture.
 */
enum class LocalPlayRejectionReason(val userMessageEs: String) {
    NO_MEDIA_DESTINATION("No hay una salida de audio disponible. Conecta un dispositivo o revisa la conexión"),
    DESTINATION_REMOVED("La salida seleccionada se desconectó. Vuelve a elegir destino"),
    OWNER_CHANGED("El propietario de reproducción cambió; vuelve a pulsar Play"),
    OCCURRENCE_CHANGED("La pista actual cambió; vuelve a pulsar Play"),
    QUEUE_SNAPSHOT_STALE("La cola cambió; vuelve a pulsar Play"),
    RECOVERY_IN_PROGRESS("Preparando salida de audio…"),
    REVOKED_BY_PAUSE("Reanudación cancelada; la reproducción sigue en pausa"),
    PREPARE_FAILED("No se pudo preparar la salida de audio. Reintentar"),
    ROUTE_NOT_CONFIRMED("Android todavía no confirmó la salida de audio"),
    DEVICE_PERMISSION_REQUIRED("Se requiere permiso del dispositivo USB para esta salida"),
    MODE_RELEASE_PENDING("Liberando modo de audio anterior; intenta nuevamente"),
    GESTURE_REQUIRED("Pulsa Play en Michi para continuar en este teléfono"),
    SERVICE_DISCONNECTED("El motor de reproducción no está conectado"),
    UNSUPPORTED_MODE("Modo de audio no disponible para esta salida"),
    TIMEOUT("Tiempo de espera agotado al preparar la salida. Reintentar"),
}
