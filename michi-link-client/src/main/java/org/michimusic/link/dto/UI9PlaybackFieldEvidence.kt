package org.michimusic.link.dto

/** Evidence from fields actually present on the wire. Defaults in legacy DTOs are
 * useful for display compatibility, but must never confirm a command. */
data class UI9PlaybackFieldEvidence(val playing: Boolean?, val shuffle: Boolean?, val repeat: Int?) {
    companion object {
        fun fromFields(state: String?, playing: Boolean?, shuffle: Boolean?, repeat: String?): UI9PlaybackFieldEvidence {
            val statePlaying = when (state) {
                "playing" -> true
                "paused", "stopped" -> false
                else -> null
            }
            val observed = when {
                state != null && statePlaying == null -> null
                statePlaying != null && playing != null && statePlaying != playing -> null
                else -> statePlaying ?: playing
            }
            return UI9PlaybackFieldEvidence(observed, shuffle, when (repeat) {
                "off" -> 0
                "one" -> 1
                "all" -> 2
                else -> null
            })
        }
    }
}
