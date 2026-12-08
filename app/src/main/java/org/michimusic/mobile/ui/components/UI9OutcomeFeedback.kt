package org.michimusic.mobile.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.ViewTreeObserver
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.UI9ResultFeedback
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Platform feedback obeys the current preference and system settings. Older APIs
 * without distinct CONFIRM/REJECT constants stay silent rather than fake success. */
@Composable
internal fun rememberUI9OutcomeFeedback(): (UI9ResultFeedback) -> Unit {
    val enabled = rememberUpdatedState(LocalVisualPreferences.current.hapticsEnabled)
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val window = LocalUI9TouchScope.current
    return { result ->
        if (enabled.value && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && view.isAttachedToWindow && view.hasWindowFocus() &&
            window?.isOpen != false) {
            view.performHapticFeedback(when (result) {
                UI9ResultFeedback.CONFIRMED -> HapticFeedbackConstants.CONFIRM
                UI9ResultFeedback.REJECTED -> HapticFeedbackConstants.REJECT
            })
        }
    }
}

/** A single, non-replaying effect sink scoped to the current foreground destination.
 * Retire on focus loss, disabled preference, navigation, or lifecycle stop. */
@Composable
internal fun UI9RemoteOutcomeFeedback(manager: PlaybackSessionManager, destination: Any?) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    val enabled = LocalVisualPreferences.current.hapticsEnabled
    val touch = LocalUI9TouchScope.current
    val revision = touch?.revision
    val latestDestination = rememberUpdatedState(destination)
    val feedback = rememberUpdatedState(rememberUI9OutcomeFeedback())
    val owner = remember(manager, lifecycle, view, destination, enabled, revision) { Any() }
    LaunchedEffect(owner) {
        if (destination == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val authority = manager.ui9FeedbackAuthority
            fun eligible() = latestDestination.value === destination &&
                view.isAttachedToWindow && view.hasWindowFocus() && touch?.isOpen != false &&
                (touch == null || (revision != null && touch.current(revision)))
            fun refresh() { if (eligible()) authority.open(owner) else authority.close(owner) }
            val listener = ViewTreeObserver.OnWindowFocusChangeListener { refresh() }
            val observer = view.viewTreeObserver
            observer.addOnWindowFocusChangeListener(listener)
            refresh()
            try {
                launch {
                    manager.ui9Feedback.collect { event ->
                        if (eligible() && manager.ui9RemoteFeedbackEventCurrent(event) &&
                            authority.consume(event.ticket, owner)) feedback.value(event.feedback)
                    }
                }
                launch {
                    manager.ui9LocalModeFeedback.collect { event ->
                        if (eligible() && manager.ui9LocalModeFeedbackCurrent(event) &&
                            authority.consume(event.ticket, owner)) feedback.value(event.feedback)
                    }
                }
                launch {
                    manager.ui9SpecializedFeedback.collect { event ->
                        if (eligible() && event.current(authority) && authority.consume(event.ticket, owner))
                            feedback.value(event.feedback)
                    }
                }
                launch {
                    manager.ui9SelectionFeedback.collect { event ->
                        if (eligible() && manager.ui9SelectionFeedbackEventCurrent(event) &&
                            authority.consume(event.ticket, owner)) feedback.value(event.feedback)
                    }
                }
                kotlinx.coroutines.awaitCancellation()
            } finally {
                authority.close(owner)
                if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
            }
        }
    }
}
/** Reserve an effect at modal admission, rather than at asynchronous completion.
 * Focus loss, lifecycle stop, preference change and disposal revoke pending effects. */
@Composable
internal fun rememberUI9OutcomeAdmission(): () -> (UI9ResultFeedback?) -> Unit {
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val window = LocalUI9TouchScope.current
    val revision = window?.revision
    val enabled = LocalVisualPreferences.current.hapticsEnabled
    val feedback = rememberUpdatedState(rememberUI9OutcomeFeedback())
    val authority = remember { org.michimusic.mobile.playback.UI9FeedbackAuthority() }
    val owner = remember(view, lifecycle, window, revision, enabled) { Any() }
    val alive = remember(owner) { java.util.concurrent.atomic.AtomicBoolean(false) }
    fun eligible() = alive.get() && enabled && view.isAttachedToWindow && view.hasWindowFocus() &&
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
        (window == null || (revision != null && window.isOpen && window.current(revision)))
    androidx.compose.runtime.DisposableEffect(owner) {
        alive.set(true)
        fun refresh() { if (eligible()) authority.open(owner) else authority.close(owner) }
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { refresh() }
        val life = androidx.lifecycle.LifecycleEventObserver { _, _ -> refresh() }
        val observer = view.viewTreeObserver
        observer.addOnWindowFocusChangeListener(focus)
        lifecycle.addObserver(life)
        refresh()
        onDispose {
            alive.set(false)
            authority.close(owner)
            lifecycle.removeObserver(life)
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(focus)
        }
    }
    return {
        val ticket = if (eligible()) authority.reserveFor(owner) else null
        val finish: (UI9ResultFeedback?) -> Unit = { result ->
            val consumed = authority.consume(ticket, owner)
            if (consumed && eligible() && result != null) feedback.value(result)
        }
        finish
    }
}
