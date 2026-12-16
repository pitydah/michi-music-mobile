package org.michimusic.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.mobile.artist.ArtistMembershipOccurrence
import org.michimusic.mobile.artist.ArtistVariantHint
import org.michimusic.mobile.artist.ArtistVariantReason
import org.michimusic.mobile.artist.ArtistVariantReviewChoice
import org.michimusic.mobile.artist.ArtistVariantSearchCredit
import org.michimusic.mobile.artist.ArtistVariantReviewEvidence
import org.michimusic.mobile.artist.ArtistVariantSeparationStore
import org.michimusic.mobile.artist.displayLabel
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceContainer
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.mobile.ui.theme.TertiaryCyan

/** D06: compact entry into a joint local comparison. No provider or identity write on open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArtistVariantNotice(
    hints: List<ArtistVariantHint>,
    onReviewIdentity: (ArtistVariantReviewChoice) -> Unit,
    modifier: Modifier = Modifier,
    rows: List<ArtistMembershipOccurrence> = emptyList(),
    albumLabels: Map<String, String> = emptyMap(),
    rootSource: String = "",
    rootEpoch: Long = -1,
    scopeKey: String = "",
    contextCurrent: () -> Boolean = { false },
    onOpenContextual: ((ArtistVariantReviewChoice) -> Boolean)? = null,
    contextualEntryAvailable: (ArtistVariantReviewChoice) -> Boolean = { true },
    reviewGeneration: Any = Unit,
    localAlbumsForReview: List<org.michimusic.data.repository.LocalMediaRepository.LocalAlbum> = emptyList(),
    openRequestId: Int = 0,
    onOpenRequestConsumed: () -> Unit = {},
    confirmationContext: ArtistVariantConfirmationContext? = null,
) {
    if (hints.isEmpty()) return
    val context = LocalContext.current
    val store = remember(context) { ArtistVariantSeparationStore(context) }
    val scope = rememberCoroutineScope()
    val currentCheck by rememberUpdatedState(contextCurrent)
    val currentHints by rememberUpdatedState(hints)
    val currentRows by rememberUpdatedState(rows)
    val currentAlbums by rememberUpdatedState(localAlbumsForReview)
    val currentRoot by rememberUpdatedState(Triple(rootSource, rootEpoch, scopeKey))
    var receipts by remember(store) { mutableStateOf<Set<String>>(emptySet()) }
    var ready by remember(store) { mutableStateOf(false) }
    var busy by remember(store) { mutableStateOf(false) }
    var error by remember(store) { mutableStateOf<String?>(null) }
    LaunchedEffect(store) {
        try {
            receipts = withContext(Dispatchers.IO) { store.read() }
            ready = true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = "No se pudieron leer las revisiones guardadas." }
    }
    var opened by remember(rootSource, rootEpoch, scopeKey) { mutableStateOf(false) }
    var selectedHint by remember(hints, rows, rootSource, rootEpoch, scopeKey, reviewGeneration) { mutableStateOf<ArtistVariantHint?>(null) }
    LaunchedEffect(openRequestId) {
        if (openRequestId > 0) {
            onOpenRequestConsumed()
            if (currentCheck() && currentHints.isNotEmpty()) {
                selectedHint = null
                opened = true
            }
        }
    }
    val receiptByHint = remember(hints, rows, rootSource, rootEpoch, scopeKey) {
        val index = rows.groupBy { it.libraryId to it.literalCredit.trim() }
        hints.associateWith { hint ->
            val members = hint.credits.flatMap { index[hint.libraryId to it].orEmpty() }
            ArtistVariantReviewEvidence.separationReceipt(rootSource, rootEpoch, scopeKey, hint, members)
        }
    }
    val pendingCount = hints.count { receiptByHint[it]?.let { receipt -> receipt !in receipts } ?: true }
    Row(modifier.fillMaxWidth().testTag("artist_variant_notice"),
        horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { opened = true }, modifier = Modifier.heightIn(min = 48.dp)
            .testTag("artist_variant_open")) {
            Text(if (pendingCount > 0) "Revisar identidades ($pendingCount)" else "Identidades revisadas",
                color = TertiaryCyan, fontFamily = InterFontFamily, fontSize = 12.sp)
        }
    }
    if (!opened) return
    ModalBottomSheet(onDismissRequest = { if (!busy) { opened = false; selectedHint = null } }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp).testTag("artist_variant_comparison"),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (selectedHint == null) "Identidades y variantes" else "Comparar artistas",
                color = PureWhite, fontFamily = InterFontFamily, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            val hint = selectedHint
            if (hint == null) {
                Text("Las coincidencias de nombre no confirman una identidad.", color = TextSecondary, fontSize = 14.sp)
                hints.forEachIndexed { index, item ->
                    val reviewed = receiptByHint[item]?.let { it in receipts } == true
                    TextButton(onClick = { selectedHint = item }, modifier = Modifier.fillMaxWidth()
                        .heightIn(min = 72.dp).testTag("artist_variant_review_$index")) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(item.displayLabel(), color = TertiaryCyan, fontSize = 16.sp)
                            Text(if (reviewed) "Separación guardada" else variantExplanation(item.reason),
                                color = TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                Text(hint.displayLabel(), color = PureWhite, fontSize = 24.sp,
                    fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold)
                Text(variantExplanation(hint.reason), color = TextSecondary, fontSize = 14.sp)
                val comparison = remember(hint, rows) { ArtistVariantReviewEvidence.compare(hint, rows) }
                // Stacked cards remain readable at 320 dp and increased font scale.
                comparison.forEachIndexed { index, item ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SurfaceContainer)
                        .padding(16.dp).testTag("artist_variant_evidence_$index"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(item.credit, color = PureWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text("${item.albumIds.size} álbumes · ${item.trackCount} canciones", color = TextSecondary, fontSize = 14.sp)
                        Text("${item.verifiedCount} de ${item.trackCount} pistas con identidad verificada",
                            color = TextSecondary, fontSize = 12.sp)
                        item.albumIds.take(6).forEach { id ->
                            Text(albumLabels[id] ?: "Álbum de la biblioteca", color = PureWhite, fontSize = 14.sp)
                        }
                        if (item.albumIds.size > 6) Text("+${item.albumIds.size - 6} álbumes", color = TextSecondary, fontSize = 12.sp)
                        if (item.mbids.size > 1) Text("Identidades incompatibles; requiere revisión exacta.", color = TextSecondary, fontSize = 12.sp)
                        val choice = hint.reviewChoices.singleOrNull { it.credit == item.credit && !it.conflictingEvidence }
                        if (choice != null && item.albumIds.isNotEmpty()) {
                            TextButton(onClick = {
                                if (!currentCheck() && onOpenContextual != null) { error = "La biblioteca cambió. Vuelve a revisar."; return@TextButton }
                                if (onOpenContextual != null) {
                                    if (!contextualEntryAvailable(choice) || !onOpenContextual(choice)) {
                                        error = "No se pudo abrir la pertenencia exacta. Vuelve a revisar."
                                        return@TextButton
                                    }
                                } else onReviewIdentity(choice)
                                opened = false; selectedHint = null
                            }, enabled = !busy && (if (onOpenContextual != null) contextualEntryAvailable(choice) else choice.libraryId != null),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_variant_choice_$index")) {
                                Text("Abrir ficha y verificar", color = TertiaryCyan)
                            }
                        }
                    }
                }
                if (hint.credits.size == 1) {
                    Text("Las pertenencias contradictorias se mantienen separadas. Revisa las identidades exactas por álbum y pista.",
                        color = TextSecondary, fontSize = 14.sp)
                    hint.reviewChoices.forEachIndexed { index, choice ->
                        Text("${choice.albumIds.size} álbumes · ${choice.memberCount} pertenencias · " +
                            if (choice.verifiedMbid == null) "Pendiente" else "Grupo verificado",
                            color = TextSecondary, fontSize = 12.sp)
                        if (onOpenContextual != null && choice.verifiedMbid != null && contextualEntryAvailable(choice)) {
                            TextButton(onClick = {
                                if (!currentCheck() || !contextualEntryAvailable(choice) || !onOpenContextual(choice)) {
                                    error = "La pertenencia exacta cambió. Vuelve a revisar."
                                    return@TextButton
                                }
                                opened = false; selectedHint = null
                            }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)
                                .testTag("artist_homonym_partition_$index")) {
                                Text("Abrir grupo exacto (solo lectura)", color = TertiaryCyan)
                            }
                        }
                    }
                }
                if (hint.credits.size > 1) {
                    val searchInput = remember(comparison, albumLabels) {
                        comparison.map { item -> ArtistVariantSearchCredit(item.credit,
                            item.albumIds.mapNotNull(albumLabels::get).distinct()) }
                    }
                    val proofRows = remember(hint, rows) {
                        rows.filter { it.libraryId == hint.libraryId && it.literalCredit.trim() in hint.credits }
                    }
                    val trackReview: (suspend (String, Set<String>) -> org.michimusic.mobile.artist.ArtistVariantTrackReport)? =
                        if (proofRows.size in 1..24 && localAlbumsForReview.isNotEmpty() &&
                            proofRows.map { it.literalCredit.trim() }.toSet() == hint.credits.toSet()) {
                            { candidate, offered ->
                                fun valid() = currentCheck() && hint in currentHints && rows == currentRows &&
                                    localAlbumsForReview == currentAlbums
                                val inputs = org.michimusic.mobile.library.readArtistVariantLocalEvidence(
                                    proofRows, localAlbumsForReview,
                                    org.michimusic.mobile.artist.LocalArtistTagProbe(context), { valid() })
                                org.michimusic.mobile.artist.ArtistVariantTrackCorroboration(
                                    org.michimusic.mobile.artist.ArtistEnrichmentService.repository).review(
                                    candidate, offered, inputs.associate { it.occurrence to it.literalCredit },
                                    inputs, consent = true, current = { valid() })
                            }
                        } else null
                    ArtistVariantDiscoveryPanel(
                        input = searchInput,
                        generation = listOf(rootSource, rootEpoch, scopeKey, reviewGeneration, hint, rows, localAlbumsForReview),
                        contextCurrent = { currentCheck() && hint in currentHints && rows == currentRows && localAlbumsForReview == currentAlbums },
                        enabled = !busy,
                        trackReview = trackReview,
                        confirmationContent = { proof, proofAt ->
                            confirmationContext?.let { target ->
                                ArtistVariantConfirmationAction(target, hint, proof, proofAt, proofRows,
                                    current = { currentCheck() && hint in currentHints && rows == currentRows && localAlbumsForReview == currentAlbums },
                                    onBusy = { busy = it })
                            }
                        },
                    )
                }
                val receipt = receiptByHint[hint]
                if (receipt != null) {
                    val separated = receipt in receipts
                    TextButton(onClick = {
                        if (!ready || busy || !currentCheck() || hint !in currentHints) return@TextButton
                        val (source, epoch, key) = currentRoot
                        if (ArtistVariantReviewEvidence.separationReceipt(source, epoch, key, hint, currentRows) != receipt) return@TextButton
                        busy = true; error = null
                        scope.launch {
                            try { receipts = withContext(Dispatchers.IO) { store.set(receipt, !separated) } }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { error = "No se pudo guardar la revisión." }
                            finally { busy = false }
                        }
                    }, enabled = ready && !busy, modifier = Modifier.heightIn(min = 48.dp)
                        .testTag("artist_variant_separate")) {
                        Text(if (separated) "Volver a revisar" else "Mantener separados", color = TertiaryCyan)
                    }
                    Text("Esta decisión no modifica etiquetas ni identidades. Si cambian las evidencias, se volverá a revisar.",
                        color = TextSecondary, fontSize = 12.sp)
                }
                TextButton(onClick = { selectedHint = null }, enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Volver a las coincidencias") }
            }
            error?.let { Text(it, color = TextSecondary, fontSize = 14.sp) }
            TextButton(onClick = { opened = false; selectedHint = null }, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_variant_dismiss")) { Text("Cerrar") }
        }
    }
}

internal fun variantExplanation(reason: ArtistVariantReason): String = when (reason) {
    ArtistVariantReason.IDENTITY_UNVERIFIED -> "Todavía no hay identidad verificada."
    ArtistVariantReason.MIXED_EVIDENCE -> "Falta corroborar parte de las pertenencias."
    ArtistVariantReason.IDENTITY_CONFLICT -> "Se han observado identidades incompatibles."
}
