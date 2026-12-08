package org.michimusic.mobile.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavBackStackEntry
import org.michimusic.core.models.Track
import org.michimusic.mobile.ui.metadata.MetadataEditorLaunchRequest
import org.michimusic.mobile.ui.metadata.MetadataEditorOrigin

/** Identity is private process memory, not a route argument or saved bundle. */
data class UI9MetadataFocusKey internal constructor(internal val source: String, internal val id: String,
    internal val uri: String, internal val size: Long, internal val digest: String, internal val anchor: Any) {
    internal fun matches(request: MetadataEditorLaunchRequest): Boolean =
        request.origin in setOf(MetadataEditorOrigin.TRACK_MENU, MetadataEditorOrigin.GENRE_LIBRARY) &&
            source == request.sourceId && id == request.trackId && uri == request.trackUri && size == request.expectedSize
    override fun toString(): String = "UI9MetadataFocusKey(redacted)"
}
internal fun ui9MetadataFocusKey(track: Track, anchor: Any) = UI9MetadataFocusKey(
    track.sourceId, track.id, track.filepath, track.size, track.contentHash, anchor,
)

internal class UI9MetadataFocusState : ViewModel() {
    private val ledger = UI9FocusReturnLedger<UI9MetadataFocusKey>()
    private val anchors = java.util.IdentityHashMap<Any, Pair<UI9MetadataFocusKey, () -> Unit>>()
    fun record(key: UI9MetadataFocusKey?) = ledger.record(key)
    fun prepare(activation: Any, request: MetadataEditorLaunchRequest) = ledger.prepare(activation) { it.matches(request) }
    fun discardCandidate() = ledger.discardCandidate()
    fun cancel(activation: Any) = ledger.cancel(activation)
    fun register(token: Any, key: UI9MetadataFocusKey, restore: () -> Unit) { anchors[token] = key to restore }
    fun unregister(token: Any) { anchors.remove(token) }
    fun restore(activation: Any) {
        val key = ledger.takeOnReturn(activation) ?: return
        // A missing/recycled or ambiguous anchor never moves focus to a different song.
        anchors.values.filter { it.first == key }.singleOrNull()?.second?.invoke()
    }
}
internal fun ui9MetadataFocusState(entry: NavBackStackEntry): UI9MetadataFocusState =
    ViewModelProvider(entry)[UI9MetadataFocusState::class.java]

internal data class UI9MetadataFocusAnchor(val modifier: Modifier, val capture: () -> Unit)
@Composable
internal fun rememberUI9MetadataFocusAnchor(key: UI9MetadataFocusKey?, enabled: Boolean): UI9MetadataFocusAnchor {
    val entry = LocalLifecycleOwner.current as? NavBackStackEntry
    if (key == null || entry == null) return UI9MetadataFocusAnchor(Modifier) {}
    val state = remember(entry) { ui9MetadataFocusState(entry) }
    val requester = remember(key, state) { FocusRequester() }
    val token = remember(key, state) { Any() }
    var focused by remember(key, state) { mutableStateOf(false) }
    val latestEnabled = rememberUpdatedState(enabled)
    DisposableEffect(state, key, token) {
        state.register(token, key) {
            if (latestEnabled.value) runCatching { requester.requestFocus() }
        }
        onDispose { state.unregister(token) }
    }
    return UI9MetadataFocusAnchor(Modifier.focusRequester(requester).onFocusChanged { focused = it.isFocused }) {
        state.record(key.takeIf { focused })
    }
}
