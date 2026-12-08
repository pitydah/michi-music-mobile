package org.michimusic.mobile.navigation

/** Scoped to one NavBackStackEntry. A normal touch opening records no keyboard focus. */
internal class UI9FocusReturnLedger<K : Any> {
    private var candidate: K? = null
    private var pending: Pair<Any, K>? = null
    fun record(key: K?) { candidate = key }
    fun prepare(activation: Any, matches: (K) -> Boolean) {
        pending = candidate?.takeIf(matches)?.let { activation to it }
        candidate = null
    }
    fun discardCandidate() { candidate = null }
    fun cancel(activation: Any) { if (pending?.first === activation) pending = null }
    fun takeOnReturn(activation: Any): K? {
        val receipt = pending ?: return null
        if (receipt.first === activation) return null
        pending = null
        return receipt.second
    }
}
