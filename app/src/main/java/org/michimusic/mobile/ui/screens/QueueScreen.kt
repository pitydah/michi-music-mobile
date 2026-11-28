package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.ui.res.painterResource
import org.michimusic.mobile.R
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import org.michimusic.core.models.Track
import org.michimusic.data.repository.FavoritesRepository
import org.michimusic.mobile.ui.components.AddToPlaylistDialog
import org.michimusic.mobile.ui.components.TrackActionBottomSheet
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koin.compose.koinInject
import org.michimusic.mobile.ui.components.AlbumArtView
import org.michimusic.mobile.ui.components.EqualizerWaveBars
import org.michimusic.mobile.ui.components.GlassCard
import org.michimusic.mobile.ui.components.AeroSurface
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.components.formatTimeMillis
import org.michimusic.mobile.ui.theme.GlassBorderHigh
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.GlassFillHigh
import org.michimusic.mobile.ui.theme.GlassFillLow
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SecondaryPurple
import org.michimusic.mobile.ui.theme.SurfaceDark
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextDim
import org.michimusic.mobile.ui.theme.TextMuted
import org.michimusic.mobile.ui.theme.TextPrimary
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.AeroGraphiteRaised
import org.michimusic.player.AudioController
import org.michimusic.mobile.playback.RemoteCommandStatus
import org.michimusic.mobile.playback.remoteQueueRemovalUnambiguous

@Composable
fun QueueScreen(
    onNavigateToPlaylists: () -> Unit = {},
    sessionManager: org.michimusic.mobile.playback.PlaybackSessionManager = koinInject(),
    controller: AudioController = koinInject(),
    favoritesRepo: FavoritesRepository = koinInject(),
) {
    val favoriteIds by favoritesRepo.observeFavoriteTrackIds().collectAsStateWithLifecycle(initialValue = emptySet())
    val coroutineScope = rememberCoroutineScope()
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()
    val localState by controller.state.collectAsStateWithLifecycle()
    val isReady by controller.isReady.collectAsStateWithLifecycle()
    val isRemote = sessionState.isRemoteActive
    val queue = if (isRemote) sessionState.queue else localState.queue
    val currentIndex = if (isRemote) sessionState.queueIndex else localState.queueIndex
    val isPlaying = if (isRemote) sessionState.isPlaying else localState.isPlaying
    var clearRequest by remember { mutableStateOf<QueueClearRequest?>(null) }

    // QueueEntry.entryId (local) identifies the occurrence; a Track ID does not.
    val queueTrackIds = queue.map { it.id }
    val remoteQueueHasStableItems = isRemote &&
        sessionState.queueItemIds.size == queue.size &&
        sessionState.queueItemIds.all { it.isNotBlank() } &&
        sessionState.queueItemIds.distinct().size == sessionState.queueItemIds.size
    val localEntryIds = if (isRemote) emptyList() else localState.queueEntries.map { it.entryId }
    val endpointId = sessionState.activeEndpoint.id
    val lastCommand = sessionState.lastRemoteCommand?.takeIf {
        isRemote && it.endpointId == endpointId
    }
    val remotePending = lastCommand?.status == RemoteCommandStatus.PENDING
    val canEditQueue = queueActionsEnabled(
        remote = isRemote,
        controllerReady = isReady,
        remoteConnected = sessionState.activeEndpoint.isConnected,
        remoteCommandPending = remotePending,
    )
    var selectedTrackForMenu by remember { mutableStateOf<QueueActionSelection?>(null) }
    var trackToAddToPlaylist by remember { mutableStateOf<Track?>(null) }
    var queueNotice by remember { mutableStateOf<String?>(null) }

    fun isValidSelection(selection: QueueActionSelection): Boolean = queueActionSelectionIsCurrent(
        selected = selection,
        currentTrackIds = queueTrackIds,
        currentEntryIds = localEntryIds,
        currentEndpointId = endpointId,
        remote = isRemote,
    )
    fun actOnSelection(selection: QueueActionSelection, action: () -> Unit) {
        if (!canEditQueue || !isValidSelection(selection)) {
            selectedTrackForMenu = null
            queueNotice = "La cola cambió o está sincronizando; selecciona la pista nuevamente"
            return
        }
        action()
    }
    LaunchedEffect(selectedTrackForMenu, queueTrackIds, localEntryIds, endpointId, isRemote) {
        if (selectedTrackForMenu?.let { !isValidSelection(it) } == true) {
            selectedTrackForMenu = null
            queueNotice = "La cola cambió; selecciona la pista nuevamente"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceObsidian)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = MichiSpacing.screenHorizontal),
        ) {
            Spacer(Modifier.height(16.dp))

            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "REPRODUCCIÓN",
                        style = MichiTypography.screenEyebrow,
                    )
                    Text(
                        text = "Cola de reproducción",
                        style = MichiTypography.sectionTitle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Queue contains tracks, not a verified originating playlist ID.
                // Navigate to the collection instead of fabricating a playlist route.
                Box(
                    modifier = Modifier.size(MichiSpacing.minTouchTarget)
                        .clickable(role = Role.Button, onClick = onNavigateToPlaylists)
                        .semantics { contentDescription = "Abrir Playlists" }
                        .testTag("queue_open_playlists"),
                    contentAlignment = Alignment.Center,
                ) {
                    // Same Phosphor asset as the Playlists dock tab, never a fabricated playlist ID.
                    Icon(
                        painter = painterResource(R.drawable.ic_dock_playlists),
                        contentDescription = null,
                        tint = PureWhite,
                        modifier = Modifier.size(24.dp),
                    )
                }
                if (queue.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(AeroGraphiteRaised)
                            .border(0.75.dp, org.michimusic.mobile.ui.theme.AeroHairline, RoundedCornerShape(12.dp))
                            .clickable(
                                enabled = canEditQueue,
                                role = Role.Button,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = PrimaryPink),
                                onClick = {
                                    clearRequest = QueueClearRequest(endpointId, isRemote,
                                        queueTrackIds, localEntryIds)
                                },
                            )
                            .semantics { contentDescription = "Vaciar cola de reproducción" }
                            .testTag("queue_clear")
                            .height(48.dp)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = null,
                                tint = PrimaryPink,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Limpiar",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = PrimaryPink,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Status Banner
            if (queue.isNotEmpty()) {
                // Queue status is one satin information rail; active track rows retain
                // their existing semantic pink/cyan highlighting below.
                AeroSurface(
                    role = AeroSurfaceRole.Content,
                    finish = AeroFinish.Satin,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            EqualizerWaveBars(
                                isPlaying = isPlaying,
                                barCount = 4,
                                color = TertiaryCyan,
                            )

                            Text(
                                text = "${queue.size} canciones en cola",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PureWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Text(
                            text = if (currentIndex in queue.indices) "Pista ${currentIndex + 1} de ${queue.size}" else "Ninguna seleccionada",
                            fontSize = 12.sp,
                            color = TextSecondary,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
            }

            // Remote outcomes must remain visible even when the queue is not empty.
            // ACCEPTED means received, not that playback/queue state was observed.
            val commandFeedback = when (lastCommand?.status) {
                RemoteCommandStatus.PENDING -> "Sincronizando cambios de cola con ${sessionState.activeEndpoint.name}…"
                RemoteCommandStatus.ACCEPTED -> lastCommand.resultMessage
                    ?: "Orden aceptada; falta confirmar la cola remota"
                RemoteCommandStatus.CONFLICT, RemoteCommandStatus.REJECTED,
                RemoteCommandStatus.UNSUPPORTED, RemoteCommandStatus.FAILED,
                RemoteCommandStatus.DISCONNECTED, RemoteCommandStatus.TIMED_OUT -> lastCommand.resultMessage
                    ?: "La operación de cola remota no se completó"
                else -> null
            }
            if (isRemote && !remoteQueueHasStableItems && queueTrackIds.size != queueTrackIds.distinct().size) {
                Text(
                    "La cola remota contiene pistas repetidas y el host no informa IDs de elemento; no se puede eliminar una aparición de forma segura",
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
            if (isRemote && sessionState.queueDegraded) {
                Text(
                    "Cola remota degradada: el host bloquea cambios hasta reconciliar" +
                        (sessionState.queueDegradedReason?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""),
                    color = org.michimusic.mobile.ui.theme.ErrorColor,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                )
                TextButton(
                    onClick = { sessionManager.reconcileRemoteQueue() },
                    modifier = Modifier.testTag("queue_reconcile_action"),
                ) {
                    Text("Reconciliar cola remota")
                }
            }
            if (commandFeedback != null || queueNotice != null) {
                Text(
                    text = queueNotice ?: commandFeedback.orEmpty(),
                    color = if (queueNotice != null || lastCommand?.status in setOf(
                            RemoteCommandStatus.CONFLICT, RemoteCommandStatus.REJECTED,
                            RemoteCommandStatus.UNSUPPORTED, RemoteCommandStatus.FAILED,
                            RemoteCommandStatus.DISCONNECTED, RemoteCommandStatus.TIMED_OUT,
                        )) org.michimusic.mobile.ui.theme.ErrorColor else TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).testTag("queue_feedback"),
                )
            }

            // Queue List
            if (queue.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(24.dp),
                    ) {
                        val endpointName = sessionState.activeEndpoint.name
                        val lastCmd = lastCommand
                        val isPending = lastCmd?.status == RemoteCommandStatus.PENDING
                        val isFailed = lastCmd?.status in setOf(
                            RemoteCommandStatus.CONFLICT, RemoteCommandStatus.REJECTED,
                            RemoteCommandStatus.UNSUPPORTED, RemoteCommandStatus.FAILED,
                            RemoteCommandStatus.DISCONNECTED, RemoteCommandStatus.TIMED_OUT,
                        )

                        Icon(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            tint = if (isFailed) org.michimusic.mobile.ui.theme.ErrorColor else TextMuted,
                            modifier = Modifier.size(56.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = when {
                                isPending -> "Sincronizando cola con $endpointName..."
                                isFailed -> "Error en cola de $endpointName"
                                isRemote -> "Cola remota vacía en $endpointName"
                                else -> "La cola está vacía"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = PureWhite,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when {
                                isPending -> "Esperando respuesta del host remoto..."
                                isFailed -> lastCmd?.resultMessage ?: "No se pudo actualizar la cola en el host remoto"
                                isRemote -> "No hay pistas en la cola del dispositivo $endpointName"
                                else -> "Reproduce una canción, álbum o playlist para comenzar"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isFailed) org.michimusic.mobile.ui.theme.ErrorColor.copy(alpha = 0.8f) else TextMuted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(queue, key = { idx, track ->
                        if (isRemote) "remote:$endpointId:$idx"
                        else localEntryIds.getOrNull(idx)?.let { "entry:$it" } ?: "local:${track.id}:$idx"
                    }) { idx, track ->
                        val isCurrent = idx == currentIndex
                        val selection = QueueActionSelection(
                            index = idx,
                            trackId = track.id,
                            orderedTrackIds = queueTrackIds,
                            localEntryId = if (isRemote) null else localEntryIds.getOrNull(idx),
                            endpointId = endpointId,
                            remote = isRemote,
                        )
                        GlassCard(
                            modifier = Modifier.fillMaxWidth().testTag("queue_item_$idx"),
                            backgroundColor = if (isCurrent) AeroGraphiteRaised else GlassFillLow,
                            borderColor = GlassBorderLow,
                            accent = if (isCurrent) PrimaryPinkContainer else null,
                            onClick = if (canEditQueue) ({
                                actOnSelection(selection) {
                                    queueNotice = null
                                    // Jump within this queue; NEVER transfer/rebuild it.
                                    val itemId = sessionState.queueItemIds.getOrNull(idx)
                                    if (itemId != null) {
                                        sessionManager.skipToQueueItem(itemId, track.id)
                                    } else {
                                        sessionManager.skipToQueueIndex(idx)
                                    }
                                }
                            }) else null,
                        ) {
                            // Separate track metadata from queue actions. Four 44dp icons
                            // alongside title/artwork did not fit 320dp screens.
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                // Index or Equalizer
                                Box(
                                    modifier = Modifier.size(28.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isCurrent && isPlaying) {
                                        EqualizerWaveBars(
                                            isPlaying = true,
                                            barCount = 3,
                                            color = TertiaryCyan,
                                        )
                                    } else {
                                        Text(
                                            text = (idx + 1).toString(),
                                            fontSize = 12.sp,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isCurrent) TertiaryCyan else TextMuted,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                }

                                // Thumbnail
                                AlbumArtView(
                                    coverStyle = org.michimusic.mobile.ui.components.coverStyleFor(track.coverId.ifBlank { track.title }),
                                    imageModel = track.coverId,
                                    fallbackMediaUri = track.filepath,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                )

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.title,
                                        fontSize = 14.sp,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                                        color = PureWhite,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = track.artist,
                                        fontSize = 12.sp,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                Text(
                                    text = formatTimeMillis(track.duration),
                                    fontSize = 12.sp,
                                    color = TextMuted,
                                )

                                } // Track content row
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    if (idx > 0) {
                                        MichiIconAction(
                                            icon = Icons.Default.KeyboardArrowUp,
                                            contentDescription = "Subir ${track.title} en la cola",
                                            onClick = { actOnSelection(selection) {
                                                queueNotice = null
                                                val itemId = sessionState.queueItemIds.getOrNull(idx)
                                                if (itemId != null) {
                                                    sessionManager.moveQueueItem(itemId, -1)
                                                } else {
                                                    sessionManager.moveQueueItem(idx, idx - 1)
                                                }
                                            } },
                                            enabled = canEditQueue,
                                            testTag = "queue_move_up_$idx",
                                            tint = TextSecondary,
                                            iconSize = 20.dp,
                                            minTargetSize = MichiSpacing.minTouchTarget,
                                        )
                                    }
                                    if (idx < queue.lastIndex) {
                                        MichiIconAction(
                                            icon = Icons.Default.KeyboardArrowDown,
                                            contentDescription = "Bajar ${track.title} en la cola",
                                            onClick = { actOnSelection(selection) {
                                                queueNotice = null
                                                val itemId = sessionState.queueItemIds.getOrNull(idx)
                                                if (itemId != null) {
                                                    sessionManager.moveQueueItem(itemId, 1)
                                                } else {
                                                    sessionManager.moveQueueItem(idx, idx + 1)
                                                }
                                            } },
                                            enabled = canEditQueue,
                                            testTag = "queue_move_down_$idx",
                                            tint = TextSecondary,
                                            iconSize = 20.dp,
                                            minTargetSize = MichiSpacing.minTouchTarget,
                                        )
                                    }
                                    MichiIconAction(
                                        icon = Icons.Default.Clear,
                                        contentDescription = if (isRemote && !remoteQueueHasStableItems &&
                                            !remoteQueueRemovalUnambiguous(queueTrackIds, idx))
                                            "No se puede quitar ${track.title}: identificador remoto repetido"
                                        else "Quitar ${track.title} de la cola",
                                        onClick = { actOnSelection(selection) {
                                            if (!isRemote || remoteQueueHasStableItems ||
                                                remoteQueueRemovalUnambiguous(queueTrackIds, idx)) {
                                                queueNotice = null
                                                val itemId = sessionState.queueItemIds.getOrNull(idx)
                                                if (itemId != null) {
                                                    sessionManager.removeQueueItem(itemId, track.id)
                                                } else {
                                                    sessionManager.removeFromQueue(idx)
                                                }
                                            }
                                        } },
                                        enabled = canEditQueue && (!isRemote || remoteQueueHasStableItems ||
                                            remoteQueueRemovalUnambiguous(queueTrackIds, idx)),
                                        testTag = "queue_remove_$idx",
                                        tint = org.michimusic.mobile.ui.theme.ErrorColor,
                                        iconSize = 18.dp,
                                        minTargetSize = MichiSpacing.minTouchTarget,
                                    )
                                    MichiIconAction(
                                        icon = Icons.Default.MoreVert,
                                        contentDescription = "Opciones de ${track.title}",
                                        onClick = {
                                            actOnSelection(selection) {
                                                queueNotice = null
                                                selectedTrackForMenu = selection
                                            }
                                        },
                                        enabled = canEditQueue,
                                        testTag = "queue_more_$idx",
                                        tint = TextSecondary,
                                        iconSize = 20.dp,
                                        minTargetSize = MichiSpacing.minTouchTarget,
                                    )
                                }
                            }
                        }
                    }

                    item {
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }

        clearRequest?.let { request ->
            AlertDialog(
                onDismissRequest = { clearRequest = null },
                title = { Text("Vaciar la cola") },
                text = { Text("Se quitarán ${queue.size} pistas de la cola actual. No se eliminarán archivos de tu biblioteca.") },
                confirmButton = {
                    TextButton(onClick = {
                        clearRequest = null
                        if (canEditQueue && queue.isNotEmpty() && queueClearRequestIsCurrent(
                                request, queueTrackIds, localEntryIds, endpointId, isRemote)) {
                            queueNotice = null
                            sessionManager.clearQueue()
                        } else {
                            queueNotice = "La cola cambió; no se ha vaciado ninguna cola"
                        }
                    }) { Text("Vaciar cola") }
                },
                dismissButton = {
                    TextButton(onClick = { clearRequest = null }) { Text("Cancelar") }
                },
                containerColor = SurfaceDark,
                titleContentColor = PureWhite,
                textContentColor = TextSecondary,
            )
        }

        selectedTrackForMenu?.takeIf { isValidSelection(it) }?.let { selected ->
            val track = queue[selected.index]
            TrackActionBottomSheet(
                track = track,
                isFavorite = favoriteIds.contains(track.id),
                onDismiss = { selectedTrackForMenu = null },
                onPlayNow = {
                    actOnSelection(selected) {
                        queueNotice = null
                        val itemId = sessionState.queueItemIds.getOrNull(selected.index)
                        if (itemId != null) {
                            sessionManager.skipToQueueItem(itemId, track.id)
                        } else {
                            sessionManager.skipToQueueIndex(selected.index)
                        }
                    }
                },
                onPlayNext = {
                    actOnSelection(selected) { sessionManager.playNext(track) }
                },
                onAddToQueue = {
                    actOnSelection(selected) { sessionManager.addToQueue(track) }
                },
                onAddToPlaylist = {
                    actOnSelection(selected) { trackToAddToPlaylist = track }
                },
                onToggleFavorite = {
                    actOnSelection(selected) {
                        coroutineScope.launch {
                            try {
                                favoritesRepo.toggleFavorite(track.id)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                android.util.Log.w("QueueScreen", "Favorite update failed", error)
                            }
                        }
                    }
                },
            )
        }

        trackToAddToPlaylist?.let { track ->
            AddToPlaylistDialog(
                tracks = listOf(track),
                onDismiss = { trackToAddToPlaylist = null },
            )
        }
    }
}
