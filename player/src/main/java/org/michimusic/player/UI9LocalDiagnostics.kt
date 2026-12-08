package org.michimusic.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Deliberately closed vocabulary. No title, path, track ID, URI, token or exception payload. */
enum class UI9DiagnosticEvent(val label: String) {
    SELECTION_REQUESTED("Selección solicitada"),
    SELECTION_INSTALLED("Selección instalada; audio no certificado"),
    SELECTION_REJECTED("Selección rechazada"),
    SELECTION_CANCELLED("Selección cancelada"),
    QUEUE_EDIT_CONFIRMED("Cambio de cola observado"),
    QUEUE_EDIT_REJECTED("Cambio de cola rechazado"),
    EXTERNAL_REQUESTED("Selección externa solicitada"),
    EXTERNAL_INSTALLED("Selección externa instalada"),
    EXTERNAL_REJECTED("Selección externa rechazada"),
    EXTERNAL_CANCELLED("Solicitud externa invalidada"),
    TRANSPORT_TARGET_REJECTED("Control con destino obsoleto rechazado"),
    ROW_GESTURE_CANCELLED("Gesto de fila cancelado"),
    ROW_GESTURE_REJECTED("Pulsación de fila rechazada"),
    REMOTE_ACCEPTED("Orden remota aceptada; ejecución no confirmada"),
    REMOTE_CONFIRMED("Estado remoto observado"),
    REMOTE_UNCONFIRMED("Orden remota no confirmada"),
}

data class UI9DiagnosticEntry(val ordinal: Long, val event: UI9DiagnosticEvent)
data class UI9DiagnosticSnapshot(val enabled: Boolean = false, val entries: List<UI9DiagnosticEntry> = emptyList())

internal class UI9DiagnosticBuffer(private val capacity: Int = 64) {
    init { require(capacity in 1..64) }
    private val mutable = MutableStateFlow(UI9DiagnosticSnapshot())
    val state: StateFlow<UI9DiagnosticSnapshot> = mutable.asStateFlow()
    private var ordinal = 0L

    @Synchronized fun setEnabled(enabled: Boolean) {
        if (mutable.value.enabled == enabled) return
        ordinal = 0L
        mutable.value = UI9DiagnosticSnapshot(enabled)
    }

    @Synchronized fun clear() {
        ordinal = 0L
        mutable.value = UI9DiagnosticSnapshot(mutable.value.enabled)
    }

    @Synchronized fun record(event: UI9DiagnosticEvent) {
        val before = mutable.value
        if (!before.enabled) return
        val next = UI9DiagnosticEntry(++ordinal, event)
        mutable.value = before.copy(entries = (before.entries + next).takeLast(capacity))
    }
}

/** In-memory only, off by default. No file, telemetry, worker, timer or network call. */
object UI9LocalDiagnostics {
    private val buffer = UI9DiagnosticBuffer()
    val state: StateFlow<UI9DiagnosticSnapshot> = buffer.state
    fun setEnabled(enabled: Boolean) = buffer.setEnabled(enabled)
    fun clear() = buffer.clear()
    fun record(event: UI9DiagnosticEvent) = buffer.record(event)
}
