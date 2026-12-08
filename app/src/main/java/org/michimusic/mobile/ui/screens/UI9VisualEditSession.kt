package org.michimusic.mobile.ui.screens

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.michimusic.mobile.ui.components.UI9ModalGate
import org.michimusic.mobile.screens.PlaylistItem
import org.michimusic.data.repository.UI9PlaylistEditSnapshot

/** Per-opening authority. The IO worker sees only the attempt token, not Compose state. */
internal class UI9VisualEditSession(item: PlaylistItem, val baseline: PlaylistVisualState) {
    val target = UI9PlaylistEditSnapshot(item.id, item.name, item.trackCount, item.trackIds)
    private val gate = UI9ModalGate()
    private val active = AtomicBoolean(true)
    private class Attempt(val token: Any, val committing: Boolean = false)
    private val permitted = AtomicReference<Attempt?>(null)
    val busy: Boolean get() = gate.isBusy
    fun matches(item: PlaylistItem?): Boolean = item != null && target.matches(item.id, item.name, item.trackCount, item.trackIds)
    fun begin(): Any? {
        if (!active.get()) return null
        val token = gate.begin() ?: return null
        permitted.set(Attempt(token))
        return token
    }
    fun permits(token: Any): Boolean = permitted.get()?.let { it.token === token && !it.committing } == true
    /** One linearization point immediately before the existing preferences commit. */
    fun claimCommit(token: Any): Boolean {
        val attempt = permitted.get() ?: return false
        if (attempt.token !== token || attempt.committing) return false
        return permitted.compareAndSet(attempt, Attempt(token, committing = true))
    }
    /** Invalidate an observed stale target without discarding the visible result of an admitted commit. */
    fun revokeBeforeCommit() {
        val attempt = permitted.get() ?: return
        if (!attempt.committing) permitted.compareAndSet(attempt, null)
    }
    fun finish(token: Any, success: Boolean): Boolean {
        if (!gate.finish(token, success)) return false
        val attempt = permitted.get()
        if (attempt?.token === token) permitted.compareAndSet(attempt, null)
        if (success) active.set(false)
        return true
    }
    fun hasClaimedCommit(token: Any): Boolean = permitted.get()?.let { it.token === token && it.committing } == true
    fun finishUncertain(token: Any): Boolean {
        if (!gate.finishUncertain(token)) return false
        val attempt = permitted.get()
        if (attempt?.token === token) permitted.compareAndSet(attempt, null)
        return true
    }
    fun tryClose(): Boolean {
        if (!gate.tryClose()) return false
        invalidate()
        return true
    }
    fun invalidate() { permitted.set(null); active.set(false); gate.invalidate() }
}
