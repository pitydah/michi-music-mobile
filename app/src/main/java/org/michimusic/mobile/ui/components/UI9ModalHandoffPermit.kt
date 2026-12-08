package org.michimusic.mobile.ui.components

/** Main-thread one-shot transition from the current modal to its owner. */
internal class UI9ModalHandoffPermit(private val live: () -> Boolean, private val uncovered: () -> Boolean) {
    private var consumed = false
    fun valid(): Boolean = !consumed && live()
    fun ready(): Boolean = valid() && uncovered()
    fun consume(): Boolean {
        if (!ready()) return false
        consumed = true
        return true
    }
}
