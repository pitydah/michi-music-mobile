package org.michimusic.mobile.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.structuralEqualityPolicy

/** Only changes in the rendered projection invalidate its consumer. No new Flow collector. */
@Composable
internal fun <A, B, R> rememberUI9CollectionProjection(first: State<A>, second: State<B>,
                                                        project: (A, B) -> R): State<R> {
    val latest = rememberUpdatedState(project)
    return remember(first, second) {
        derivedStateOf(structuralEqualityPolicy()) { latest.value(first.value, second.value) }
    }
}
