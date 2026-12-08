package org.michimusic.mobile.ui.components

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.michimusic.data.repository.LocalVisibilityBatchResult
import org.michimusic.data.repository.LocalVisibilitySelection

/** Per-opening identity; the immutable selection and source remain private in memory. */
internal class UI9CollectionHideRequest(selection: List<LocalVisibilitySelection>, val source: String, val revision: Long) {
    val selection = selection.toList()
}

/** The screen-owned slot remains occupied until work actually returns, even if the
 * user closes an uncertain sheet. A timeout only revokes the UI result and retry. */
@Composable
internal fun UI9OwnedLibraryHideConfirmationSheet(
    request: UI9CollectionHideRequest,
    collectionLabel: String,
    scope: CoroutineScope,
    isCurrentOwner: () -> Boolean,
    running: () -> Boolean,
    onRunningChanged: (Boolean) -> Unit,
    hide: suspend () -> LocalVisibilityBatchResult,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
) = key(request) {
    val gate = remember { UI9ModalGate() }
    val owner by rememberUpdatedState(isCurrentOwner)
    val currentRunning by rememberUpdatedState(running)
    val setRunning by rememberUpdatedState(onRunningChanged)
    val latestHide by rememberUpdatedState(hide)
    val dismiss by rememberUpdatedState(onDismiss)
    val success by rememberUpdatedState(onSuccess)
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var deadline by remember { mutableStateOf<UI9ModalOutcomeDeadline?>(null) }
    UI9ModalOutcomeDeadlineEffect(deadline)
    DisposableEffect(gate) { onDispose { gate.invalidate() } }
    LibraryHideConfirmationSheet(
        collectionLabel = collectionLabel, trackCount = request.selection.size, busy = busy,
        error = error, canConfirm = gate.isOpen && !currentRunning(),
        canDismiss = { owner() && gate.canDismiss() },
        onDismiss = { if (gate.tryClose(owner())) dismiss() },
        onConfirm = confirm@{
            if (!owner() || currentRunning() || !scope.isActive || request.selection.isEmpty()) return@confirm
            val token = gate.begin() ?: return@confirm
            val operation = latestHide
            val releaseSlot = setRunning
            releaseSlot(true)
            busy = true
            error = null
            fun uncertain(message: String = "No se pudo verificar el cambio. Cierra y revisa Biblioteca antes de repetirlo.") {
                if (gate.finishUncertain(token, owner())) {
                    deadline = null
                    busy = false
                    error = message
                }
            }
            deadline = UI9ModalOutcomeDeadline { uncertain() }
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val result = try { operation() }
                catch (cancelled: CancellationException) { uncertain(); throw cancelled }
                catch (_: Exception) { uncertain(); return@launch }
                finally { releaseSlot(false) }
                when (result) {
                    is LocalVisibilityBatchResult.Hidden -> if (gate.finish(token, true, owner())) {
                        deadline = null
                        busy = false
                        success()
                    }
                    is LocalVisibilityBatchResult.Rejected -> uncertain(result.message + " Cierra y revisa Biblioteca.")
                }
            }
        },
    )
}
