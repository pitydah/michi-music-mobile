package org.michimusic.mobile.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.mobile.ui.metadata.METADATA_EDITOR_ROUTE
import org.michimusic.mobile.ui.metadata.MetadataEditorLaunchHolder
import org.michimusic.mobile.ui.metadata.MetadataEditorLaunchRequest

// Called on Main by UI callbacks. Do not add a debounce timer or replace NavHost's BackHandler.
internal fun NavHostController.ui9CanNavigateFrom(origin: NavBackStackEntry?): Boolean =
    ui9NavigationAdmission(origin, currentBackStackEntry,
        origin?.lifecycle?.currentState == Lifecycle.State.RESUMED)

internal fun NavHostController.ui9NavigateFrom(
    origin: NavBackStackEntry?, route: String, rootTab: Boolean = false, singleTop: Boolean = false,
): Boolean {
    if (!ui9CanNavigateFrom(origin)) return false
    if (rootTab && navigationPresentationFor(route).level != MichiScreenLevel.PRIMARY) return false
    navigate(route) {
        // Preserve the existing flat-graph contract: tab actions land at the root,
        // and ordinary detail actions preserve arguments and back history.
        if (rootTab) popUpTo(graph.findStartDestination().id)
        launchSingleTop = rootTab || singleTop
    }
    return true
}

internal fun NavHostController.ui9PopFrom(origin: NavBackStackEntry?): Boolean {
    if (!ui9CanNavigateFrom(origin) || previousBackStackEntry == null) return false
    return popBackStack()
}

internal fun ui9ClearMetadataHandoff(expected: MetadataEditorLaunchRequest?) {
    // Offers and clears from the navigation boundary are Main-thread operations.
    if (expected != null && MetadataEditorLaunchHolder.peek() === expected) {
        MetadataEditorLaunchHolder.clear()
    }
}

/** A callback is bound to an activation, not only to a back-stack entry. */
internal class UI9NavigationLease(
    private val controller: NavHostController,
    private val origin: NavBackStackEntry?,
    private val lifetime: org.michimusic.mobile.ui.components.UI9GestureLifetime,
    private val activation: Any?,
) {
    fun current(): Boolean = activation != null && lifetime.current(activation) &&
        controller.currentBackStackEntry === origin
    fun navigate(route: String, rootTab: Boolean = false, singleTop: Boolean = false): Boolean =
        current() && controller.ui9NavigateFrom(origin, route, rootTab, singleTop)
    fun pop(): Boolean = current() && controller.ui9PopFrom(origin)
}

@Composable
internal fun rememberUI9NavigationLease(controller: NavHostController, origin: NavBackStackEntry?): UI9NavigationLease {
    val lifetime = remember(controller, origin) { org.michimusic.mobile.ui.components.UI9GestureLifetime().apply { foreground(false) } }
    val activation = remember(lifetime) { androidx.compose.runtime.mutableStateOf<Any?>(null) }
    DisposableEffect(lifetime, origin) {
        fun refresh() {
            // Ownership follows the back-stack entry, not transient lifecycle
            // states: predictive back lowers the entry before it either cancels
            // or commits. A real pop still invalidates the lease because the
            // entry stops being current; execution re-checks RESUMED at action.
            lifetime.foreground(controller.currentBackStackEntry === origin)
            activation.value = lifetime.capture()
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, _ -> refresh() }
        val destination = NavController.OnDestinationChangedListener { _, _, _ -> refresh() }
        origin?.lifecycle?.addObserver(observer)
        controller.addOnDestinationChangedListener(destination)
        refresh()
        onDispose {
            origin?.lifecycle?.removeObserver(observer)
            controller.removeOnDestinationChangedListener(destination)
            lifetime.retire()
        }
    }
    val expected = activation.value
    return remember(controller, origin, lifetime, expected) { UI9NavigationLease(controller, origin, lifetime, expected) }
}

/** The launcher belongs to the destination entry that rendered its menu, not the latest route. */
@Composable
internal fun ui9MetadataLauncher(
    controller: NavHostController, origin: NavBackStackEntry, rootAuthority: MusicRootAuthority,
): (MetadataEditorLaunchRequest) -> Unit {
    val lease = rememberUI9NavigationLease(controller, origin)
    val touch = org.michimusic.mobile.ui.components.LocalUI9TouchScope.current
    val focus = remember(origin) { ui9MetadataFocusState(origin) }
    val pending = remember(lease) { androidx.compose.runtime.mutableStateOf<Pair<MetadataEditorLaunchRequest, org.michimusic.mobile.ui.components.UI9ModalHandoffPermit>?>(null) }
    fun dispatch(request: MetadataEditorLaunchRequest) {
        if (!lease.current()) { focus.discardCandidate(); return }
        // The destination still owns generation/provider revalidation. Never rewrite a caller's nonzero generation.
        focus.prepare(lease, request)
        MetadataEditorLaunchHolder.offer(request)
        try {
            if (!lease.navigate(METADATA_EDITOR_ROUTE, singleTop = true)) {
                focus.cancel(lease); ui9ClearMetadataHandoff(request)
            }
        } catch (failure: Exception) {
            focus.cancel(lease); ui9ClearMetadataHandoff(request)
            throw failure
        }
    }
    val queued = pending.value
    val windowRevision = touch?.revision
    androidx.compose.runtime.LaunchedEffect(queued, windowRevision) {
        if (queued != null && pending.value === queued) {
            if (!lease.current() || !queued.second.valid()) {
                pending.value = null; focus.discardCandidate()
            } else if (queued.second.consume()) {
                pending.value = null; dispatch(queued.first)
            }
        }
    }
    // The origin entry survives a push/pop even if its UI was disposed. Restore
    // only a unique, mounted opener after the new activation and native focus.
    val windowOpen = touch?.isOpen != false
    androidx.compose.runtime.LaunchedEffect(lease, windowOpen) {
        if (lease.current() && windowOpen) {
            androidx.compose.runtime.withFrameNanos { }
            if (lease.current() && touch?.isOpen != false) focus.restore(lease)
        }
    }
    return remember(lease, rootAuthority, origin, touch) {
        launch@{ request ->
            if (!lease.current() || origin.destination.route == METADATA_EDITOR_ROUTE || pending.value != null) return@launch
            val generation = request.scopeGeneration.takeIf { it > 0L } ?: rootAuthority.revision.value
            val stamped = request.copy(scopeGeneration = generation)
            if (touch == null) dispatch(stamped)
            else {
                val permit = touch.captureHandoff() ?: return@launch
                if (permit.consume()) dispatch(stamped)
                else pending.value = stamped to permit
            }
        }
    }
}

/** Observe committed destination changes, including system Back; do not intercept the gesture. */
@Composable
internal fun UI9MetadataHandoffLifecycle(controller: NavHostController) {
    val touch = org.michimusic.mobile.ui.components.LocalUI9TouchScope.current
    DisposableEffect(controller, touch) {
        var entry = controller.currentBackStackEntry
        val departure = UI9HandoffDeparture<MetadataEditorLaunchRequest>()
        val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
            val nextEntry = controller.currentBackStackEntry
            if (nextEntry !== entry) {
                touch?.cancelInteractions()
                entry = nextEntry
            }
            val abandoned = departure.destinationChanged(destination.route == METADATA_EDITOR_ROUTE,
                MetadataEditorLaunchHolder.peek())
            ui9ClearMetadataHandoff(abandoned)
        }
        controller.addOnDestinationChangedListener(listener)
        onDispose {
            controller.removeOnDestinationChangedListener(listener)
            // Disposing for configuration change is not a committed navigation.
            // The holder remains available to the recreated editor.
        }
    }
}
