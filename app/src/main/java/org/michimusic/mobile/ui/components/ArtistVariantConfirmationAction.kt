package org.michimusic.mobile.ui.components

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.artist.*
import org.michimusic.mobile.library.captureVariantConfirmationLease
import org.michimusic.mobile.library.readArtistVariantLocalEvidence
import org.michimusic.mobile.library.readVariantConfirmationAlbums
import org.michimusic.mobile.library.verifyVariantIdentityReadback
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.TertiaryCyan

internal class ArtistVariantConfirmationContext(val database: MichiDatabase, val repository: MusicLibraryRepository,
    val sourceAlbums: List<LocalAlbum>, val libraryNames: Map<String, String>, val planning: () -> ArtistBatchPlanning,
    val selectionStore: ArtistEnrichmentSelectionStore)

/** A05: the provider report is not consent. The action displays the exact destination
 * before accepting an identity-only operation. No automatic profile/artwork fetch. */
@Composable
internal fun ArtistVariantConfirmationAction(context: ArtistVariantConfirmationContext,
    hint: ArtistVariantHint, proof: ArtistVariantTrackReport, proofAt: Long,
    rows: List<ArtistMembershipOccurrence>, current: () -> Boolean, onBusy: (Boolean) -> Unit) {
    val prepared by produceState<Pair<Boolean, ArtistVariantConfirmationPlan?>>(false to null, proof, proofAt, hint, rows) {
        value = false to null
        val proposal = try { withContext(Dispatchers.Default) {
            if (hint.reviewChoices.any { it.conflictingEvidence }) null
            else prepareArtistVariantConfirmation(proof, hint.credits, hint.libraryId, context.planning(),
                rows.mapNotNull { it.verifiedMbid }.toSet())
        } } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        value = true to proposal
    }
    if (!prepared.first) {
        Text("Comprobando destinos de confirmación…", color = TextSecondary, fontSize = 14.sp)
        return
    }
    val plan = prepared.second
    if (plan == null) {
        if (proof.fullyCorroboratedForReview) Text("No hay una propuesta conjunta segura para estas pertenencias. Confirma los destinos exactos en sus fichas.", color = TextSecondary, fontSize = 14.sp)
        return
    }
    val androidContext = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val liveCurrent by rememberUpdatedState(current)
    val liveContext by rememberUpdatedState(context)
    val liveBusy by rememberUpdatedState(onBusy)
    var consent by remember(plan, proofAt) { mutableStateOf(false) }
    var result by remember(plan, proofAt) { mutableStateOf<String?>(null) }
    var running by remember(plan, proofAt) { mutableStateOf<Job?>(null) }
    DisposableEffect(lifecycle, plan) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) running?.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose {
            if (running != null) { running?.cancel(); liveBusy(false) }
            lifecycle.removeObserver(observer)
        }
    }
    val certified = ArtistVariantConfirmationRelease.certified
    Column(Modifier.fillMaxWidth().testTag("artist_variant_confirmation"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Propuesta de identidad compartida", color = PureWhite, fontSize = 20.sp)
        Text("${plan.credits.joinToString(" · ")} · ${context.libraryNames[plan.libraryId] ?: "Biblioteca seleccionada"}", color = PureWhite, fontSize = 14.sp)
        Text("${plan.albumIds.size} álbumes · ${plan.claims.size} pistas corroboradas", color = TextSecondary, fontSize = 14.sp)
        Text("MBID: ${plan.candidateMbid}", color = TextSecondary, fontSize = 12.sp)
        Text("Solo se asociarán los álbumes sin identidad; las asociaciones y fotografías existentes se conservarán. No se modificarán etiquetas ni se descargarán recursos.", color = TextSecondary, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = consent, enabled = certified && running == null && result == null,
                onCheckedChange = { consent = it }, modifier = Modifier.testTag("artist_variant_identity_consent"))
            Text("Confirmo esta identidad para estos álbumes y esta biblioteca", color = PureWhite, fontSize = 14.sp)
        }
        TextButton(onClick = {
            if (!certified || running != null || !liveCurrent() || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@TextButton
            val captured = liveContext
            val store = captured.selectionStore as? ArtistVariantIdentityCommitStore ?: return@TextButton
            val grant = ArtistVariantConfirmationConsent.explicit(plan, proofAt, SystemClock.elapsedRealtime(), consent) ?: run {
                result = "La evidencia caducó. Vuelve a corroborar las pistas."; consent = false; return@TextButton
            }
            if (!artistAuditAdmission.tryLock()) { result = "Otra sesión está terminando."; return@TextButton }
            consent = false; liveBusy(true)
            val foreground = { liveCurrent() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    result = withContext(Dispatchers.IO) {
                        var selected: List<LocalAlbum>? = null
                        val status = runArtistVariantConfirmation(plan, grant, SystemClock::elapsedRealtime, foreground,
                            capture = {
                                selected = readVariantConfirmationAlbums(plan, captured.sourceAlbums, captured.repository)
                                selected?.let { captureVariantConfirmationLease(plan, captured.database, it, foreground) }
                            }, reread = {
                                val albums = requireNotNull(selected)
                                readArtistVariantLocalEvidence(rows, albums, LocalArtistTagProbe(androidContext), { foreground() })
                            }, store = store, readback = { verifyVariantIdentityReadback(plan, captured.selectionStore) })
                        when (status) {
                            ArtistVariantConfirmationResult.BLOCKED -> "No se autorizó el guardado. Vuelve a comprobar el contexto."
                            ArtistVariantConfirmationResult.RECHECK -> "No se pudo confirmar la relectura. Comprueba las fichas antes de repetir."
                            ArtistVariantConfirmationResult.CONFIRMED -> "Identidad guardada y comprobada."
                        }
                    }
                } catch (cancelled: CancellationException) {
                    result = "Confirmación interrumpida. Comprueba las fichas antes de repetir."; throw cancelled
                } catch (_: Exception) { result = "No se pudo comprobar el resultado. Revisa las fichas." }
                finally { running = null; liveBusy(false) }
            }
            running = job
            job.invokeOnCompletion { artistAuditAdmission.unlock() }
            job.start()
        }, enabled = certified && consent && running == null && result == null && current(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("artist_variant_identity_commit")) {
            Text("Confirmar identidad de estos álbumes", color = TertiaryCyan)
        }
        if (!certified) Text("Confirmación conjunta pendiente de certificación transaccional. Puedes revisar las fichas individuales.", color = TextSecondary, fontSize = 14.sp)
        if (running != null) TextButton(onClick = { running?.cancel() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancelar confirmación", color = TertiaryCyan) }
        result?.let { Text(it, color = TextSecondary, fontSize = 14.sp) }
    }
}
