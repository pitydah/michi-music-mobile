package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.ui9ActionIdentity

internal fun ui9TrackScrollKeys(tracks: List<Track>) =
    ui9StableKeys("track", tracks.map { ui9ActionIdentity(it).stableKey() })

@Composable
internal fun rememberUI9ScrollMemory(owner: String): UI9ScrollMemory = rememberSaveable(
    owner, saver = listSaver<UI9ScrollMemory, Any>(save = { it.save() }, restore = { UI9ScrollMemory.restore(owner, it) }),
) { UI9ScrollMemory(owner) }

/** One restoration per attachment. Live reorder uses native key anchoring, not scroll commands. */
@Composable
private fun UI9ObserveScroll(
    memory: UI9ScrollMemory,
    keys: UI9ScrollKeys,
    ready: Boolean,
    state: Any,
    capture: (UI9ScrollKeys) -> UI9ScrollAnchor?,
    scroll: suspend (UI9ScrollPosition) -> Unit,
) {
    val latestKeys by rememberUpdatedState(keys)
    val latestReady by rememberUpdatedState(ready)
    val latestCapture by rememberUpdatedState(capture)
    val latestScroll by rememberUpdatedState(scroll)
    var restored by remember(state) { mutableStateOf(memory.anchor == null) }
    // SaveableStateHolder may save before the composition is disposed. Its saver reads the
    // last measured key/offset directly rather than a frame-old index from a collector.
    val reader = remember(memory, state) {
        { if (restored && latestReady) latestCapture(latestKeys) else null }
    }
    SideEffect { memory.readCurrent = reader }
    DisposableEffect(memory, state) {
        onDispose {
            // An old attachment must never detach the reader of a newer layout.
            if (memory.readCurrent === reader) {
                reader()?.let { memory.anchor = it }
                memory.readCurrent = null
            }
        }
    }
    LaunchedEffect(memory, state, ready) {
        if (!ready) {
            if (memory.anchor != null) restored = false
            return@LaunchedEffect
        }
        if (!restored) {
            // A transient empty catalog never consumes the saved position.
            snapshotFlow { latestKeys.size }.first { it > 0 }
            val destination = latestKeys.restore(memory.anchor) ?: return@LaunchedEffect
            // The initial state is already positioned when the catalog was ready on entry.
            // This also covers a delayed catalog load. No per-frame scroll adjustments.
            latestScroll(destination)
            restored = true
        }
        snapshotFlow { if (latestReady) latestCapture(latestKeys) else null }
            .filterNotNull().collect { memory.anchor = it }
    }
}

@Composable
internal fun rememberUI9AnchoredListState(
    memory: UI9ScrollMemory, keys: UI9ScrollKeys, ready: Boolean = true,
): LazyListState {
    val state = remember(memory) {
        val start = if (ready) keys.restore(memory.anchor) else null
        LazyListState(start?.index ?: 0, start?.offset ?: 0)
    }
    UI9ObserveScroll(memory, keys, ready, state, capture = { index ->
        val first = state.firstVisibleItemIndex
        val item = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }
        index.capture(item?.key, first, state.firstVisibleItemScrollOffset)
    }, scroll = { destination ->
        // A newly started real gesture takes priority over replay of a saved offset.
        if (!state.isScrollInProgress && (state.firstVisibleItemIndex != destination.index ||
                state.firstVisibleItemScrollOffset != destination.offset)) {
            state.scrollToItem(destination.index, destination.offset)
        }
    })
    return state
}

@Composable
internal fun rememberUI9AnchoredGridState(
    memory: UI9ScrollMemory, rowKeys: List<String>, ready: Boolean = true,
): LazyGridState {
    val keys = remember(rowKeys) { UI9ScrollKeys.from(rowKeys) }
    val state = remember(memory) {
        val start = if (ready) keys.restore(memory.anchor) else null
        LazyGridState(start?.index ?: 0, start?.offset ?: 0)
    }
    UI9ObserveScroll(memory, keys, ready, state, capture = { index ->
        val first = state.firstVisibleItemIndex
        val item = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }
        index.capture(item?.key, first, state.firstVisibleItemScrollOffset)
    }, scroll = { destination ->
        if (!state.isScrollInProgress && (state.firstVisibleItemIndex != destination.index ||
                state.firstVisibleItemScrollOffset != destination.offset)) {
            state.scrollToItem(destination.index, destination.offset)
        }
    })
    return state
}

/** Record only lazy intervals, not row compositions. The same DSL defines keys and rendering,
 * so a conditional header cannot silently shift the saved anchor mapping. No sticky headers
 * are used by these screens. Keep native LazyColumn gesture/measurement/accessibility behavior. */
private class UI9ColumnPlan : LazyListScope {
    val keys = UI9ScrollKeys()
    private val commands = ArrayList<LazyListScope.() -> Unit>()
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        keys.add(1, key?.let { value -> { _: Int -> value } })
        commands += { this.item(key, contentType, content) }
    }
    override fun items(count: Int, key: ((Int) -> Any)?, contentType: (Int) -> Any?,
                       itemContent: @Composable LazyItemScope.(Int) -> Unit) {
        keys.add(count, key)
        commands += { this.items(count, key, contentType, itemContent) }
    }
    fun render(scope: LazyListScope) { commands.forEach { it.invoke(scope) } }
}

@Composable
internal fun UI9AnchoredLazyColumn(
    memory: UI9ScrollMemory,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    ready: Boolean = true,
    content: LazyListScope.() -> Unit,
) {
    val plan = UI9ColumnPlan().apply(content)
    val state = rememberUI9AnchoredListState(memory, plan.keys, ready)
    LazyColumn(modifier = modifier, state = state, contentPadding = contentPadding,
        verticalArrangement = verticalArrangement, horizontalAlignment = horizontalAlignment) {
        plan.render(this)
    }
}
