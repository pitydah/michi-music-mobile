package org.michimusic.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import org.michimusic.mobile.artist.ArtistEnrichmentService
import org.michimusic.mobile.artist.ArtistVariantDiscographyStatus
import org.michimusic.mobile.artist.ArtistVariantDiscovery
import org.michimusic.mobile.artist.ArtistVariantDiscoveryProgress
import org.michimusic.mobile.artist.ArtistVariantDiscoveryResult
import org.michimusic.mobile.artist.ArtistVariantSearchCredit
import org.michimusic.mobile.artist.ArtistVariantTrackReport
import org.michimusic.mobile.artist.ArtistVariantTrackStatus
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceContainer
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.TertiaryCyan

/** A05: opt-in external comparison. Closing, changing the hint or changing generation cancels I/O. */
@Composable
internal fun ArtistVariantDiscoveryPanel(
    input: List<ArtistVariantSearchCredit>,
    generation: Any,
    contextCurrent: () -> Boolean,
    enabled: Boolean,
    discovery: ArtistVariantDiscovery? = null,
    trackReview: (suspend (String, Set<String>) -> ArtistVariantTrackReport)? = null,
    confirmationContent: (@Composable (ArtistVariantTrackReport, Long) -> Unit)? = null,
) {
    val engine = remember(discovery) { discovery ?: ArtistVariantDiscovery(ArtistEnrichmentService.repository, ArtistEnrichmentService.repository) }
    val current by rememberUpdatedState(contextCurrent)
    var requested by remember(input, generation) { mutableStateOf(false) }
    var result by remember(input, generation) { mutableStateOf<ArtistVariantDiscoveryResult?>(null) }
    var progress by remember(input, generation) { mutableStateOf<ArtistVariantDiscoveryProgress?>(null) }
    var error by remember(input, generation) { mutableStateOf<String?>(null) }
    val latestTrackReview by rememberUpdatedState(trackReview)
    var proofRequest by remember(input, generation) { mutableStateOf<String?>(null) }
    var proofReport by remember(input, generation) { mutableStateOf<ArtistVariantTrackReport?>(null) }
    var proofAt by remember(input, generation) { mutableStateOf(-1L) }
    var proofError by remember(input, generation) { mutableStateOf<String?>(null) }
    val canSearch = ArtistVariantDiscovery.accepts(input)
    LaunchedEffect(input, generation, proofRequest) {
        val selected = proofRequest ?: return@LaunchedEffect
        val review = latestTrackReview ?: return@LaunchedEffect
        val offered = result?.candidates?.map { it.candidate.mbid }?.toSet().orEmpty()
        proofReport = null; proofError = null
        try {
            val report = review(selected, offered)
            if (current() && proofRequest == selected) {
                proofAt = android.os.SystemClock.elapsedRealtime(); proofReport = report
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { proofError = "No se pudo comprobar el conjunto exacto de pistas." }
        finally { if (proofRequest == selected) proofRequest = null }
    }
    LaunchedEffect(input, generation, requested, engine) {
        if (!requested) return@LaunchedEffect
        result = null; error = null; progress = null; proofReport = null; proofError = null
        try {
            result = engine.search(input, { current() }) { progress = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "No se pudo completar la comparación. Puedes volver a intentarlo."
        } finally {
            requested = false
        }
    }
    val links = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().testTag("artist_variant_external_comparison"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Coincidencias externas", color = PureWhite, fontFamily = InterFontFamily,
            fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text("Se enviarán los nombres de los créditos a MusicBrainz. Los títulos de tus álbumes se comparan solo en el teléfono. No se guardará ninguna identidad.",
            color = TextSecondary, fontSize = 14.sp)
        if (!canSearch) Text("Este grupo supera los límites de comparación o tiene datos incompletos. Revisa las fichas individualmente.",
            color = TextSecondary, fontSize = 14.sp)
        if (requested) {
            CircularProgressIndicator(color = TertiaryCyan)
            Text(progress?.let { "Consultas iniciadas: ${it.requestsStarted} (máximo ${it.requestLimit})" } ?: "Preparando consulta…",
                color = TextSecondary, fontSize = 14.sp)
            TextButton(onClick = { requested = false }, modifier = Modifier.heightIn(min = 48.dp)
                .testTag("artist_variant_external_cancel")) { Text("Cancelar", color = TertiaryCyan) }
        } else {
            TextButton(onClick = { if (current()) requested = true }, enabled = canSearch && enabled && proofRequest == null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("artist_variant_external_search")) {
                Text(if (result == null) "Buscar coincidencias en MusicBrainz" else "Volver a consultar", color = TertiaryCyan)
            }
        }
        error?.let { Text(it, color = TextSecondary, fontSize = 14.sp) }
        if (!requested && current()) result?.let { report ->
            if (report.failedCredits.isNotEmpty()) Text("No se pudo consultar: ${report.failedCredits.joinToString(" · ")}. No equivale a ausencia de coincidencias.",
                color = TextSecondary, fontSize = 14.sp)
            if (report.candidates.isEmpty() && report.failedCredits.isEmpty()) Text("No se encontraron candidatos en esta consulta.", color = TextSecondary, fontSize = 14.sp)
            if (report.totalCandidates > report.candidates.size) Text("Se compararon ${report.candidates.size} de ${report.totalCandidates} candidatos; consulta acotada.",
                color = TextSecondary, fontSize = 12.sp)
            report.candidates.forEachIndexed { index, item ->
                Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp))
                    .padding(16.dp).testTag("artist_variant_external_candidate_$index"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.candidate.name, color = PureWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    listOf(item.candidate.disambiguation, item.candidate.type, item.candidate.area).filter { it.isNotBlank() }
                        .takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), color = TextSecondary, fontSize = 14.sp) }
                    Text("Encontrado para: ${item.foundFor.joinToString(" · ")}", color = TextSecondary, fontSize = 12.sp)
                    item.matches.forEach { (credit, matches) ->
                        Text("$credit · ${matches.size} títulos coincidentes", color = PureWhite, fontSize = 14.sp)
                        matches.take(4).forEach { match ->
                            Text("${match.localTitle}${match.releaseGroup.year?.let { " · $it" }.orEmpty()}", color = TextSecondary, fontSize = 12.sp)
                        }
                        if (matches.size > 4) Text("+${matches.size - 4} títulos", color = TextSecondary, fontSize = 12.sp)
                    }
                    Text(when (item.discographyStatus) {
                        ArtistVariantDiscographyStatus.COMPLETE -> "Consulta de álbumes terminada"
                        ArtistVariantDiscographyStatus.LIMITED -> "Discografía parcial: se consultaron hasta 2 páginas"
                        ArtistVariantDiscographyStatus.FAILED -> "Discografía incompleta por error de consulta"
                    }, color = TextSecondary, fontSize = 12.sp)
                    if (trackReview != null) {
                        Text("Comprobar hasta 24 pistas mediante sus etiquetas locales y los identificadores de grabación y edición en MusicBrainz. No se guardarán identidades.",
                            color = TextSecondary, fontSize = 12.sp)
                        TextButton(onClick = { if (current()) proofRequest = item.candidate.mbid },
                            enabled = enabled && proofRequest == null,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .testTag("artist_variant_track_verify_$index")) {
                            Text("Corroborar pistas de este candidato", color = TertiaryCyan)
                        }
                    }
                    TextButton(onClick = { if (current()) links.openUri("https://musicbrainz.org/artist/${item.candidate.mbid}") },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Ver fuente MusicBrainz", color = TertiaryCyan) }
                }
            }
            if (proofRequest != null) {
                CircularProgressIndicator(color = TertiaryCyan)
                Text("Comprobando créditos de grabaciones y ediciones…", color = TextSecondary, fontSize = 14.sp)
                TextButton(onClick = { proofRequest = null }, modifier = Modifier.heightIn(min = 48.dp)
                    .testTag("artist_variant_track_cancel")) { Text("Cancelar comprobación", color = TertiaryCyan) }
            }
            proofError?.let { Text(it, color = TextSecondary, fontSize = 14.sp) }
            proofReport?.let { proof ->
                Column(Modifier.fillMaxWidth().background(SurfaceContainer, RoundedCornerShape(16.dp))
                    .padding(16.dp).testTag("artist_variant_track_report"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Evidencia por canción", color = PureWhite, fontFamily = InterFontFamily, fontSize = 20.sp)
                    val confirmed = proof.rows.count { it.status == ArtistVariantTrackStatus.CORROBORATED_FOR_REVIEW }
                    Text("$confirmed de ${proof.rows.size} pistas corroboradas para revisión", color = PureWhite, fontSize = 16.sp)
                    proof.rows.groupBy { it.credit }.forEach { (credit, rows) ->
                        Text(credit, color = PureWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        rows.groupingBy { it.status }.eachCount().forEach { (status, count) ->
                            Text("$count · " + when(status) {
                                ArtistVariantTrackStatus.CORROBORATED_FOR_REVIEW -> "Corroboradas para revisar"
                                ArtistVariantTrackStatus.MISSING_TAGS -> "Faltan identificadores locales"
                                ArtistVariantTrackStatus.CONFLICT -> "Crédito o identidad contradictorios"
                                ArtistVariantTrackStatus.PROVIDER_BLOCKED -> "Evidencia externa insuficiente"
                                ArtistVariantTrackStatus.FAILED -> "Error de consulta"
                            }, color = TextSecondary, fontSize = 14.sp)
                        }
                    }
                    Text("La evidencia no modifica tu biblioteca. Requiere una confirmación explícita.", color = TextSecondary, fontSize = 14.sp)
                    confirmationContent?.invoke(proof, proofAt)
                }
            }
            Text("Los títulos coincidentes orientan la revisión; no demuestran quién interpreta cada pista. Confirma la identidad en las fichas correspondientes.", color = TextSecondary, fontSize = 14.sp)
        }
    }
}
