package org.michimusic.mobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.res.pluralStringResource
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.michimusic.core.models.Track
import org.michimusic.data.repository.PlaylistRepository
import org.michimusic.mobile.ui.motion.aeroTrackArtworkCoverModel
import org.michimusic.mobile.ui.motion.aeroTrackArtworkFallbackUri
import org.michimusic.mobile.ui.metadata.LocalMetadataEditorLauncher
import org.michimusic.mobile.ui.theme.GlassBorderHigh
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.GlassFillLow
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceDark
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextMuted
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackActionBottomSheet(
    track: Track,
    isFavorite: Boolean = false,
    onDismiss: () -> Unit,
    onPlayNow: () -> Unit = {},
    onPlayNext: () -> Unit = {},
    onAddToQueue: () -> Unit = {},
    onAddToPlaylist: () -> Unit = {},
    onToggleFavorite: () -> Unit = {},
    onViewSignalTruth: (() -> Unit)? = null,
    // Only Now Playing supplies this optional, user-initiated CUE action.
    onImportCue: (() -> Unit)? = null,
    onHideFromLibrary: (suspend () -> org.michimusic.data.repository.LocalVisibilityResult)? = null,
    onHideSuccess: (() -> Unit)? = null,
    // Optional read-only load receipt for Android UI7 instrumented verification.
    onArtworkLoad: ((Boolean) -> Unit)? = null,
    owner: Any? = null,
    isCurrentOwner: () -> Boolean = { true },
) {
    val identity = UI9ModalTrackIdentity(track.id, track.sourceId, track.source.name, track.filepath, track.size, track.contentHash)
    val gate = remember(identity, owner) { UI9ModalGate() }
    DisposableEffect(gate) { onDispose { gate.invalidate() } }
    var confirmingHide by remember(gate) { mutableStateOf(false) }
    var hideBusy by remember(gate) { mutableStateOf(false) }
    var hideDeadline by remember(gate) { mutableStateOf<UI9ModalOutcomeDeadline?>(null) }
    UI9ModalOutcomeDeadlineEffect(hideDeadline)
    var consumed by remember(gate) { mutableStateOf(false) }
    var hideError by remember(gate) { mutableStateOf<String?>(null) }
    var showExtendedMetadata by remember(gate) { mutableStateOf(false) }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestHideSuccess by rememberUpdatedState(onHideSuccess)
    val latestOwner by rememberUpdatedState(isCurrentOwner)
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val editorLauncher = LocalMetadataEditorLauncher.current
    val hideScope = rememberCoroutineScope()
    val actionEnabled = !hideBusy && !consumed && !confirmingHide
    fun finishAction(dismissFirst: Boolean = false, action: () -> Unit) {
        if (!latestOwner() || confirmingHide || !gate.tryClose()) return
        consumed = true
        if (dismissFirst) {
            focusManager.clearFocus(force = true)
            latestDismiss()
            action()
        } else {
            try { action() } finally { latestDismiss() }
        }
    }
    val confirmSheetChange = remember(gate) {
        { value: androidx.compose.material3.SheetValue ->
            value != androidx.compose.material3.SheetValue.Hidden || !gate.isBusy
        }
    }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true, confirmValueChange = confirmSheetChange,
    )
    androidx.compose.runtime.key(gate) {
    org.michimusic.mobile.ui.components.premium.MichiBottomSheet(
        onDismissRequest = {
            if (latestOwner() && gate.tryClose()) { consumed = true; latestDismiss() }
        },
        sheetState = sheetState,
    ) {
        val admitOutcome = rememberUI9OutcomeAdmission()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("track_action_sheet")
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            // Header: Track preview
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Same resolution as Now Playing for the exact track whose
                // actions are open: model cover first, then a real local file
                // for embedded art, never a fabricated remote/local path.
                AlbumArtView(
                    coverStyle = coverStyleFor(track.coverId.ifBlank { track.title }),
                    imageModel = aeroTrackArtworkCoverModel(track.source, track.coverId),
                    fallbackMediaUri = aeroTrackArtworkFallbackUri(track.source, track.filepath),
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .testTag("track_action_artwork"),
                    onImageResult = onArtworkLoad,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = PureWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("track_action_title"),
                    )
                    Text(
                        text = track.artist.ifBlank { "Artista desconocido" },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            TrackActionMenuItem(
                icon = Icons.Default.PlayArrow,
                title = "Reproducir ahora",
                enabled = actionEnabled,
                onClick = { finishAction(action = onPlayNow) },
            )

            TrackActionMenuItem(
                icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                title = "Reproducir siguiente",
                enabled = actionEnabled,
                onClick = { finishAction(action = onPlayNext) },
            )

            TrackActionMenuItem(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                title = "Añadir a la cola",
                enabled = actionEnabled,
                onClick = { finishAction(action = onAddToQueue) },
            )

            TrackActionMenuItem(
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                title = "Añadir a playlist",
                enabled = actionEnabled,
                onClick = { finishAction(action = onAddToPlaylist) },
            )

            TrackActionMenuItem(
                icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                title = if (isFavorite) "Quitar de favoritos" else "Añadir a favoritos",
                tint = if (isFavorite) PrimaryPink else PureWhite,
                enabled = actionEnabled,
                onClick = { finishAction(action = onToggleFavorite) },
            )

            if (onViewSignalTruth != null) {
                TrackActionMenuItem(
                    icon = Icons.Default.GraphicEq,
                    title = "Cadena de audio y señal (Signal Truth)",
                    tint = TertiaryCyan,
                    enabled = actionEnabled,
                    onClick = { finishAction(action = onViewSignalTruth) },
                )
            }

            if (onImportCue != null) {
                TrackActionMenuItem(
                    icon = Icons.Default.Info,
                    title = "Importar archivo CUE",
                    tint = TertiaryCyan,
                    onClick = {
                        onImportCue()
                        onDismiss()
                    },
                )
            }

            // A user gesture is the ONLY trigger for the cold Room lookup.
            // Do not attempt metadata reads on peer/remote tracks or by scrolling.
            if (track.filepath.startsWith("content://") && track.id.isNotBlank()) {
                // One editor for every origin. The menu is dismissed before the
                // immersive destination is pushed, so two modal surfaces never coexist.
                TrackActionMenuItem(
                    icon = Icons.Default.Edit,
                    title = "Editar metadatos",
                    tint = TextSecondary,
                    highlight = false,
                    testTag = "track_menu_edit_metadata",
                    enabled = actionEnabled,
                    onClick = {
                        finishAction(dismissFirst = true) {
                            editorLauncher(
                                org.michimusic.mobile.ui.metadata.MetadataEditorLaunchRequest(
                                    sourceId = track.sourceId,
                                    trackId = track.id,
                                    trackUri = track.filepath,
                                    expectedSize = track.size,
                                    origin = org.michimusic.mobile.ui.metadata.MetadataEditorOrigin.TRACK_MENU,
                                )
                            )
                        }
                    },
                )
                TrackActionMenuItem(
                    icon = Icons.Default.Info,
                    title = if (showExtendedMetadata) "Ocultar información del archivo"
                        else "Ver información del archivo",
                    tint = TertiaryCyan,
                    enabled = actionEnabled,
                    onClick = { if (gate.isOpen && !confirmingHide) showExtendedMetadata = !showExtendedMetadata },
                )
                if (showExtendedMetadata && actionEnabled) TrackExtendedMetadataDetails(track)
            }

            if (onHideFromLibrary != null) {
                if (!confirmingHide) {
                    TrackActionMenuItem(
                        icon = Icons.Default.VisibilityOff,
                        title = "Quitar de biblioteca",
                        tint = TextSecondary,
                        enabled = actionEnabled,
                        onClick = {
                            if (gate.isOpen) {
                                showExtendedMetadata = false
                                confirmingHide = true
                            }
                        },
                    )
                } else {
                    Text("Quitar de biblioteca", color = PureWhite,
                        style = MaterialTheme.typography.titleMedium)
                    Text("La canción dejará de mostrarse en Michi. El archivo original permanecerá en tu dispositivo.",
                        color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                    if (hideError != null) Text(hideError.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    // 320dp and large font: controls stack instead of compressing the labels.
                    UI9ModalTextAction(identity = listOf(gate, "hide"),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        enabled = !hideBusy && !consumed && gate.isOpen,
                        onClick = {
                            val attempt = if (confirmingHide && latestOwner()) gate.begin() else null
                            if (attempt != null) {
                                val outcomeFeedback = admitOutcome()
                                hideBusy = true
                                hideError = null
                                fun uncertain() {
                                    if (gate.finishUncertain(attempt, latestOwner())) {
                                        hideDeadline = null
                                        hideBusy = false
                                        outcomeFeedback(null)
                                        hideError = "No se pudo verificar el cambio. Cierra y revisa Biblioteca antes de repetirlo."
                                    }
                                }
                                hideDeadline = UI9ModalOutcomeDeadline(::uncertain)
                                hideScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                                    val result = try { onHideFromLibrary() }
                                    catch (cancel: kotlinx.coroutines.CancellationException) { uncertain(); throw cancel }
                                    catch (_: Exception) { uncertain(); return@launch }
                                    try {
                                        if (result == org.michimusic.data.repository.LocalVisibilityResult.Hidden) {
                                            if (latestOwner() && gate.finish(attempt, success = true)) {
                                                hideDeadline = null
                                                hideBusy = false
                                                consumed = true
                                                outcomeFeedback(org.michimusic.mobile.playback.UI9ResultFeedback.CONFIRMED)
                                                try { latestHideSuccess?.invoke() } finally { latestDismiss() }
                                            }
                                        } else if (result is org.michimusic.data.repository.LocalVisibilityResult.Rejected) {
                                            if (gate.finish(attempt, success = false, ownerCurrent = latestOwner())) {
                                                hideDeadline = null
                                                hideBusy = false
                                                outcomeFeedback(org.michimusic.mobile.playback.UI9ResultFeedback.REJECTED)
                                                hideError = result.message
                                            }
                                        } else uncertain()
                                    } finally { uncertain() }
                                }
                            }
                        },
                    ) { Text(if (hideBusy) "Guardando…" else "Quitar de Michi") }
                    UI9ModalTextAction(identity = listOf(gate, "cancel_hide"),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        enabled = !hideBusy && !consumed,
                        onClick = {
                            if (gate.isOpen) { confirmingHide = false; hideError = null }
                            else if (gate.tryClose(latestOwner())) { consumed = true; latestDismiss() }
                        },
                    ) { Text("Cancelar") }
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
    }
}

@Composable
private fun TrackActionMenuItem(
    icon: ImageVector,
    title: String,
    tint: androidx.compose.ui.graphics.Color = PureWhite,
    highlight: Boolean = false,
    testTag: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(8.dp))
            .then(if (highlight) Modifier.background(PrimaryPink.copy(alpha = 0.14f)) else Modifier)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { if (!enabled) disabled() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlight) PrimaryPink else tint,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (highlight) PrimaryPink else PureWhite,
            modifier = Modifier.weight(1f),
        )
        if (highlight) {
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
                color = PrimaryPink,
                modifier = Modifier.padding(end = 4.dp),
            )
        }
    }
}

@Composable
fun AddToPlaylistDialog(
    tracks: List<Track>,
    onDismiss: () -> Unit,
    playlistRepo: PlaylistRepository = koinInject(),
    onSuccess: (() -> Unit)? = null,
    owner: Any? = null,
    isCurrentOwner: () -> Boolean = { true },
    isSelectionCurrent: () -> Boolean = { true },
    dialogTag: String = "add_to_playlist_dialog",
) {
    val identities = tracks.map { UI9ModalTrackIdentity(it.id, it.sourceId, it.source.name, it.filepath, it.size, it.contentHash) }
    val gate = remember(identities, playlistRepo, owner) { UI9ModalGate() }
    DisposableEffect(gate) { onDispose { gate.invalidate() } }
    val coroutineScope = rememberCoroutineScope()
    val playlists by playlistRepo.observePlaylists().collectAsStateWithLifecycle(initialValue = emptyList())
    val latestPlaylists by rememberUpdatedState(playlists)
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestSuccess by rememberUpdatedState(onSuccess)
    val latestOwner by rememberUpdatedState(isCurrentOwner)
    val latestSelection by rememberUpdatedState(isSelectionCurrent)
    val feedbackContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var isAdding by remember(gate) { mutableStateOf(false) }
    var addDeadline by remember(gate) { mutableStateOf<UI9ModalOutcomeDeadline?>(null) }
    UI9ModalOutcomeDeadlineEffect(addDeadline)
    var consumed by remember(gate) { mutableStateOf(false) }
    var addError by remember(gate) { mutableStateOf<String?>(null) }
    val selection = tracks.map(org.michimusic.data.repository.UI9PlaylistTrackEvidence.Companion::capture)
    fun dismiss() { if (latestOwner() && gate.tryClose()) { consumed = true; latestDismiss() } }

    androidx.compose.runtime.key(gate) {
    UI9ScopedDialog(onDismissRequest = { dismiss() }) {
        val admitOutcome = rememberUI9OutcomeAdmission()
        // Same smoked floating material as other Aero dialogs; no independent
        // opaque popup skin or additional nested framing.
        AeroSurface(
            role = AeroSurfaceRole.Floating,
            finish = AeroFinish.Smoked,
            shape = RoundedCornerShape(20.dp),
            borderStroke = BorderStroke(1.dp, GlassBorderHigh),
            modifier = Modifier.fillMaxWidth().padding(16.dp).testTag(dialogTag),
        ) {
            UI9ModalListViewport(listTag = "ui9_context_playlist_list", header = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Añadir a playlist",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = PureWhite,
                )
                val description = if (tracks.size == 1) {
                    "Selecciona una playlist para «${tracks.first().title}»"
                } else {
                    "Selecciona una playlist para ${tracks.size} canciones"
                }
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )

                if (addError != null) {
                    Text(
                        text = addError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = ui9LiveStatusModifier(),
                    )
                }
                }
            }, footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    UI9ModalTextAction(identity = listOf(gate, "cancel_add"),
                        onClick = { dismiss() },
                        enabled = !isAdding && !consumed,
                    ) {
                        Text(text = "Cancelar", color = TextSecondary)
                    }
                }
            }) {
                if (isAdding) {
                    item(key = "ui9_append_pending") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = PrimaryPink,
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Añadiendo canciones...",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    }
                } else if (playlists.isEmpty()) {
                    item(key = "ui9_append_empty") { Text(
                        text = "No tienes playlists creadas.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted,
                        modifier = Modifier.padding(vertical = 12.dp),
                    ) }
                } else {
                        items(playlists, key = { "playlist:${it.id}" }) { pl ->
                            val playlistIdentity = listOf(pl.id, pl.sourceId, pl.name, pl.trackCount, pl.trackIds.toList())
                            val guard = rememberUI9RowGuard(listOf(gate, playlistIdentity), !isAdding && !consumed && gate.isOpen)
                            AeroCard(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                finish = AeroFinish.Plain,
                                onClick = guard.bind {
                                    val current = latestPlaylists.filter { it.id == pl.id }.singleOrNull()
                                    val valid = latestOwner() && latestSelection() && selection.isNotEmpty() && current != null &&
                                        selection.all { it.valid() } &&
                                        listOf(current.id, current.sourceId, current.name, current.trackCount, current.trackIds) == playlistIdentity
                                    if (!valid && latestOwner() && gate.isOpen) {
                                        addError = "La selección o la playlist ya no es verificable. Vuelve a abrir el menú."
                                        admitOutcome()(org.michimusic.mobile.playback.UI9ResultFeedback.REJECTED)
                                    }
                                    val attempt = if (valid) gate.begin() else null
                                    if (attempt != null) {
                                        val outcomeFeedback = admitOutcome()
                                        isAdding = true
                                        addError = null
                                        fun uncertain() {
                                            if (gate.finishUncertain(attempt, latestOwner())) {
                                                addDeadline = null
                                                isAdding = false
                                                outcomeFeedback(null)
                                                addError = "No se pudo verificar el resultado. Cierra y revisa la playlist antes de repetirlo."
                                            }
                                        }
                                        addDeadline = UI9ModalOutcomeDeadline(::uncertain)
                                        coroutineScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                                            val result = try {
                                                val expected = org.michimusic.data.repository.UI9PlaylistEditSnapshot(pl.id, pl.name, pl.trackCount, pl.trackIds)
                                                playlistRepo.editConfirmed(expected, org.michimusic.data.repository.UI9PlaylistEdit.Append(selection))
                                            } catch (c: kotlinx.coroutines.CancellationException) { uncertain(); throw c }
                                            catch (_: Exception) { uncertain(); return@launch }
                                            try {
                                                if (result == org.michimusic.data.repository.UI9PlaylistEditResult.APPLIED) {
                                                    if (latestOwner() && gate.finish(attempt, true)) {
                                                        addDeadline = null
                                                        isAdding = false
                                                        consumed = true
                                                        outcomeFeedback(org.michimusic.mobile.playback.UI9ResultFeedback.CONFIRMED)
                                                        try {
                                                            val success = latestSuccess
                                                            if (success != null) success() else android.widget.Toast.makeText(feedbackContext,
                                                                "Canciones añadidas a playlist", android.widget.Toast.LENGTH_SHORT).show()
                                                        } finally { latestDismiss() }
                                                    }
                                                } else if (result == org.michimusic.data.repository.UI9PlaylistEditResult.FAILED) {
                                                    uncertain()
                                                } else if (gate.finish(attempt, false, latestOwner())) {
                                                    addDeadline = null
                                                    isAdding = false
                                                    outcomeFeedback(org.michimusic.mobile.playback.UI9ResultFeedback.REJECTED)
                                                    addError = "La selección o la playlist cambió, o contiene canciones ya presentes. Revisa antes de añadir."
                                                }
                                            } finally { uncertain() }
                                        }
                                    }
                                },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = pl.name,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = PureWhite,
                                    )
                                    Text(
                                        text = pluralStringResource(R.plurals.track_count, pl.trackCount, pl.trackCount),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                    )
                                }
                            }
                        }
                }
            }
        }
    }
    }
}
