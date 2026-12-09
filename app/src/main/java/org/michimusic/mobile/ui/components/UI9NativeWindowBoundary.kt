package org.michimusic.mobile.ui.components

import android.app.Activity
import android.content.ContextWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/** Wrap only dispatchTouchEvent, delegating every other Window.Callback member.
 * No Back callback, gesture exclusion region, timer or worker is installed. */
internal class UI9NativeWindowCallback(private val delegate: Window.Callback,
                                       private val revoke: () -> Unit) : Window.Callback by delegate {
    private val policy = UI9NativeTouchPolicy()
    var enabled = true
    private var down: MotionEvent? = null
    private fun clearDown() { down?.recycle(); down = null }
    private fun sendCancel(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event)
        try { cancel.action = MotionEvent.ACTION_CANCEL; delegate.dispatchTouchEvent(cancel) }
        finally { cancel.recycle() }
    }
    fun cancelActive() {
        if (!enabled) return
        if (policy.invalidate()) {
            revoke()
            try { down?.let(::sendCancel) } finally { clearDown() }
        } else clearDown()
    }
    fun detach() { cancelActive(); enabled = false; clearDown() }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!enabled) return delegate.dispatchTouchEvent(event)
        val kind = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> UI9NativeContactEvent.DOWN
            MotionEvent.ACTION_MOVE -> UI9NativeContactEvent.MOVE
            MotionEvent.ACTION_POINTER_DOWN -> UI9NativeContactEvent.POINTER_DOWN
            MotionEvent.ACTION_POINTER_UP -> UI9NativeContactEvent.POINTER_UP
            MotionEvent.ACTION_UP -> UI9NativeContactEvent.UP
            MotionEvent.ACTION_CANCEL -> UI9NativeContactEvent.CANCEL
            else -> UI9NativeContactEvent.OTHER
        }
        // A new DOWN following an interrupted dispatch first retires the old stream.
        if (kind == UI9NativeContactEvent.DOWN && down != null) cancelActive()
        return when (policy.decide(kind, event.pointerCount)) {
            UI9NativeContactDecision.FORWARD -> {
                if (kind == UI9NativeContactEvent.DOWN) { clearDown(); down = MotionEvent.obtain(event) }
                // Clear before delegating UP: its synchronous click may navigate.
                if (kind == UI9NativeContactEvent.UP) clearDown()
                delegate.dispatchTouchEvent(event)
            }
            UI9NativeContactDecision.FORWARD_CANCEL -> { clearDown(); revoke(); delegate.dispatchTouchEvent(event) }
            UI9NativeContactDecision.SUPPRESS -> { clearDown(); true }
            UI9NativeContactDecision.CANCEL_AND_SUPPRESS -> {
                clearDown(); revoke(); sendCancel(event); true
            }
        }
    }
}

/** One wrapper per native window, attached only while UI9 content exists. */
private object UI9NativeWindowBindings {
    private class Binding(val original: Window.Callback, val callback: UI9NativeWindowCallback,
                          val scopes: MutableList<UI9TouchScopeState>)
    private val bindings = java.util.IdentityHashMap<Window, Binding>()
    fun attach(window: Window, scope: UI9TouchScopeState): (() -> Unit)? {
        val binding = bindings[window] ?: run {
            val original = window.callback ?: return null
            val scopes = mutableListOf<UI9TouchScopeState>()
            val callback = UI9NativeWindowCallback(original) { scopes.toList().forEach { it.revokeInteractions() } }
            window.callback = callback
            Binding(original, callback, scopes).also { bindings[window] = it }
        }
        binding.scopes.add(scope)
        scope.nativeCancel = binding.callback::cancelActive
        return {
            scope.nativeCancel = null
            binding.scopes.remove(scope)
            if (binding.scopes.isEmpty() && bindings[window] === binding) {
                binding.callback.detach()
                if (window.callback === binding.callback) window.callback = binding.original
                bindings.remove(window)
            }
        }
    }
}

private fun ui9NativeWindow(view: View): Window? {
    (view as? DialogWindowProvider)?.let { return it.window }
    var parent = view.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) return parent.window
        parent = parent.parent
    }
    var context = view.context
    while (context is ContextWrapper) {
        if (context is Activity) return context.window.takeIf { view.rootView === it.decorView }
        val base = context.baseContext
        if (base === context) break
        context = base
    }
    return null // Popup or unrecognized window: never wrap another window by guessing.
}

@Composable
internal fun UI9NativeWindowBoundary(scope: UI9TouchScopeState) {
    val view = LocalView.current
    DisposableEffect(view, scope) {
        var detach: (() -> Unit)? = null
        fun bind() {
            if (detach == null) detach = ui9NativeWindow(view)?.let { UI9NativeWindowBindings.attach(it, scope) }
            // Robolectric and pre-attach frames report no native focus even for a
            // visible window. Only an observed focus gain may authorize; a real
            // later focus loss still revokes via the listener below.
            if (view.hasWindowFocus()) scope.setWindowFocused(true)
        }
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { focused -> scope.setWindowFocused(focused) }
        var observed: ViewTreeObserver? = null
        fun start() {
            observed = view.viewTreeObserver.also { it.addOnWindowFocusChangeListener(focus) }
            bind()
        }
        fun stop() {
            observed?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(focus)
            observed = null
            detach?.invoke(); detach = null
            scope.setWindowFocused(false)
        }
        val attachment = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { start() }
            override fun onViewDetachedFromWindow(v: View) { stop() }
        }
        view.addOnAttachStateChangeListener(attachment)
        if (view.isAttachedToWindow) start() else scope.setWindowFocused(false)
        onDispose { view.removeOnAttachStateChangeListener(attachment); stop() }
    }
}
