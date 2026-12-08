package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.michimusic.data.repository.UI9PlaylistEdit
import org.michimusic.data.repository.UI9PlaylistEditResult
import org.michimusic.mobile.ui.components.UI9ModalGate
import org.michimusic.mobile.ui.components.UI9ModalOutcomeDeadline
import org.michimusic.mobile.ui.components.UI9ModalOutcomeDeadlineEffect
import org.michimusic.mobile.ui.components.rememberUI9RowGuard
import org.michimusic.mobile.ui.components.premium.AeroFloatingSurface
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TextSecondary

/** Local owner is retired on disposal; stale success/failure cannot close a new prompt.
 * Back/outside and confirm/cancel all share a single admission gate. */
@Composable
internal fun UI9PlaylistEditDialog(prompt: UI9PlaylistEditPrompt,
                                   current: () -> Boolean,
                                   ownerCurrent: () -> Boolean,
                                   submit: (UI9PlaylistEdit, (UI9PlaylistEditResult) -> Unit) -> Unit,
                                   onDismiss: () -> Unit, onSuccess: () -> Unit) {
    key(prompt) {
        val gate = remember { UI9ModalGate() }
        var busy by remember { mutableStateOf(false) }
        var deadline by remember { mutableStateOf<UI9ModalOutcomeDeadline?>(null) }
        UI9ModalOutcomeDeadlineEffect(deadline)
        var conflict by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var name by remember { mutableStateOf(prompt.expected.name) }
        val latestCurrent by rememberUpdatedState(current)
        val latestOwner by rememberUpdatedState(ownerCurrent)
        val latestSubmit by rememberUpdatedState(submit)
        val latestDismiss by rememberUpdatedState(onDismiss)
        val latestSuccess by rememberUpdatedState(onSuccess)
        DisposableEffect(gate) { onDispose { gate.invalidate() } }
        fun dismiss() { if (gate.tryClose(latestOwner())) latestDismiss() }
        fun confirm(admit: () -> (org.michimusic.mobile.playback.UI9ResultFeedback?) -> Unit) {
            if (!latestOwner()) { gate.invalidate(); return }
            if (conflict || !gate.isOpen) return
            if (!latestCurrent()) {
                conflict = true
                error = "La playlist cambió. Cierra y vuelve a abrir la confirmación."
                return
            }
            val edit = when (prompt.kind) {
                UI9PlaylistEditKind.RENAME -> UI9PlaylistEdit.Rename(name.trim().takeIf { it.isNotBlank() } ?: return)
                UI9PlaylistEditKind.DELETE -> UI9PlaylistEdit.Delete
                UI9PlaylistEditKind.REMOVE -> UI9PlaylistEdit.Remove(prompt.trackEvidence ?: return)
            }
            val token = gate.begin(latestOwner()) ?: return
            val receipt = admit()
            busy = true
            error = null
            fun uncertain() {
                if (gate.finishUncertain(token, latestOwner())) {
                    deadline = null
                    receipt(null)
                    busy = false
                    conflict = true
                    error = "No se pudo verificar el resultado. Cierra y revisa la playlist antes de volver a intentarlo."
                }
            }
            deadline = UI9ModalOutcomeDeadline(::uncertain)
            try { latestSubmit(edit) { result ->
                if (result == UI9PlaylistEditResult.FAILED) { uncertain(); return@latestSubmit }
                // Do not revalidate the old data snapshot here: a successful mutation
                // legitimately changes it. Only the exact modal instance may publish.
                if (gate.finish(token, result == UI9PlaylistEditResult.APPLIED, latestOwner())) {
                    deadline = null
                    busy = false
                    receipt(when (result) {
                        UI9PlaylistEditResult.APPLIED -> org.michimusic.mobile.playback.UI9ResultFeedback.CONFIRMED
                        UI9PlaylistEditResult.CONFLICT, UI9PlaylistEditResult.INVALID -> org.michimusic.mobile.playback.UI9ResultFeedback.REJECTED
                        else -> null
                    })
                    when (result) {
                        UI9PlaylistEditResult.APPLIED -> latestSuccess()
                        UI9PlaylistEditResult.CONFLICT -> {
                            conflict = true
                            error = "La playlist cambió o hay otra operación activa. Vuelve a abrir la confirmación."
                        }
                        UI9PlaylistEditResult.INVALID -> error = "Revisa el nombre de la playlist."
                        UI9PlaylistEditResult.FAILED -> Unit // handled as uncertain above
                    }
                }
            } } catch (cancelled: kotlinx.coroutines.CancellationException) {
                uncertain()
                throw cancelled
            } catch (error: Exception) {
                // A synchronous throw is not proof that no write was dispatched.
                // Preserve errors thrown by a terminal UI callback, not a second result.
                if (!gate.isBusy) throw error
                uncertain()
            }
        }
        val tag = when (prompt.kind) {
            UI9PlaylistEditKind.RENAME -> "rename_playlist_dialog"
            UI9PlaylistEditKind.DELETE -> "delete_playlist_dialog"
            UI9PlaylistEditKind.REMOVE -> "remove_track_dialog"
        }
        Dialog(onDismissRequest = { dismiss() },
            properties = DialogProperties(dismissOnBackPress = !busy, dismissOnClickOutside = !busy)) {
            AeroFloatingSurface(shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().padding(8.dp).testTag(tag)) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(when (prompt.kind) {
                        UI9PlaylistEditKind.RENAME -> "Renombrar playlist"
                        UI9PlaylistEditKind.DELETE -> "Eliminar playlist"
                        UI9PlaylistEditKind.REMOVE -> "Quitar de la playlist"
                    }, style = MaterialTheme.typography.titleLarge, color = PureWhite)
                    if (prompt.kind == UI9PlaylistEditKind.RENAME) {
                        OutlinedTextField(value = name, onValueChange = { name = it },
                            enabled = !busy && !conflict, singleLine = true,
                            label = { Text("Nombre de playlist") },
                            modifier = Modifier.fillMaxWidth().testTag("rename_playlist_dialog_field"))
                    } else {
                        Text(if (prompt.kind == UI9PlaylistEditKind.DELETE)
                            "¿Eliminar ${prompt.expected.name}? Las canciones no se eliminarán del dispositivo."
                            else "¿Quitar ${prompt.trackTitle} de ${prompt.expected.name}?", color = TextSecondary)
                    }
                    error?.let { message ->
                        Text(message, color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("ui9_playlist_edit_error"))
                    }
                    if (busy) Text("Guardando…", color = TextSecondary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    // Stacked controls remain full-width at 320dp, landscape and large font.
                    val enabled = !busy && !conflict && (prompt.kind != UI9PlaylistEditKind.RENAME || name.isNotBlank())
                    val commit = rememberUI9RowGuard(listOf(prompt, "confirm", name), enabled)
                    val cancel = rememberUI9RowGuard(listOf(prompt, "cancel"), !busy)
                    val admit = org.michimusic.mobile.ui.components.rememberUI9OutcomeAdmission()
                    Button(onClick = { commit.dispatch { confirm(admit) } }, enabled = commit.enabled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).then(commit.modifier).testTag(tag + "_confirm_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryPinkContainer)) {
                        Text(when (prompt.kind) {
                            UI9PlaylistEditKind.RENAME -> "Guardar"
                            UI9PlaylistEditKind.DELETE -> "Eliminar"
                            UI9PlaylistEditKind.REMOVE -> "Quitar"
                        })
                    }
                    OutlinedButton(onClick = { cancel.dispatch { dismiss() } }, enabled = cancel.enabled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).then(cancel.modifier).testTag(tag + "_cancel_button")) {
                        Text("Cancelar")
                    }
                }
            }
        }
    }
}
