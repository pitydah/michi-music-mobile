package org.michimusic.mobile.playback

import org.michimusic.player.UI9LocalControlResult

/** Main-thread presentation ownership, independent of actual command authority. */
internal class UI9NoticeLease {
    internal class Attempt internal constructor() { internal var finished = false }
    private var latest: Attempt? = null
    fun begin(): Attempt = Attempt().also { latest = it }
    fun current(attempt: Attempt): Boolean = latest === attempt
    fun pending(): Boolean = latest?.finished == false
    fun finish(attempt: Attempt): Boolean {
        if (!current(attempt) || attempt.finished) return false
        attempt.finished = true
        return true
    }
    fun retire() { latest = null }
}
internal const val UI9_LOCAL_QUEUE_EDIT_WAITING = "Cambio de cola en curso"

internal fun ui9SelectionReceiptFeedback(result: UI9LocalControlResult): UI9ResultFeedback? = when (result) {
    UI9LocalControlResult.CONFIRMED -> UI9ResultFeedback.CONFIRMED
    UI9LocalControlResult.REJECTED -> UI9ResultFeedback.REJECTED
    UI9LocalControlResult.ACCEPTED -> null
}
internal fun ui9SelectionReceiptNotice(result: UI9LocalControlResult): String = when (result) {
    UI9LocalControlResult.CONFIRMED -> "Reproducción de la selección observada"
    UI9LocalControlResult.REJECTED -> "La selección no fue autorizada"
    UI9LocalControlResult.ACCEPTED -> "Orden admitida; reproducción aún no confirmada"
}
