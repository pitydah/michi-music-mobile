package org.michimusic.mobile.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

internal class UI9TouchScopeState {
    var blocked by mutableStateOf(false)
        private set
    var isOpen by mutableStateOf(true)
        private set
    private var revisionSignal by mutableStateOf(Any())
    private val authority = UI9WindowContactAuthority(onOpenChanged = { isOpen = it }, onBlocked = { blocked = it },
        onRevisionChanged = { revisionSignal = Any() })
    val canDismiss: Boolean get() = authority.canDismiss
    var nativeCancel: (() -> Unit)? = null
    fun setWindowFocused(value: Boolean) {
        authority.setWindowFocused(value)
        if (!value) nativeCancel?.invoke()
    }
    fun cancelInteractions() { authority.revokeInteractions(); nativeCancel?.invoke() }

    fun begin(count: Int) { authority.begin(count) }
    fun observe(count: Int, released: Boolean) { authority.observe(count, released) }
    fun nominate(owner: Any) = authority.nominate(owner)
    fun claim(physical: Boolean, owner: Any? = null): Boolean = authority.claim(physical, owner)
    fun reset() { authority.reset() }
    fun setForeground(value: Boolean) { authority.setForeground(value); if (!value) nativeCancel?.invoke() }
    fun childOpened(child: UI9TouchScopeState) { authority.childOpened(child.authority); nativeCancel?.invoke() }
    fun childClosed(child: UI9TouchScopeState) { authority.childClosed(child.authority) }
    fun retire() { authority.retire() }
    fun capture(owner: Any? = null): UI9ContactPermit? = authority.capture(owner)
    fun captureHandoff(): UI9ModalHandoffPermit? = authority.captureHandoff()
    fun revokeInteractions() = authority.revokeInteractions()
    val revision: Any get() { revisionSignal; return authority.revision }
    fun current(expected: Any): Boolean = authority.current(expected)
}

internal val LocalUI9TouchScope = staticCompositionLocalOf<UI9TouchScopeState?> { null }

/** A separately hosted modal must never inherit the parent's physical contact group. */
@Composable
internal fun rememberUI9WindowScope(): UI9TouchScopeState {
    val parent = LocalUI9TouchScope.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = remember(parent, lifecycle) { UI9TouchScopeState() }
    DisposableEffect(parent, scope, lifecycle) {
        parent?.childOpened(scope)
        val observer = LifecycleEventObserver { _, _ ->
            scope.setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        scope.setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            scope.retire()
            parent?.childClosed(scope)
        }
    }
    return scope
}

/** Passive ancestor, not a recognizer; preserve native scroll, sheet drag and Back. */
internal fun Modifier.ui9ObserveTouch(scope: UI9TouchScopeState): Modifier = pointerInput(scope) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        scope.begin(currentEvent.changes.count { it.pressed || it.previousPressed })
        try {
            awaitPointerEvent(PointerEventPass.Final)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                scope.observe(event.changes.count { it.pressed || it.previousPressed },
                    event.changes.none { it.pressed })
                awaitPointerEvent(PointerEventPass.Final)
            } while (event.changes.any { it.pressed })
        } finally {
            scope.reset()
        }
    }
}

@Composable
internal fun UI9TouchScope(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val scope = rememberUI9WindowScope()
    UI9NativeWindowBoundary(scope) // also observe a separately hosted native Popup
    CompositionLocalProvider(LocalUI9TouchScope provides scope) {
        Box(modifier.ui9ObserveTouch(scope), content = content)
    }
}

/** For legacy dialogs that do not use AeroFloatingSurface. The native dialog owns dismissal. */
@Composable
internal fun UI9ScopedDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberUI9WindowScope()
    Dialog(onDismissRequest = { if (scope.canDismiss) onDismissRequest() }) {
        UI9NativeWindowBoundary(scope)
        CompositionLocalProvider(LocalUI9TouchScope provides scope) {
            Box(Modifier.ui9ObserveTouch(scope)) { content() }
        }
    }
}
