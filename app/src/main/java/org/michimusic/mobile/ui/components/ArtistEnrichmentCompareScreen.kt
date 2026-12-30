package org.michimusic.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.michimusic.mobile.R
import org.michimusic.mobile.artist.ArtistEnrichmentCandidateSummary
import org.michimusic.mobile.ui.theme.AeroGraphite
import org.michimusic.mobile.ui.theme.AeroGraphiteRaised
import org.michimusic.mobile.ui.theme.AeroHairline
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextSecondary

internal data class ArtistCompareCreditItem(
    val credit: String,
    val albumCount: Int,
    val trackCount: Int,
    val verifiedTrackCount: Int,
    val albumIds: List<String> = emptyList(),
    val albumTitles: List<String>,
    val libraryLabel: String? = null,
    val localImagePath: String? = null,
)

/**
 * R5.1.5 E4 §3.2 E & UI10–UI14 / UI15.c:
 * Full-screen Scaffold comparator replacing the cramped ModalBottomSheet.
 * - Independent circular avatar buttons open each exact local artist ficha with zero side effects.
 * - Shared title block explicitly states "El título por sí solo no confirma la identidad".
 * - Explicit consent & confirmation before searching or merging.
 * - Single Back action in top bar; single primary CTA in fixed bottom bar.
 */
@Composable
internal fun ArtistEnrichmentCompareScreen(
    titleQuestion: String = "¿Es el mismo artista?",
    subtitle: String = "Compara los dos nombres de tu biblioteca.",
    credits: List<ArtistCompareCreditItem>,
    sharedAlbumTitles: List<String>,
    candidates: List<ArtistEnrichmentCandidateSummary>,
    canConfirmLocalOnly: Boolean,
    privacyLineEs: String = "Se comparten los nombres. Los títulos se comparan en este dispositivo.",
    busy: Boolean = false,
    errorEs: String? = null,
    onBack: () -> Unit,
    onOpenCreditFicha: (ArtistCompareCreditItem) -> Unit,
    onOpenCreditAlbums: (ArtistCompareCreditItem) -> Unit,
    onSearchCandidates: () -> Unit,
    onConfirmCandidate: (ArtistEnrichmentCandidateSummary, preferredName: String) -> Unit,
    onConfirmLocalOnly: (preferredName: String) -> Unit,
    onKeepSeparate: () -> Unit,
    onKeepSeparatePair: ((leftCredit: String, rightCredit: String) -> Unit)? = null,
    onDefer: () -> Unit,
    onDismissSuggestion: () -> Unit,
    onInspectCandidate: ((ArtistEnrichmentCandidateSummary) -> Unit)? = null,
) {
    var selectedCandidate by remember(candidates) { mutableStateOf<ArtistEnrichmentCandidateSummary?>(null) }
    var preferredName by remember(credits) { mutableStateOf(credits.firstOrNull()?.credit.orEmpty()) }
    var showAlbumsDialog by remember { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var showMergeConfirm by remember { mutableStateOf<Boolean?>(null) } // true=localOnly, false=externalCandidate
    var showSeparatePairPicker by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { if (!busy) onBack() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(SurfaceObsidian)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("ae_compare_screen"),
            containerColor = SurfaceObsidian,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { if (!busy) onBack() },
                        modifier = Modifier.size(48.dp).testTag("ae_compare_back"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = PureWhite)
                    }
                    Text(
                        "Comparar artistas",
                        color = PureWhite,
                        fontFamily = InterFontFamily,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).semantics { heading() },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(
                        onClick = { showHelpDialog = true },
                        modifier = Modifier.size(48.dp).testTag("ae_compare_help"),
                    ) {
                        Icon(Icons.Outlined.Info, contentDescription = "Cómo funciona la comparación", tint = PureWhite)
                    }
                }
            },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceObsidian)
                        .border(0.75.dp, AeroHairline)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        selectedCandidate != null -> {
                            Button(
                                onClick = { showMergeConfirm = false },
                                enabled = !busy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = PrimaryPinkContainer,
                                    contentColor = SurfaceObsidian,
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("ae_compare_confirm_external"),
                            ) {
                                Text("Revisar unificación", fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            }
                        }
                        canConfirmLocalOnly && credits.size >= 2 && candidates.isNotEmpty() -> {
                            Button(
                                onClick = { showMergeConfirm = true },
                                enabled = !busy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = PrimaryPinkContainer,
                                    contentColor = SurfaceObsidian,
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("ae_compare_confirm_local"),
                            ) {
                                Text("Revisar agrupación local", fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            }
                        }
                        else -> {
                            Button(
                                onClick = onSearchCandidates,
                                enabled = !busy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = PrimaryPinkContainer,
                                    contentColor = SurfaceObsidian,
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("ae_compare_search"),
                            ) {
                                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.size(8.dp))
                                Text("Buscar coincidencia", fontFamily = InterFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            }
                            if (canConfirmLocalOnly && credits.size >= 2) {
                                TextButton(
                                    onClick = { showMergeConfirm = true },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ae_compare_confirm_local"),
                                ) {
                                    Text("Revisar agrupación local (sin internet)", color = TertiaryCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                if (credits.size > 2 && onKeepSeparatePair != null) {
                                    showSeparatePairPicker = true
                                } else {
                                    onKeepSeparate()
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("ae_compare_keep_separate"),
                        ) {
                            Text("Mantener separados", color = TertiaryCyan, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                        TextButton(
                            onClick = onDefer,
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("ae_compare_defer"),
                        ) {
                            Text("Revisar después", color = PureWhite, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = "header") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            titleQuestion,
                            color = PureWhite,
                            fontFamily = InterFontFamily,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(subtitle, color = TextSecondary, fontFamily = InterFontFamily, fontSize = 14.sp)
                    }
                }

                item(key = "credits_panel") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(AeroGraphite)
                            .border(1.dp, AeroHairline, RoundedCornerShape(20.dp)),
                    ) {
                        credits.forEachIndexed { idx, item ->
                            val albumLabel = pluralStringResource(R.plurals.ae_album_count, item.albumCount, item.albumCount)
                            val songLabel = pluralStringResource(R.plurals.ae_song_count, item.trackCount, item.trackCount)
                            val verifiedLabel = if (item.trackCount == 1 && item.verifiedTrackCount == 0) {
                                "1 pista sin verificar"
                            } else {
                                "${item.verifiedTrackCount} de ${item.trackCount} pistas verificadas"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                                    .testTag("ae_compare_credit_row_$idx"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                // Independent circular avatar button (UI15.c): ONLY opens this exact artist ficha.
                                ArtistEnrichmentAvatarButton(
                                    displayName = item.credit,
                                    accessibilityLabel = "Abrir ficha de ${item.credit}, $albumLabel",
                                    onOpenArtist = { onOpenCreditFicha(item) },
                                    visualSize = 48.dp,
                                    localImagePath = item.localImagePath,
                                    testTag = "ae_compare_avatar_$idx",
                                )
                                // Sibling clickable area opens this credit's albums only when navigable albums exist (D03).
                                val hasAlbums = item.albumIds.isNotEmpty() || item.albumTitles.isNotEmpty()
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .let { base -> if (hasAlbums) base.clickable(onClick = { onOpenCreditAlbums(item) }) else base }
                                        .padding(vertical = 2.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        item.credit,
                                        color = PureWhite,
                                        fontFamily = InterFontFamily,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val metaLine = listOfNotNull(item.libraryLabel?.takeIf { it.isNotBlank() }, "$albumLabel · $songLabel")
                                        .joinToString(" · ")
                                    Text(metaLine, color = TextSecondary, fontSize = 13.sp)
                                    Text(verifiedLabel, color = TextSecondary, fontSize = 12.sp)
                                }
                            }
                            if (idx < credits.lastIndex) {
                                HorizontalDivider(color = AeroHairline, modifier = Modifier.padding(horizontal = 14.dp))
                            }
                        }
                    }
                }

                if (sharedAlbumTitles.isNotEmpty()) {
                    item(key = "shared_title") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(AeroGraphiteRaised)
                                .border(1.dp, AeroHairline, RoundedCornerShape(20.dp)),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(SurfaceObsidian),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Album, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(28.dp))
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Título en común", color = PrimaryPinkContainer, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        sharedAlbumTitles.joinToString(" · "),
                                        color = PureWhite,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "El título por sí solo no confirma la identidad.",
                                        color = TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                            HorizontalDivider(color = AeroHairline)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { showAlbumsDialog = true }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Ver álbumes y canciones", color = TertiaryCyan, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TertiaryCyan)
                            }
                        }
                    }
                }

                if (candidates.isNotEmpty()) {
                    item(key = "candidates_header") {
                        Text(
                            "Coincidencias encontradas",
                            color = PureWhite,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    items(candidates, key = { "cand:${it.mbid}" }) { cand ->
                        val selected = selectedCandidate?.mbid == cand.mbid
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (selected) AeroGraphiteRaised else AeroGraphite)
                                .border(1.dp, if (selected) TertiaryCyan else AeroHairline, RoundedCornerShape(16.dp))
                                .selectable(selected = selected, role = Role.RadioButton, onClick = { selectedCandidate = cand })
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("ae_compare_candidate_${cand.mbid}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(cand.name, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                val meta = listOf(cand.type, cand.area, cand.disambiguation).filter { it.isNotBlank() }.joinToString(" · ")
                                if (meta.isNotBlank()) Text(meta, color = TextSecondary, fontSize = 12.sp)
                            }
                            if (onInspectCandidate != null) {
                                TextButton(
                                    onClick = { onInspectCandidate(cand) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("ae_compare_inspect_${cand.mbid}"),
                                ) {
                                    Text("Ver fuente", color = TertiaryCyan, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                item(key = "privacy") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Outlined.Shield, contentDescription = null, tint = TertiaryCyan, modifier = Modifier.size(20.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Consulta en MusicBrainz", color = PureWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(privacyLineEs, color = TextSecondary, fontSize = 12.sp)
                            }
                        }
                        TextButton(
                            onClick = onDismissSuggestion,
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("ae_compare_dismiss_suggestion"),
                        ) {
                            Text("Descartar esta sugerencia", color = TertiaryCyan, fontSize = 13.sp)
                        }
                    }
                }

                errorEs?.let { err ->
                    item(key = "error") {
                        Text(err, color = PrimaryPinkContainer, fontSize = 13.sp)
                    }
                }
            }
        }
    }

    if (showAlbumsDialog) {
        AlertDialog(
            onDismissRequest = { showAlbumsDialog = false },
            containerColor = AeroGraphite,
            title = { Text("Álbumes y créditos", color = PureWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    credits.forEach { item ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(item.credit, color = TertiaryCyan, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            item.albumTitles.take(12).forEach { alb ->
                                Text("• $alb", color = PureWhite, fontSize = 13.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAlbumsDialog = false }) { Text("Cerrar", color = TertiaryCyan) }
            },
        )
    }

    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            containerColor = AeroGraphite,
            title = { Text("Comparar identidades", color = PureWhite) },
            text = {
                Text(
                    "Los nombres y títulos similares nunca unen artistas automáticamente. Puedes consultar evidencia pública, mantenerlos separados o aplazar la decisión sin modificar tus archivos originales.",
                    color = TextSecondary,
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) { Text("Entendido", color = TertiaryCyan) }
            },
        )
    }

    val pendingConfirmLocal = showMergeConfirm
    if (pendingConfirmLocal != null) {
        val namesList = credits.map { it.credit }.distinct()
        AlertDialog(
            onDismissRequest = { showMergeConfirm = null },
            containerColor = AeroGraphite,
            title = { Text(if (pendingConfirmLocal) "Unificar en Michi" else "Confirmar unificación", color = PureWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (pendingConfirmLocal) {
                            "Agruparemos ${namesList.joinToString(" y ")} como $preferredName solo en este dispositivo. Tus archivos y etiquetas se conservan."
                        } else {
                            "Agruparemos ${namesList.joinToString(" y ")} como $preferredName vinculándolos al candidato seleccionado. Tus archivos y etiquetas se conservan."
                        },
                        color = TextSecondary,
                        fontSize = 13.sp,
                    )
                    if (namesList.size > 1) {
                        namesList.forEach { option ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(
                                        selected = preferredName == option,
                                        role = Role.RadioButton,
                                        onClick = { preferredName = option },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = preferredName == option, onClick = null)
                                Text(option, color = PureWhite, fontSize = 14.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showMergeConfirm = null
                        if (pendingConfirmLocal) {
                            onConfirmLocalOnly(preferredName)
                        } else {
                            selectedCandidate?.let { onConfirmCandidate(it, preferredName) }
                        }
                    },
                ) {
                    Text(if (pendingConfirmLocal) "Unificar en Michi" else "Confirmar", color = PrimaryPinkContainer, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showMergeConfirm = null }) { Text("Cancelar", color = TextSecondary) }
            },
        )
    }

    if (showSeparatePairPicker) {
        val pairs = remember(credits) {
            val distinct = credits.map { it.credit }.distinct()
            buildList {
                for (i in distinct.indices) {
                    for (j in i + 1 until distinct.size) {
                        add(distinct[i] to distinct[j])
                    }
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showSeparatePairPicker = false },
            containerColor = AeroGraphite,
            modifier = Modifier.testTag("ae_compare_separate_pair_dialog"),
            title = { Text("Elegir qué par separar", color = PureWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Este grupo tiene ${credits.size} nombres. Elige exactamente qué par quieres mantener separado.",
                        color = TextSecondary,
                        fontSize = 13.sp,
                    )
                    pairs.forEach { (left, right) ->
                        TextButton(
                            onClick = {
                                showSeparatePairPicker = false
                                onKeepSeparatePair?.invoke(left, right)
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text("$left ↔ $right", color = TertiaryCyan, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSeparatePairPicker = false }) { Text("Cancelar", color = TextSecondary) }
            },
        )
    }
}
