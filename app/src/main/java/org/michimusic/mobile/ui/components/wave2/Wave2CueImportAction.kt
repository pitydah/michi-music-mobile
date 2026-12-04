package org.michimusic.mobile.ui.components.wave2

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import org.michimusic.data.cache.toTrack
import org.michimusic.player.PlayerDependencies
import org.michimusic.core.intelligence.MichiPlaybackIntentFence
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.player.wave2.Wave2CueImportPolicy
import org.michimusic.player.wave2.Wave2CueOwnedQueuePolicy
import org.michimusic.player.wave2.Wave2CueSessionReceipt
import org.michimusic.player.wave2.Wave2CueTextDecoder
import org.michimusic.player.wave2.Wave2SavedCueProgram
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * CUE import from the currently selected physical track and, optionally, other
 * already selected LOCAL rows of the SAME playback queue/library.
 *
 * External SAF mode additionally accepts explicitly picked audio outside the queue,
 * only if already indexed under the anchor's existing persisted tree. No automatic
 * filesystem scanning, URI resolution from CUE FILE, new persisted grant, or
 * playback before explicit confirmation. The real MediaSession owner independently
 * revalidates every physical track before accepting the complete program.
 */
@Composable
fun Wave2CueImportAction(
    currentTrack: Track?,
    localPlaybackEligible: Boolean,
    manager: PlaybackSessionManager,
    modifier: Modifier = Modifier,
    queueTracks: List<Track> = emptyList(),
    launchRequestId: Long = 0L,
    showLaunchButton: Boolean = true,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val latestTrack by rememberUpdatedState(currentTrack)
    val latestLocal by rememberUpdatedState(localPlaybackEligible)
    val latestQueue by rememberUpdatedState(queueTracks)
    val owner = currentTrack?.takeIf {
        localPlaybackEligible && it.source == TrackSource.LOCAL &&
            it.id.isNotBlank() && !it.id.startsWith("cue-v1-") &&
            Wave2CueSessionReceipt.allowedLocalPath(it.filepath) &&
            it.duration in 1L..86_400_000L
    }
    // At most 128 physical rows may be inspected on the IO dispatcher. With a
    // larger queue, the explicit current file is still supported by itself.
    val queueFingerprint = queueTracks.take(Wave2CueOwnedQueuePolicy.MAX_QUEUE_ROWS + 1)
        .map { TrackStamp.of(it) }
    var request by remember { mutableStateOf<PickerRequest?>(null) }
    var preview by remember { mutableStateOf<CuePreview?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var requestSerial by remember { mutableStateOf(0L) }
    var pickerInFlight by remember { mutableStateOf(false) }
    var chooseImport by remember { mutableStateOf(false) }
    var externalPreview by remember { mutableStateOf<ExternalCuePreview?>(null) }
    var savedPreview by remember { mutableStateOf<SavedCuePreview?>(null) }
    var savedAvailable by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        savedAvailable = withContext(Dispatchers.IO) { cuePreferences(context).contains("program_v1") }
    }
    // An external selection can refer to indexed documents outside the active queue.
    // For the initial release, require a bounded queue and a SAF tree-bound anchor.
    val canExternal = owner?.let { it.sourceId.isNotBlank() &&
        it.filepath.startsWith("content://") &&
        runCatching { DocumentsContract.isTreeUri(Uri.parse(it.filepath)) }.getOrDefault(false) &&
        queueTracks.size <= Wave2CueOwnedQueuePolicy.MAX_QUEUE_ROWS } == true

    LaunchedEffect(owner?.id, owner?.sourceId, owner?.filepath, owner?.duration, owner?.source,
        localPlaybackEligible, queueFingerprint) {
        // A queue mutation or handoff invalidates both pending picker and preview.
        preview = null
        externalPreview = null
        savedPreview = null
        chooseImport = false
        request = null
        requestSerial++
        busy = false
        error = null
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { document: Uri? ->
        pickerInFlight = false
        val submitted = request
        val serial = requestSerial
        request = null
        if (document == null || submitted == null) {
            busy = false
        } else {
            scope.launch {
                val loaded = try {
                    withContext(Dispatchers.IO) { readCuePreview(context, document, submitted) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (serial != requestSerial) return@launch
                busy = false
                if (!latestLocal || !submitted.anchor.matches(latestTrack) ||
                    !submitted.sameQueue(latestQueue)) return@launch
                preview = loaded
                error = if (loaded == null)
                    "No se pudo verificar el CUE contra archivos físicos locales ya presentes " +
                        "en esta cola. Nombres duplicados, permisos ajenos o segmentos inválidos se rechazan."
                else null
            }
        }
    }

    val externalPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { documents ->
        pickerInFlight = false
        val submitted = request
        val serial = requestSerial
        request = null
        if (submitted == null || documents.isEmpty()) busy = false
        else scope.launch {
            val loaded = try {
                withContext(Dispatchers.IO) { readExternalCuePreview(context, documents, submitted) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            if (serial != requestSerial) return@launch
            busy = false
            if (!latestLocal || !submitted.anchor.matches(latestTrack) ||
                !submitted.sameQueue(latestQueue) || !submitted.authorityCurrent()) return@launch
            externalPreview = loaded
            error = if (loaded == null) "Selecciona exactamente un CUE y sus archivos de audio ya indexados " +
                "en la misma biblioteca SAF. No se admiten nombres ambiguos ni archivos sin acceso de lectura." else null
        }
    }

    fun captureRequest(localOwner: Track): PickerRequest {
        val stamp = OwnerStamp(localOwner.id, localOwner.sourceId, localOwner.filepath,
            localOwner.duration, localOwner)
        val candidates = if (queueTracks.size <= Wave2CueOwnedQueuePolicy.MAX_QUEUE_ROWS)
            (listOf(localOwner) + queueTracks).distinctBy { TrackStamp.of(it) } else listOf(localOwner)
        val authority = PlayerDependencies.outputAuthority.value
        val occurrence = PlayerDependencies.playbackEvidenceOccurrence.value
        val intent = MichiPlaybackIntentFence.snapshot()
        return PickerRequest(stamp, queueFingerprint, candidates) {
            authority.isLocal && authority.endpointId == "local_phone" &&
                intent.localAllowed && !intent.pending && occurrence.isBound &&
                occurrence.trackId == stamp.id && occurrence.sourceId == stamp.sourceId &&
                PlayerDependencies.outputAuthority.value == authority &&
                PlayerDependencies.playbackEvidenceOccurrence.value == occurrence &&
                MichiPlaybackIntentFence.snapshot() == intent
        }
    }

    fun launchPicker(localOwner: Track, multiple: Boolean) {
        if (busy || pickerInFlight) return
        request = captureRequest(localOwner)
        busy = true
        pickerInFlight = true
        try {
            if (multiple) externalPicker.launch(arrayOf("*/*")) else picker.launch(arrayOf("*/*"))
        } catch (_: RuntimeException) {
            pickerInFlight = false
            busy = false
            request = null
            error = "No se pudo abrir el selector de documentos de Android."
        }
    }

    val beginCueImport: () -> Unit = {
        val localOwner = owner
        if (localOwner != null && !busy && !pickerInFlight) {
            preview = null
            externalPreview = null
            savedPreview = null
            error = null
            requestSerial++
            if (canExternal) chooseImport = true else launchPicker(localOwner, false)
        }
    }
    // A contextual gesture closes the menu first. The parser and confirmation
    // remain mounted here while ActivityResult/OpenDocument is in flight.
    LaunchedEffect(launchRequestId) {
        if (!showLaunchButton && launchRequestId > 0L) beginCueImport()
    }
    if (showLaunchButton && owner != null) {
        OutlinedButton(
            modifier = modifier.testTag("wave2_cue_import_open"),
            enabled = !busy && !pickerInFlight,
            onClick = beginCueImport,
        ) { Text(if (busy) "Leyendo CUE…" else "Abrir CUE (pista o cola local)") }
    }

    if (chooseImport) {
        AlertDialog(
            onDismissRequest = { chooseImport = false },
            title = { Text("Abrir CUE") },
            text = {
                androidx.compose.foundation.layout.Column {
                    Text("Usa archivos de la cola o elige un CUE y sus archivos ya indexados en esta biblioteca SAF. No se añaden permisos persistentes.")
                    if (savedAvailable) {
                        TextButton(enabled = canExternal && !busy, onClick = {
                            val localOwner = owner ?: return@TextButton
                            chooseImport = false; busy = true
                            val serial = requestSerial
                            val submitted = captureRequest(localOwner)
                            scope.launch {
                                val loaded = try { withContext(Dispatchers.IO) {
                                    loadSavedCue(context)?.let { readSavedCuePreview(context, it, submitted) }
                                } } catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { null }
                                if (serial != requestSerial) return@launch
                                busy = false
                                if (!submitted.authorityCurrent() || !submitted.sameQueue(latestQueue)) return@launch
                                savedPreview = loaded
                                if (loaded == null) error = "El programa guardado ya no coincide con los documentos o permisos de esta biblioteca."
                            }
                        }) { Text("Abrir programa CUE guardado") }
                        TextButton(enabled = !busy, onClick = {
                            busy = true
                            val serial = requestSerial
                            scope.launch {
                                val cleared = withContext(Dispatchers.IO) { cuePreferences(context).edit().remove("program_v1").commit() }
                                savedAvailable = !cleared
                                if (serial == requestSerial) { busy = false; chooseImport = false }
                                if (!cleared) error = "No se pudo eliminar el programa guardado."
                            }
                        }) { Text("Eliminar programa guardado") }
                    }
                }
            },
            dismissButton = { TextButton(onClick = {
                chooseImport = false
                owner?.let { launchPicker(it, false) }
            }) { Text("Desde la cola") } },
            confirmButton = { TextButton(enabled = canExternal, onClick = {
                chooseImport = false
                owner?.let { launchPicker(it, true) }
            }, modifier = Modifier.testTag("wave2_cue_external_pick")) { Text("Elegir archivos SAF") } },
        )
    }
    externalPreview?.let { item ->
        AlertDialog(
            onDismissRequest = { if (!busy) externalPreview = null },
            title = { Text("Reproducir CUE externo") },
            text = { androidx.compose.foundation.layout.Column { Text("${item.verified.preview.segments.size} segmentos de " +
                "${item.verified.preview.documents.size} archivos de esta biblioteca. " +
                "Se verificará de nuevo la selección antes de reemplazar la cola. " +
                "La sesión de reproducción es temporal. Puedes guardar el programa por separado, sin nuevos permisos.")
                    TextButton(enabled = !busy, onClick = {
                        busy = true
                        val serial = requestSerial
                        scope.launch {
                            val saved = try { withContext(Dispatchers.IO) {
                                val checked = readExternalCuePreview(context, item.pickedUris, item.request)
                                if (checked == null || checked.verified != item.verified || checked.cueText != item.cueText) false
                                else {
                                    val stamps = checked.verified.preview.documents.values.map { currentFileStamp(context, it) }
                                    if (stamps.any { it == null } || !item.request.authorityCurrent()) false
                                    else saveCueDefinition(context, Wave2SavedCueProgram.Definition(checked.cueText, stamps.filterNotNull()))
                                }
                            } } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { false }
                            if (saved) savedAvailable = true
                            if (serial != requestSerial) return@launch
                            busy = false
                            if (saved) externalPreview = null
                            else error = "No se pudo guardar: permisos o marcas de documento insuficientes."
                        }
                    }) { Text(if (savedAvailable) "Reemplazar programa guardado" else "Guardar programa CUE") }
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { externalPreview = null }) { Text("Cancelar") } },
            confirmButton = { TextButton(enabled = !busy, modifier = Modifier.testTag("wave2_cue_external_confirm"),
                onClick = {
                    busy = true
                    val serial = requestSerial
                    scope.launch {
                        val checked = try {
                            withContext(Dispatchers.IO) { readExternalCuePreview(context, item.pickedUris, item.request) }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { null }
                        if (serial != requestSerial) return@launch
                        busy = false
                        externalPreview = null
                        if (!latestLocal || !item.request.anchor.matches(latestTrack) ||
                            !item.request.sameQueue(latestQueue) || !item.request.authorityCurrent() ||
                            checked == null || checked.verified != item.verified || checked.cueText != item.cueText ||
                            !manager.playCueProgram(checked.cueText, checked.files, 0)) {
                            error = "La selección, el acceso o la salida cambió. No se autorizó este CUE."
                        }
                    }
                }) { Text(if (busy) "Verificando…" else "Reproducir") } },
        )
    }

    savedPreview?.let { item ->
        AlertDialog(onDismissRequest = { if (!busy) savedPreview = null },
            title = { Text("Programa CUE guardado") },
            text = { Text("${item.program.segments.size} segmentos verificados. Se comprobarán otra vez los archivos y permisos antes de reproducir. No se recupera automáticamente una posición anterior.") },
            dismissButton = { TextButton(enabled = !busy, onClick = { savedPreview = null }) { Text("Cancelar") } },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                busy = true
                val serial = requestSerial
                scope.launch {
                    val checked = try { withContext(Dispatchers.IO) {
                        if (loadSavedCue(context) != item.definition) null else readSavedCuePreview(context, item.definition, item.request)
                    } } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                    if (serial != requestSerial) return@launch
                    busy = false; savedPreview = null
                    if (checked == null || checked.program != item.program || !latestLocal ||
                        !item.request.anchor.matches(latestTrack) || !item.request.sameQueue(latestQueue) ||
                        !item.request.authorityCurrent() || !manager.playCueProgram(item.definition.cueText, checked.files, 0)) {
                        error = "El programa guardado cambió o ya no está autorizado."
                    }
                }
            }) { Text("Reproducir") } })
    }

    error?.let { message ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("CUE no disponible") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("Entendido") } },
        )
    }

    preview?.let { item ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("Reproducir CUE") },
            text = {
                Text("${item.selection.trackCount} segmentos, " +
                    "${item.selection.files.size} archivo(s) físico(s) de esta biblioteca. " +
                    "Inicio: ${item.selection.firstTitle ?: "Pista 1"}. " +
                    "Se reemplazará la cola actual solo después de confirmar.")
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Cancelar") } },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("wave2_cue_import_confirm"),
                    onClick = {
                        preview = null
                        if (!latestLocal || !item.request.anchor.matches(latestTrack) ||
                            !item.request.sameQueue(latestQueue) ||
                            !manager.playCueProgram(item.cueText, item.verifiedFiles, 0)
                        ) error = "Cambió la cola, la biblioteca o la salida local; no se ha autorizado este CUE."
                    },
                ) { Text("Reproducir") }
            },
        )
    }
}

private data class TrackStamp(val id: String, val sourceId: String, val path: String, val duration: Long,
    val source: TrackSource) {
    companion object {
        fun of(track: Track): TrackStamp = TrackStamp(track.id, track.sourceId, track.filepath, track.duration, track.source)
    }
}

private data class OwnerStamp(
    val id: String,
    val sourceId: String,
    val path: String,
    val duration: Long,
    val track: Track,
) {
    fun matches(other: Track?): Boolean = Wave2CueImportPolicy.sameOwner(
        id, sourceId, path, duration,
        other?.id, other?.sourceId, other?.filepath, other?.duration,
    )
}

private data class PickerRequest(
    val anchor: OwnerStamp,
    val queueFingerprint: List<TrackStamp>,
    val candidateTracks: List<Track>,
    val authorityCurrent: () -> Boolean,
) {
    fun sameQueue(latest: List<Track>): Boolean =
        latest.take(Wave2CueOwnedQueuePolicy.MAX_QUEUE_ROWS + 1).map { TrackStamp.of(it) } == queueFingerprint
}

private data class CuePreview(
    val request: PickerRequest,
    val cueText: String,
    val selection: Wave2CueOwnedQueuePolicy.Selection,
    val verifiedFiles: Map<String, Track>,
)

/** Read ONLY the selected CUE and display names of the bounded existing queue.
 * Never read, open or discover a physical FILE token from CUE itself.
 */
private fun readCuePreview(context: Context, cueDocument: Uri, request: PickerRequest): CuePreview? {
    val cueName = displayName(context, cueDocument) ?: return null
    if (!cueName.endsWith(".cue", ignoreCase = true)) return null
    val cueText = readCueText(context, cueDocument) ?: return null
    val rows = request.candidateTracks.take(Wave2CueOwnedQueuePolicy.MAX_QUEUE_ROWS)
        .mapNotNull { track ->
            if (track.source != TrackSource.LOCAL ||
                !Wave2CueSessionReceipt.allowedLocalPath(track.filepath)) return@mapNotNull null
            val name = physicalDisplayName(context, track.filepath) ?: return@mapNotNull null
            Wave2CueOwnedQueuePolicy.Candidate(name, track.id, track.sourceId,
                track.filepath, track.duration, local = true) to track
        }
    val anchor = rows.firstOrNull { (_, track) -> request.anchor.matches(track) }?.first ?: return null
    val selection = Wave2CueOwnedQueuePolicy.preview(cueText, rows.map { it.first }, anchor) ?: return null
    val files = selection.files.mapValues { (_, candidate) ->
        rows.single { it.first == candidate }.second
    }
    return CuePreview(request, cueText, selection, files)
}

private fun physicalDisplayName(context: Context, path: String): String? = when {
    path.startsWith("content://") -> displayName(context, Uri.parse(path))
    path.startsWith("file:///") -> Uri.parse(path).path?.let { File(it).name }
    path.startsWith("/") -> File(path).name
    else -> null
}

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
        }

/** All provider queries and read probes are executed from the IO dispatcher. */
private fun readCueText(context: Context, cueDocument: Uri): String? {
    val input = context.contentResolver.openInputStream(cueDocument) ?: return null
    val bytes = input.use { stream ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        var emptyReads = 0
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            if (n == 0) {
                if (++emptyReads > 3) return null
                continue
            }
            emptyReads = 0
            if (output.size() + n > Wave2CueImportPolicy.MAX_CUE_BYTES) return null
            output.write(buffer, 0, n)
        }
        output.toByteArray()
    }
    return Wave2CueTextDecoder.decodeStrict(bytes)
}

private data class ExternalCuePreview(
    val request: PickerRequest,
    val pickedUris: List<Uri>,
    val cueText: String,
    val verified: Wave2CueImportPolicy.VerifiedExternal,
    val files: Map<String, Track>,
)

private fun documentIdentity(context: Context, uri: Uri): Wave2CueImportPolicy.DocumentIdentity? {
    if (uri.scheme != "content" || uri.authority.isNullOrBlank() ||
        uri.userInfo != null || uri.fragment != null || uri.query != null ||
        !DocumentsContract.isDocumentUri(context, uri)) return null
    return Wave2CueImportPolicy.DocumentIdentity(requireNotNull(uri.authority),
        DocumentsContract.getDocumentId(uri)).takeIf { it.valid() }
}

/** Only a pre-existing indexed tree URI or exact document URI is resolved. The
 * provider's document ID is used as an opaque identifier, never a relative path.
 * A picker URI is NOT used as the playback URI or persisted as a new grant. */
private suspend fun readExternalCuePreview(context: Context, uris: List<Uri>, request: PickerRequest): ExternalCuePreview? {
    if (uris.size !in 2..65 || !request.authorityCurrent()) return null
    val dao = PlayerDependencies.trackDao ?: return null
    val anchorUri = Uri.parse(request.anchor.path)
    val anchorIdentity = documentIdentity(context, anchorUri) ?: return null
    if (!DocumentsContract.isTreeUri(anchorUri) || request.anchor.sourceId.isBlank()) return null
    val indexedAnchor = dao.getTrackBySource(request.anchor.sourceId, request.anchor.id)?.toTrack()
    if (!request.anchor.matches(indexedAnchor) || indexedAnchor?.source != TrackSource.LOCAL) return null
    val picks = uris.map { uri ->
        currentCoroutineContext().ensureActive()
        val identity = documentIdentity(context, uri) ?: return null
        Wave2CueImportPolicy.ExternalPick(uri.toString(), identity, displayName(context, uri) ?: return null)
    }
    val (cue, audio) = Wave2CueImportPolicy.partitionPicks(picks) ?: return null
    val cueText = readCueText(context, Uri.parse(cue.uri)) ?: return null
    val rows = ArrayList<Pair<Wave2CueImportPolicy.IndexedDocument, Track>>()
    for (pick in audio) {
        currentCoroutineContext().ensureActive()
        if (!request.authorityCurrent() || pick.identity.authority != anchorIdentity.authority) return null
        val treePath = DocumentsContract.buildDocumentUriUsingTree(anchorUri, pick.identity.documentId)
        // The query is bounded to the exact paths and the current indexed library.
        val matches = dao.getCueTracksForPickedPaths(request.anchor.sourceId,
            listOf(pick.uri, treePath.toString()).distinct())
        val track = matches.singleOrNull()?.toTrack() ?: return null
        if (track.source != TrackSource.LOCAL || track.sourceId != request.anchor.sourceId) return null
        val path = Uri.parse(track.filepath)
        val identity = documentIdentity(context, path) ?: return null
        if (identity != pick.identity || !DocumentsContract.isTreeUri(path) ||
            DocumentsContract.getTreeDocumentId(path) != DocumentsContract.getTreeDocumentId(anchorUri)) return null
        // An indexed row is not a grant. Require the existing persisted root and
        // probe the canonical indexed URI, not the temporary picker URI.
        val rootGranted = context.contentResolver.persistedUriPermissions.any { grant ->
            grant.isReadPermission && grant.uri.authority == path.authority &&
                DocumentsContract.isTreeUri(grant.uri) &&
                DocumentsContract.getTreeDocumentId(grant.uri) == DocumentsContract.getTreeDocumentId(path)
        }
        if (!rootGranted || context.contentResolver.openAssetFileDescriptor(path, "r")?.use { true } != true) return null
        val name = displayName(context, path) ?: return null
        rows += Wave2CueImportPolicy.IndexedDocument(Wave2CueImportPolicy.AuthorizedDocument(
            name, track.id, track.sourceId, track.filepath, track.duration), identity) to track
    }
    val result = Wave2CueImportPolicy.resolvePickedExternal(cueText, picks, request.anchor.sourceId,
        rows.map { it.first }) { doc -> rows.any { it.first.doc == doc } } ?: return null
    if (!request.authorityCurrent()) return null
    val files = result.preview.documents.mapValues { (_, doc) -> rows.single { it.first.doc == doc }.second }
    return ExternalCuePreview(request, uris.toList(), cueText, result, files)
}

/** One explicit saved definition, not PlaybackStateStore nor a library index. */
private fun cuePreferences(context: Context) = context.getSharedPreferences("michi_saved_cue_program", Context.MODE_PRIVATE)
private fun saveCueDefinition(context: Context, value: Wave2SavedCueProgram.Definition): Boolean {
    val bytes = Wave2SavedCueProgram.encode(value) ?: return false
    return cuePreferences(context).edit().putString("program_v1", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)).commit()
}
private fun loadSavedCue(context: Context): Wave2SavedCueProgram.Definition? {
    val raw = cuePreferences(context).getString("program_v1", null) ?: return null
    if (raw.length > ((Wave2SavedCueProgram.MAX_BYTES + 2) / 3) * 4) return null
    return Wave2SavedCueProgram.decode(android.util.Base64.decode(raw, android.util.Base64.NO_WRAP))
}
private data class SavedCuePreview(val request: PickerRequest, val definition: Wave2SavedCueProgram.Definition,
    val program: Wave2CueImportPolicy.ExternalPreview, val files: Map<String, Track>)

private fun currentFileStamp(context: Context, doc: Wave2CueImportPolicy.AuthorizedDocument): Wave2SavedCueProgram.FileStamp? {
    val uri = Uri.parse(doc.contentUri)
    val identity = documentIdentity(context, uri) ?: return null
    if (!DocumentsContract.isTreeUri(uri)) return null
    val tree = DocumentsContract.getTreeDocumentId(uri)
    if (context.contentResolver.persistedUriPermissions.none { grant ->
            grant.isReadPermission && grant.uri.authority == uri.authority && DocumentsContract.isTreeUri(grant.uri) &&
                DocumentsContract.getTreeDocumentId(grant.uri) == tree
        }) return null
    val cols = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED)
    val stamp = context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
        if (!c.moveToFirst()) return null
        val name = c.getColumnIndex(cols[0]); val size = c.getColumnIndex(cols[1]); val modified = c.getColumnIndex(cols[2])
        if (name < 0 || size < 0 || modified < 0 || c.isNull(size) || c.isNull(modified) || c.getString(name) != doc.displayName) return null
        val n = c.getLong(size); val m = c.getLong(modified)
        if (n <= 0 || m <= 0 || c.moveToNext()) return null
        Wave2SavedCueProgram.FileStamp(doc, identity, tree, n, m)
    } ?: return null
    if (context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } != true) return null
    return stamp
}
private suspend fun readSavedCuePreview(context: Context, value: Wave2SavedCueProgram.Definition,
    request: PickerRequest): SavedCuePreview? {
    if (Wave2SavedCueProgram.validate(value) == null || !request.authorityCurrent()) return null
    val dao = PlayerDependencies.trackDao ?: return null
    val anchorUri = Uri.parse(request.anchor.path)
    val anchorIdentity = documentIdentity(context, anchorUri) ?: return null
    if (!DocumentsContract.isTreeUri(anchorUri)) return null
    val tree = DocumentsContract.getTreeDocumentId(anchorUri)
    val anchor = dao.getTrackBySource(request.anchor.sourceId, request.anchor.id)?.toTrack()
    if (!request.anchor.matches(anchor) || anchor?.source != TrackSource.LOCAL) return null
    val current = ArrayList<Wave2SavedCueProgram.FileStamp>()
    val files = LinkedHashMap<String, Track>()
    for (stored in value.files) {
        currentCoroutineContext().ensureActive()
        if (!request.authorityCurrent() || stored.document.sourceId != request.anchor.sourceId) return null
        val track = dao.getTrackBySource(stored.document.sourceId, stored.document.trackId)?.toTrack() ?: return null
        if (track.source != TrackSource.LOCAL || track.filepath != stored.document.contentUri ||
            track.duration != stored.document.durationMs || track.id != stored.document.trackId || track.sourceId != stored.document.sourceId) return null
        current += currentFileStamp(context, stored.document) ?: return null
        files[stored.document.displayName] = track
    }
    val program = Wave2SavedCueProgram.revalidate(value, current, request.anchor.sourceId, anchorIdentity.authority, tree) ?: return null
    if (!request.authorityCurrent()) return null
    return SavedCuePreview(request, value, program, files)
}
