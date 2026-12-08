package org.michimusic.mobile.playback

import org.michimusic.data.repository.PlaylistReorderResult

/** Persisted change, no-op, conflict and uncertain completion are distinct. */
internal fun ui9PlaylistReorderFeedback(result: PlaylistReorderResult?): UI9ResultFeedback? = when (result) {
    PlaylistReorderResult.Applied -> UI9ResultFeedback.CONFIRMED
    PlaylistReorderResult.Conflict -> UI9ResultFeedback.REJECTED
    PlaylistReorderResult.Unchanged, null -> null
}

internal fun ui9PlaylistReorderNotice(result: PlaylistReorderResult?): String = when (result) {
    PlaylistReorderResult.Applied -> "Orden guardado"
    PlaylistReorderResult.Conflict -> "No se pudo cambiar el orden: playlist modificada u operación en curso"
    PlaylistReorderResult.Unchanged -> "El orden no cambió"
    null -> "No se pudo verificar el orden guardado"
}
