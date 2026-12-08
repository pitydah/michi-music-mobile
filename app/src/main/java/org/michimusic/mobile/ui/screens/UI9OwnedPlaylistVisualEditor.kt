package org.michimusic.mobile.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Single lifecycle for both catalog and detail editors. No rebase or retry on conflict. */
@Composable
internal fun UI9OwnedPlaylistVisualEditor(
    session: UI9VisualEditSession,
    store: PlaylistVisualStore,
    isCurrentOwner: () -> Boolean,
    isTargetCurrent: () -> Boolean,
    targetPresent: Boolean,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
) = key(session) {
    val owner by rememberUpdatedState(isCurrentOwner)
    val target by rememberUpdatedState(isTargetCurrent)
    val dismiss by rememberUpdatedState(onDismiss)
    val success by rememberUpdatedState(onSuccess)
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var deadline by remember { mutableStateOf<org.michimusic.mobile.ui.components.UI9ModalOutcomeDeadline?>(null) }
    org.michimusic.mobile.ui.components.UI9ModalOutcomeDeadlineEffect(deadline)
    var error by remember { mutableStateOf<String?>(null) }
    var conflict by remember { mutableStateOf(false) }
    DisposableEffect(session) { onDispose { session.invalidate() } }
    androidx.compose.runtime.SideEffect {
        if (!targetPresent && !conflict) {
            session.revokeBeforeCommit()
            conflict = true
            error = "La playlist cambió. Cierra y vuelve a abrir el editor."
        }
    }
    PlaylistVisualEditorDialog(
        visual = session.baseline,
        isSaving = saving,
        errorMessage = error,
        canSubmit = !conflict && targetPresent,
        onDismiss = { if (owner() && session.tryClose()) dismiss() },
        onConfirm = {},
        onConfirmWithOutcome = confirm@{ request, receipt ->
            if (!owner() || conflict) return@confirm
            if (!target() || request.expectedVisual != session.baseline) {
                error = "La playlist o su apariencia cambió. Cierra y vuelve a abrir el editor."
                conflict = true
                return@confirm
            }
            val token = session.begin() ?: return@confirm
            saving = true
            error = null
            fun uncertain() {
                if (owner() && session.finishUncertain(token)) {
                    deadline = null
                    saving = false
                    receipt(null)
                    conflict = true
                    error = "No se pudo confirmar la apariencia. Cierra y vuelve a abrir para comprobar el resultado."
                }
            }
            deadline = org.michimusic.mobile.ui.components.UI9ModalOutcomeDeadline(::uncertain)
            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                val result = try {
                    store.applyVisualEdit(session.target.id, request,
                        isAuthorized = { session.permits(token) }, authorizeCommit = { session.claimCommit(token) })
                } catch (cancelled: CancellationException) { uncertain(); throw cancelled }
                catch (_: Exception) { uncertain(); return@launch }
                try {
                    if (!owner()) return@launch
                    when (result) {
                        PlaylistVisualEditResult.Success -> if (session.finish(token, true)) {
                            deadline = null
                            saving = false
                            receipt(org.michimusic.mobile.playback.UI9ResultFeedback.CONFIRMED)
                            try { success() } finally { dismiss() }
                        }
                        PlaylistVisualEditResult.Conflict -> if (session.finish(token, false)) {
                            deadline = null
                            saving = false
                            receipt(org.michimusic.mobile.playback.UI9ResultFeedback.REJECTED)
                            conflict = true
                            error = "La apariencia cambió o la edición perdió autoridad. Cierra y vuelve a abrir el editor."
                        }
                        is PlaylistVisualEditResult.Rejected -> if (session.hasClaimedCommit(token)) uncertain()
                        else if (session.finish(token, false)) {
                            deadline = null
                            saving = false
                            receipt(null) // no final preferences commit was admitted
                            val field = if (result.field == "banner") "Banner" else "Portada"
                            error = "$field: ${playlistImageImportErrorMessage(result.reason)}"
                        }
                    }
                } finally { uncertain() }
            }
        },
    )
}
