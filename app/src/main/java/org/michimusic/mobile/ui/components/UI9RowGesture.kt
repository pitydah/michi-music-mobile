package org.michimusic.mobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.michimusic.player.UI9DiagnosticEvent
import org.michimusic.player.UI9LocalDiagnostics

internal class UI9RowContact {
    var permit: UI9ContactPermit? = null
    var coordinates: LayoutCoordinates? = null
}

private fun Offset.ui9WindowPoint() = UI9WindowPoint(x, y)

private fun LayoutCoordinates.ui9MeasuredHitbox(): UI9Hitbox? {
    if (!isAttached || size.width <= 0 || size.height <= 0) return null
    val origin = positionInWindow()
    val width = size.width.toFloat(); val height = size.height.toFloat()
    val bounds = boundsInWindow()
    return UI9Hitbox(origin.x, origin.y, size.width, size.height, UI9WindowGeometry(
        localToWindow(Offset(width, 0f)).ui9WindowPoint(),
        localToWindow(Offset(0f, height)).ui9WindowPoint(),
        localToWindow(Offset(width, height)).ui9WindowPoint(),
        bounds.left, bounds.top, bounds.right, bounds.bottom))
}

/** Press feedback is drawing only. Scaling the input layer itself can revoke a
 * valid contact and can make neighboring targets overlap during animation. */
internal fun Modifier.ui9PressDrawing(factor: () -> Float): Modifier = drawWithContent {
    val value = factor()
    scale(value, value) { this@drawWithContent.drawContent() }
}

internal class UI9RowGuard(val modifier: Modifier, val enabled: Boolean, private val policy: UI9RowGesturePolicy,
                           private val expectedIdentity: Any, private val touchScope: UI9TouchScopeState?,
                           private val deckAdmission: (() -> Boolean)?, private val lifecycle: Lifecycle,
                           private val contact: UI9RowContact,
                           private val windowRevision: Any?, private val activation: () -> Boolean) {
    /** Allow an interactive AeroSurface to reuse this exact guard, not claim twice. */
    fun bind(action: () -> Unit): () -> Unit = UI9BoundRowAction(this, action)

    fun dispatch(action: () -> Unit) {
        if (activation() && (touchScope == null || windowRevision != null && touchScope.current(windowRevision)) &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            deckAdmission?.invoke() != false && policy.admit(expectedIdentity) &&
            (if (policy.physicalContact && touchScope != null) contact.permit?.finish() == true
             else touchScope?.claim(false) != false)) action()
        else UI9LocalDiagnostics.record(UI9DiagnosticEvent.ROW_GESTURE_REJECTED)
    }
}

internal class UI9BoundRowAction(val guard: UI9RowGuard, private val action: () -> Unit) : () -> Unit {
    override fun invoke() = guard.dispatch(action)
}

/**
 * Passive Initial-pass observer: native clickable remains the sole tap recognizer,
 * consumes events, provides ripple, keyboard and semantics. Never intercept scroll.
 * Its Main-pass click is admitted only after a valid release; Final clears the lease.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun rememberUI9RowGuard(identity: Any, enabled: Boolean = true): UI9RowGuard {
    val touchScope = LocalUI9TouchScope.current
    val deckAdmission = LocalUI9DeckAdmission.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val effectiveEnabled = enabled && touchScope?.isOpen != false && deckAdmission?.invoke() != false
    val policy = remember(touchScope, deckAdmission, lifecycle) { UI9RowGesturePolicy(identity, effectiveEnabled, requireMeasuredHitbox = true) }
    val contact = remember(policy) { UI9RowContact() }
    val lifetime = remember(policy) { UI9GestureLifetime().apply { foreground(false) } }
    val lifecycleActivation = remember(lifetime) { androidx.compose.runtime.mutableStateOf<Any?>(null) }
    val revision = touchScope?.revision
    val expectedActivation = lifecycleActivation.value
    val binding = remember(policy) { UI9RowBinding() }
    val bindingToken = remember(identity, effectiveEnabled, expectedActivation, revision) { Any() }
    SideEffect {
        binding.publish(bindingToken)
        if (policy.update(identity, effectiveEnabled)) {
            UI9LocalDiagnostics.record(UI9DiagnosticEvent.ROW_GESTURE_CANCELLED)
        }
    }
    DisposableEffect(policy, lifecycle) {
        fun refresh() {
            val resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            policy.setForeground(resumed)
            lifetime.foreground(resumed)
            lifecycleActivation.value = lifetime.capture()
        }
        val observer = LifecycleEventObserver { _, _ -> refresh() }
        refresh()
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); contact.coordinates = null; lifetime.retire(); binding.retire(); policy.retire() }
    }
    fun refreshHitbox() {
        if (policy.updateHitbox(contact.coordinates?.ui9MeasuredHitbox())) {
            UI9LocalDiagnostics.record(UI9DiagnosticEvent.ROW_GESTURE_CANCELLED)
        }
    }
    fun windowPoint(position: Offset): UI9WindowPoint? = contact.coordinates
        ?.takeIf { it.isAttached }?.localToWindow(position)?.ui9WindowPoint()
    // onPlaced is at this modifier's position, unlike a global layout callback
    // whose coordinates can describe the final layout node rather than this target.
    val observer = Modifier.onPlaced { coordinates ->
        contact.coordinates = coordinates
    }.onGloballyPositioned {
        if (policy.physicalContact) refreshHitbox()
    }.pointerInput(policy) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            refreshHitbox()
            policy.beginAt(down.position.x, down.position.y, windowPoint(down.position))
            // Nominate even disabled descendants; their hit must not fall through.
            touchScope?.nominate(policy)
            contact.permit = touchScope?.capture(policy)
            fun invalidate() {
                if (policy.invalidate()) UI9LocalDiagnostics.record(UI9DiagnosticEvent.ROW_GESTURE_CANCELLED)
            }
            try {
                if (currentEvent.changes.count { it.pressed } != 1 ||
                    (touchScope != null && contact.permit == null)) invalidate()
                awaitPointerEvent(PointerEventPass.Final)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val primary = event.changes.firstOrNull { it.id == down.id }
                    if (primary == null || event.changes.count { it.pressed || it.previousPressed } != 1) {
                        invalidate()
                    }
                    if (primary != null) {
                        // A layer transform or ancestor clip can change without a new layout pass.
                        refreshHitbox()
                        // A drag that returns to the down point is not a tap. Inspect
                        // historical samples too; retain revocation even after returning.
                        val excursions = primary.historical.any { sample ->
                            val distance = (sample.position - down.position).getDistance()
                            !distance.isFinite() || distance > viewConfiguration.touchSlop
                        }
                        val distance = (primary.position - down.position).getDistance()
                        if (excursions || !distance.isFinite() || distance > viewConfiguration.touchSlop) invalidate()
                        if (primary.isConsumed) invalidate()
                        if (!primary.pressed && primary.previousPressed)
                            policy.releaseAt(primary.position.x, primary.position.y, windowPoint(primary.position))
                    }
                    val final = awaitPointerEvent(PointerEventPass.Final)
                    if (final.changes.any { it.pressed && it.isConsumed }) invalidate()
                } while (event.changes.any { it.pressed })
            } finally {
                contact.permit = null
                policy.reset()
            }
        }
    }
    return UI9RowGuard(observer, effectiveEnabled, policy, identity, touchScope, deckAdmission, lifecycle,
        contact, revision, { expectedActivation != null && lifetime.current(expectedActivation) && binding.current(bindingToken) })
}

internal fun Modifier.ui9RowClickable(identity: Any, enabled: Boolean = true, role: Role? = Role.Button,
                                      onClick: () -> Unit): Modifier = composed {
    val guard = rememberUI9RowGuard(identity, enabled)
    then(guard.modifier).clickable(enabled = guard.enabled, role = role, onClick = { guard.dispatch(onClick) })
}
