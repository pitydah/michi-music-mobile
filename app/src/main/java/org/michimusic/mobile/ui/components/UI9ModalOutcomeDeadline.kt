package org.michimusic.mobile.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal const val UI9_MODAL_OUTCOME_TIMEOUT_MS = 30_000L

/** Per-attempt identity. The callback must still consume its exact modal gate token.
 * This bounds the UI wait only; it is not cancellation, rollback or proof of failure. */
internal class UI9ModalOutcomeDeadline(private val expire: () -> Unit) {
    suspend fun await(timeoutMs: Long = UI9_MODAL_OUTCOME_TIMEOUT_MS) {
        require(timeoutMs >= 0L)
        delay(timeoutMs)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        expire()
    }
}

@Composable
internal fun UI9ModalOutcomeDeadlineEffect(deadline: UI9ModalOutcomeDeadline?) {
    LaunchedEffect(deadline) {
        deadline?.await()
    }
}
