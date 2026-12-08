package org.michimusic.mobile.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

internal class UI9GestureAuthority(private val lifetime: UI9GestureLifetime,
                                    private val window: UI9TouchScopeState?,
                                    private val lifecycle: Lifecycle,
                                    private val activation: Any?, private val windowRevision: Any?) {
    private fun current(): Boolean = activation != null && lifetime.current(activation) &&
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
        (window == null || windowRevision != null && window.current(windowRevision))
    fun capture(): UI9GesturePermit? {
        if (!current()) return null
        val contact = window?.capture()
        if (window != null && contact == null) return null
        return UI9GesturePermit(::current, contact)
    }
    fun captureLifetime(): (() -> Boolean)? = if (current()) ::current else null
    fun semantic(): Boolean = current() && window?.claim(false) != false
}

@Composable
internal fun rememberUI9GestureAuthority(): UI9GestureAuthority {
    val window = LocalUI9TouchScope.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifetime = remember(window, lifecycle) { UI9GestureLifetime().apply { foreground(false) } }
    val activation = remember(lifetime) { androidx.compose.runtime.mutableStateOf<Any?>(null) }
    DisposableEffect(lifetime, lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            lifetime.foreground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
            activation.value = lifetime.capture()
        }
        lifetime.foreground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        activation.value = lifetime.capture()
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); lifetime.retire() }
    }
    // Observe activation changes even if the same route returns without a new identity.
    val observed = activation.value
    val revision = window?.revision
    return remember(lifetime, window, lifecycle, observed, revision) {
        UI9GestureAuthority(lifetime, window, lifecycle, observed, revision)
    }
}
