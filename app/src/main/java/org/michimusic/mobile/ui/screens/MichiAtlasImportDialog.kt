package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ProvideTextStyle
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.components.AeroSurface
import org.michimusic.mobile.ui.components.AeroActionKind
import org.michimusic.mobile.ui.components.AeroActionButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.CheckboxDefaults
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Mutex

// A blocked external document provider must not allow unbounded parallel reads
// on repeated open/close. This gate spans dialog instances, not audio or library.
private val atlasImportUiGate = Mutex()

private sealed interface AtlasImportUiState {
    class Idle : AtlasImportUiState
    data object Picking : AtlasImportUiState
    data object Reading : AtlasImportUiState
    data class Review(val bytes: ByteArray, val authorization: AtlasEvidenceImportReview) : AtlasImportUiState {
        val preview get() = authorization.preview
        val epoch get() = authorization.epoch
    }
    data object Committing : AtlasImportUiState
    data class Outcome(val message: String) : AtlasImportUiState
}

/** Host supplies the immutable verifier (no defaults), and owns the key of this
 * composition: changing scope, origin or verifier disposes the pending review.
 * Nothing is saveable: a recreated screen must select and consent again. */
@Composable
internal fun MichiAtlasImportDialog(verifier: AtlasEvidenceImportVerifier, onClose: () -> Unit) {
    key(verifier) { MichiAtlasImportDialogSession(verifier, onClose) }
}

@Composable
private fun MichiAtlasImportDialogSession(verifier: AtlasEvidenceImportVerifier, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val importer = remember(context, verifier) { MichiAtlasEvidenceImporter(context, verifier) }
    val scope = rememberCoroutineScope()
    val epoch by MichiAtlasEvidenceStore.changes.collectAsStateWithLifecycle()
    var state by remember { mutableStateOf<AtlasImportUiState>(AtlasImportUiState.Idle()) }
    var consent by remember { mutableStateOf(false) }
    // A close is terminal for this dialog composition, even if its parent has
    // not yet removed the window. Retained semantics callbacks cannot reopen it.
    var alive by remember { mutableStateOf(true) }
    val closeCurrent by rememberUpdatedState(onClose)
    DisposableEffect(Unit) { onDispose { alive = false } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (!alive || state != AtlasImportUiState.Picking) return@rememberLauncherForActivityResult
        if (uri == null) {
            state = AtlasImportUiState.Idle()
        } else if (uri.scheme != "content") {
            state = AtlasImportUiState.Outcome("Documento no admitido.")
        } else {
            state = AtlasImportUiState.Reading
            consent = false
            scope.launch {
                if (!alive || state != AtlasImportUiState.Reading) return@launch
                if (!atlasImportUiGate.tryLock()) {
                    state = AtlasImportUiState.Outcome("Hay otra operación Atlas en curso. Vuelve a seleccionar después.")
                    return@launch
                }
                try {
                    val bytes = atlasReadImportPackage {
                        context.contentResolver.openInputStream(uri) ?: throw IOException("No stream")
                    }
                    val review = importer.preview(bytes)
                    coroutineContext.ensureActive()
                    if (!alive || state != AtlasImportUiState.Reading) return@launch
                    state = if (review != null && atlasImportReviewMatches(review,
                            MichiAtlasEvidenceStore.changes.value, verifier.policyVersion, verifier.policyDigest)) {
                        AtlasImportUiState.Review(bytes, review)
                    } else AtlasImportUiState.Outcome("Paquete no admitido o corpus cambiado. Selecciona un paquete vigente.")
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (alive && state == AtlasImportUiState.Reading)
                        state = AtlasImportUiState.Outcome("No se pudo leer o validar el documento.")
                } finally { atlasImportUiGate.unlock() }
            }
        }
    }
    val current = state
    val busy = current == AtlasImportUiState.Reading || current == AtlasImportUiState.Picking ||
        current == AtlasImportUiState.Committing
    val review = current as? AtlasImportUiState.Review
    val reviewCurrent = alive && review != null && atlasImportReviewMatches(review.authorization,
        epoch, verifier.policyVersion, verifier.policyDigest)
    val rows = remember(review) {
        review?.preview?.let { p ->
            p.added.map { "Alta" to it } + p.updated.map { "Cambio" to it } + p.removed.map { "Retirada" to it }
        }.orEmpty()
    }
    var page by remember(review) { mutableStateOf(0) }
    val pageSize = 12
    val pages = maxOf(1, (rows.size + pageSize - 1) / pageSize)
    fun dismiss() {
        if (alive && state != AtlasImportUiState.Committing) {
            alive = false
            state = AtlasImportUiState.Idle()
            consent = false
            closeCurrent()
        }
    }
    val highContrast = LocalVisualPreferences.current.highContrast
    val compactActions = LocalConfiguration.current.fontScale >= 1.3f
    Dialog(onDismissRequest = { dismiss() }) {
        AeroSurface(role = AeroSurfaceRole.Floating, finish = AeroFinish.Satin,
            modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        val shortWindow = maxHeight < 360.dp || (compactActions && maxHeight < 480.dp)
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp)
            .then(if (shortWindow) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Actualizar conocimiento Atlas", style = MichiTypography.cardTitle,
                color = PureWhite, modifier = Modifier.semantics { heading() })
            HorizontalDivider(color = PureWhite.copy(alpha = if (highContrast) 0.8f else 0.15f))
            ProvideTextStyle(MichiTypography.metadata) {
            Column(Modifier.fillMaxWidth().then(if (shortWindow) Modifier
                else Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Actualización del corpus histórico compartido por Atlas. No modifica música, etiquetas ni listas.")
                when (current) {
                    is AtlasImportUiState.Idle -> Text("Selecciona un paquete MAIP firmado por una autoridad editorial confiable.")
                    AtlasImportUiState.Picking -> Text("Seleccionando documento…")
                    AtlasImportUiState.Reading -> Text("Leyendo y verificando paquete…")
                    AtlasImportUiState.Committing -> Text("Publicando revisión confirmada…")
                    is AtlasImportUiState.Outcome -> Text(current.message, Modifier.testTag("michi_atlas_import_outcome"))
                    is AtlasImportUiState.Review -> {
                        val p = current.preview
                        Text("Firmante: ${p.signerId}")
                        Text("Revisión ${p.baseRevision} → ${p.nextRevision}")
                        Text("SHA-256: ${p.packageDigest}")
                        Text("Taxonomía MARG: ${p.registryDigest}")
                        Text("Expediente editorial: ${p.dossierDigest}")
                        Text("El paquete sustituye el corpus ampliable. Las fichas iniciales se conservan.")
                        if (p.legacyBase) Text("La revisión anterior contiene datos incompatibles con las reglas actuales. Se usará solo como base de recuperación, no como conocimiento autorizado.")
                        Text("Altas: ${p.added.size} · Cambios: ${p.updated.size} · Retiradas: ${p.removed.size}")
                        rows.drop(page * pageSize).take(pageSize).forEach { (kind, id) ->
                            Text("$kind: $id", Modifier.padding(bottom = 4.dp))
                        }
                        if (pages > 1) {
                            val renderedPage = page
                            AtlasPager(summary = "Página ${page + 1} de $pages", identity = listOf(current, renderedPage),
                                previousTag = "michi_atlas_import_previous", nextTag = "michi_atlas_import_next",
                                canPrevious = page > 0, canNext = page + 1 < pages, directAction = true,
                                onPrevious = { if (alive && state === current && page == renderedPage && page > 0) page-- },
                                onNext = { if (alive && state === current && page == renderedPage && page + 1 < pages) page++ })
                        }
                        if (!reviewCurrent) Text("La revisión cambió. Esta vista previa ya no permite importar.")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = consent && reviewCurrent, enabled = reviewCurrent,
                                colors = CheckboxDefaults.colors(
                                    checkedColor = if (highContrast) PureWhite else PrimaryPinkContainer,
                                    checkmarkColor = SurfaceObsidian,
                                    uncheckedColor = PureWhite,
                                ),
                                onCheckedChange = { checked ->
                                    // A queued callback from an old review must
                                    // never supply consent for a replacement.
                                    val active = state as? AtlasImportUiState.Review
                                    if (alive && active != null && active === current && atlasImportReviewMatches(active.authorization,
                                            MichiAtlasEvidenceStore.changes.value,
                                            verifier.policyVersion, verifier.policyDigest)) consent = checked
                                },
                                modifier = Modifier.testTag("michi_atlas_import_consent"))
                            Text("Acepto las altas, cambios y retiradas indicadas.")
                        }
                    }
                }
            }
            }
            HorizontalDivider(color = PureWhite.copy(alpha = if (highContrast) 0.8f else 0.15f))
            if (review != null && reviewCurrent) {
                AeroActionButton(label = if (compactActions) "Importar" else "Importar revisión",
                    accessibilityLabel = "Importar revisión", kind = AeroActionKind.Primary,
                    enabled = consent, modifier = Modifier.fillMaxWidth(), testTag = "michi_atlas_import_confirm", directAction = true,
                    gestureIdentity = review, onClick = {
                    // Read current state, not the state captured by an obsolete click.
                    val accepted = state as? AtlasImportUiState.Review
                    if (alive && accepted != null && accepted === review && consent && atlasImportReviewMatches(
                            accepted.authorization, MichiAtlasEvidenceStore.changes.value,
                            verifier.policyVersion, verifier.policyDigest)) {
                        state = AtlasImportUiState.Committing
                        consent = false
                        scope.launch {
                            if (!alive || state != AtlasImportUiState.Committing) return@launch
                            if (!atlasImportUiGate.tryLock()) {
                                state = AtlasImportUiState.Outcome("Otra operación está en curso. Selecciona de nuevo.")
                                return@launch
                            }
                            try {
                                val result = importer.commit(accepted.bytes, accepted.authorization)
                                if (alive) state = AtlasImportUiState.Outcome(when (result) {
                                    is AtlasEvidenceChange.Committed -> if (result.derivedCopiesPurged)
                                        "Revisión ${result.revision} importada." else
                                        "Revisión ${result.revision} importada; limpieza de copias derivadas pendiente."
                                    AtlasEvidenceChange.Conflict -> "El corpus cambió. Selecciona un paquete vigente."
                                    AtlasEvidenceChange.Rejected -> "Confirmación o paquete rechazado."
                                    AtlasEvidenceChange.Unavailable -> "Resultado no confirmado. El almacén debe recuperar o verificar la revisión antes de otro intento."
                                })
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) {
                                if (alive) state = AtlasImportUiState.Outcome("Resultado no confirmado. Verifica la revisión antes de repetir.")
                            } finally { atlasImportUiGate.unlock() }
                        }
                    }
                })
            } else if (alive && !busy) {
                AeroActionButton(label = if (compactActions) "Elegir paquete" else "Seleccionar paquete",
                    accessibilityLabel = "Seleccionar paquete", kind = AeroActionKind.Secondary,
                    modifier = Modifier.fillMaxWidth(), testTag = "michi_atlas_import_select", directAction = true, gestureIdentity = current, onClick = {
                    if (alive && state === current && (state is AtlasImportUiState.Idle || state is AtlasImportUiState.Outcome ||
                        (state as? AtlasImportUiState.Review)?.let {
                            !atlasImportReviewMatches(it.authorization, MichiAtlasEvidenceStore.changes.value,
                                verifier.policyVersion, verifier.policyDigest)
                        } == true)) {
                        consent = false
                        state = AtlasImportUiState.Picking
                        try { picker.launch(arrayOf("*/*")) }
                        catch (_: Exception) { state = AtlasImportUiState.Outcome("Selector de documentos no disponible.") }
                    }
                })
            }
            AeroActionButton(label = if (current is AtlasImportUiState.Outcome) "Cerrar" else "Cancelar",
                enabled = alive && current != AtlasImportUiState.Committing, kind = AeroActionKind.Quiet,
                modifier = Modifier.fillMaxWidth(), testTag = "michi_atlas_import_close", directAction = true, gestureIdentity = current,
                onClick = { dismiss() })
        }
        }
        }
    }
}
