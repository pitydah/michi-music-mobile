package org.michimusic.mobile.ui.components

internal enum class UI9NativeContactEvent { DOWN, MOVE, POINTER_DOWN, POINTER_UP, UP, CANCEL, OTHER }
internal enum class UI9NativeContactDecision { FORWARD, CANCEL_AND_SUPPRESS, SUPPRESS, FORWARD_CANCEL }

/** One native pointer stream, including controls implemented by Material3/Android.
 * Do not interpret system gestures or hover/keyboard; preserve the first pointer's
 * accepted live edits, but never deliver a terminal up from a multi-pointer stream. */
internal class UI9NativeTouchPolicy {
    private var active = false
    private var suppressed = false
    /** Explicit cancellation (navigation or loss of native window focus). */
    fun invalidate(): Boolean {
        val notify = active
        active = false; suppressed = true
        return notify
    }
    fun decide(event: UI9NativeContactEvent, count: Int): UI9NativeContactDecision {
        if (event == UI9NativeContactEvent.OTHER) return UI9NativeContactDecision.FORWARD
        if (event == UI9NativeContactEvent.DOWN) {
            active = count == 1
            suppressed = !active
            return if (active) UI9NativeContactDecision.FORWARD else UI9NativeContactDecision.SUPPRESS
        }
        if (event == UI9NativeContactEvent.CANCEL) {
            val result = if (suppressed) UI9NativeContactDecision.SUPPRESS else UI9NativeContactDecision.FORWARD_CANCEL
            active = false; suppressed = false
            return result
        }
        if (suppressed || !active) {
            if (event == UI9NativeContactEvent.UP) { active = false; suppressed = false }
            return UI9NativeContactDecision.SUPPRESS
        }
        if (event == UI9NativeContactEvent.POINTER_DOWN || event == UI9NativeContactEvent.POINTER_UP || count != 1) {
            active = false; suppressed = event != UI9NativeContactEvent.UP
            return UI9NativeContactDecision.CANCEL_AND_SUPPRESS
        }
        if (event == UI9NativeContactEvent.UP) active = false
        return UI9NativeContactDecision.FORWARD
    }
}
