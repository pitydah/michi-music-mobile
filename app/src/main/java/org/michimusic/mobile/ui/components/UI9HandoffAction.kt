package org.michimusic.mobile.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.UI9NoticeLease

/** Same typed outcome for Home and Devices; this is UI presentation only. */
@Composable
internal fun rememberUI9HandoffAction(manager: PlaybackSessionManager, snackbar: SnackbarHostState): (PlaybackEndpoint) -> Unit {
    val owner = remember(manager, snackbar) { UI9NoticeLease() }
    val scope = rememberCoroutineScope()
    val finishFeedback = rememberUI9OutcomeAdmission()
    val jobs = remember(owner) { arrayOfNulls<Job>(2) }
    DisposableEffect(owner) {
        onDispose { owner.retire(); jobs.forEach { it?.cancel() } }
    }
    return action@{ target ->
        if (owner.pending()) return@action
        val attempt = owner.begin()
        val admissionEpoch = manager.currentSessionEpoch + 1L
        jobs.forEach { it?.cancel() }
        val finish = finishFeedback()
        jobs[0] = scope.launch { snackbar.showSnackbar("Traspaso en curso; resultado pendiente") }
        jobs[1] = scope.launch {
            delay(15_000L)
            if (owner.finish(attempt)) {
                finish(null)
                jobs[0]?.cancel()
                if (owner.current(attempt) && manager.currentSessionEpoch == admissionEpoch)
                    snackbar.showSnackbar("Traspaso no confirmado; comprueba el destino activo")
            }
        }
        manager.handoffWithReceipt(target) { receipt ->
            if (owner.finish(attempt)) {
                jobs[0]?.cancel(); jobs[1]?.cancel()
                if (manager.ui9HandoffReceiptCurrent(receipt)) {
                    finish(manager.ui9HandoffFeedback(receipt))
                    jobs[0] = scope.launch {
                        if (owner.current(attempt) && manager.ui9HandoffReceiptCurrent(receipt))
                            snackbar.showSnackbar(receipt.message)
                    }
                } else finish(null)
            } else finish(null)
        }
    }
}
