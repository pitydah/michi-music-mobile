package org.michimusic.mobile.ui.screens

import org.michimusic.mobile.ui.components.rememberUI9RowGuard
import org.michimusic.mobile.ui.components.UI9BoundRowAction
import androidx.compose.foundation.BorderStroke
import org.michimusic.mobile.ui.components.AeroSurface
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TextSecondary
import kotlin.math.hypot

/**
 * K10: A diagram of CURATED relationships, not a geographical map or an inferred
 * genealogy. Both the source and destination are exact canonical genre keys.
 * No automatic edge discovery, network access, album-art lookup or audio path.
 */
internal const val ATLAS_GRAPH_PAGE_SIZE = 4

internal data class AtlasGraphWindow(
    val relations: List<AtlasVerifiedRelation>,
    val page: Int,
    val totalPages: Int,
)

/** The graph is bounded to the same 12 accepted edges used by the list view. */
internal fun atlasGraphWindow(
    relations: List<AtlasVerifiedRelation>,
    requestedPage: Int,
): AtlasGraphWindow {
    val capped = relations.take(12)
    if (capped.isEmpty()) return AtlasGraphWindow(emptyList(), 0, 0)
    val totalPages = (capped.size + ATLAS_GRAPH_PAGE_SIZE - 1) / ATLAS_GRAPH_PAGE_SIZE
    val page = requestedPage.coerceIn(0, totalPages - 1)
    return AtlasGraphWindow(
        relations = capped.drop(page * ATLAS_GRAPH_PAGE_SIZE).take(ATLAS_GRAPH_PAGE_SIZE),
        page = page,
        totalPages = totalPages,
    )
}

/** Same destination can appear under different documented relationship kinds. */
internal fun atlasRelationSelectionKey(edge: AtlasVerifiedRelation): String =
    "${edge.toGenreId}:${edge.kind.name}"

internal enum class AtlasGraphDirection { FROM_CENTRE, TO_CENTRE, NON_CAUSAL }

/** Directional arrowheads are reserved for the two explicitly curated influence types. */
internal fun atlasGraphDirection(kind: AtlasRelationKind): AtlasGraphDirection = when (kind) {
    AtlasRelationKind.INFLUENCES -> AtlasGraphDirection.FROM_CENTRE
    AtlasRelationKind.INFLUENCED_BY -> AtlasGraphDirection.TO_CENTRE
    else -> AtlasGraphDirection.NON_CAUSAL
}

/**
 * Visual layer for the existing map section. Text buttons remain focusable
 * Compose controls; the decorative Canvas contains NO interactive/semantic node.
 * On narrow widths or large system text, the same page is displayed linearly.
 */
@Composable
internal fun MichiAtlasRelationGraph(
    centreTitle: String,
    relations: List<AtlasVerifiedRelation>,
    selectedRelationId: String?,
    hasLocalTracks: (String) -> Boolean,
    onSelect: (String) -> Unit,
    onPageChange: () -> Unit,
    isCurrent: () -> Boolean = { true },
) {
    val signature = relations.joinToString("|") { "${it.toGenreId}:${it.kind.name}" }
    var pageIndex by rememberSaveable(signature) { mutableStateOf(0) }
    val renderedIndex = pageIndex
    val window = atlasGraphWindow(relations, renderedIndex)
    val generation = remember(relations, renderedIndex) { Any() }
    val liveGeneration by rememberUpdatedState(generation)
    var alive by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        alive = true
        onDispose { alive = false }
    }
    fun windowIsCurrent() = alive && liveGeneration === generation &&
        pageIndex == renderedIndex && isCurrent()
    val textScale = LocalConfiguration.current.fontScale
    val highContrast = LocalVisualPreferences.current.highContrast

    Column(
        modifier = Modifier.fillMaxWidth().testTag("michi_atlas_graph"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (!atlasUsesEditorialPair(maxWidth.value, textScale, 300f)) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .testTag("michi_atlas_graph_accessible_layout"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Conexiones en lista para esta anchura o tamaño de texto.",
                        style = MichiTypography.microLabel, color = TextSecondary)
                    window.relations.forEach { edge ->
                        AtlasGraphNode(
                            edge = edge,
                            selected = atlasRelationSelectionKey(edge) == selectedRelationId,
                            hasLocalTracks = hasLocalTracks(edge.toGenreId),
                            identity = generation, allowWrap = true,
                            onClick = { if (windowIsCurrent()) onSelect(atlasRelationSelectionKey(edge)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                val nodeWidth = (maxWidth * 0.42f).coerceAtMost(168.dp)
                val left = 8.dp
                val right = maxWidth - nodeWidth - 8.dp
                val nodeX = listOf(left, right, left, right)
                val nodeY = listOf(16.dp, 16.dp, 258.dp, 258.dp)

                AeroSurface(role = AeroSurfaceRole.Content,
                    modifier = Modifier.fillMaxWidth().height(354.dp)
                        .testTag("michi_atlas_graph_diagram"),
                    finish = AeroFinish.Plain,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        // Four fixed visual slots per page, never force-directed layout.
                        val centre = Offset(size.width * 0.5f, size.height * 0.5f)
                        // Use the actual fixed slot centres, not approximate percentages
                        // which diverge at tablet widths when nodeWidth is capped.
                        val points = nodeX.indices.map { index ->
                            Offset((nodeX[index] + nodeWidth / 2f).toPx(),
                                (nodeY[index] + 40.dp).toPx())
                        }
                        window.relations.forEachIndexed { index, edge ->
                            val target = points[index]
                            val direction = atlasGraphDirection(edge.kind)
                            val directed = direction != AtlasGraphDirection.NON_CAUSAL
                            val color = if (highContrast) PureWhite
                                else if (directed) PrimaryPinkContainer.copy(alpha = 0.84f)
                                else Color.White.copy(alpha = 0.42f)
                            drawLine(
                                color = color, start = centre, end = target,
                                strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round,
                                pathEffect = if (directed) null
                                    else PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 7.dp.toPx())),
                            )
                            if (directed) {
                                val start = if (direction == AtlasGraphDirection.FROM_CENTRE)
                                    centre else target
                                val end = if (direction == AtlasGraphDirection.FROM_CENTRE)
                                    target else centre
                                val dx = end.x - start.x
                                val dy = end.y - start.y
                                val length = hypot(dx, dy).coerceAtLeast(1f)
                                val ux = dx / length
                                val uy = dy / length
                                val tip = Offset(start.x + dx * 0.63f, start.y + dy * 0.63f)
                                val wing = 8.dp.toPx()
                                val half = 4.dp.toPx()
                                drawLine(color, tip,
                                    Offset(tip.x - ux * wing + uy * half,
                                        tip.y - uy * wing - ux * half),
                                    strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                                drawLine(color, tip,
                                    Offset(tip.x - ux * wing - uy * half,
                                        tip.y - uy * wing + ux * half),
                                    strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                            }
                        }
                    }
                    AeroSurface(role = AeroSurfaceRole.Raised, finish = AeroFinish.Anodized,
                        modifier = Modifier.align(Alignment.Center).width(142.dp).heightIn(min = 66.dp),
                        borderStroke = BorderStroke(1.5.dp, if (highContrast) PureWhite else PrimaryPinkContainer),
                        contentPadding = 8.dp, contentAlignment = Alignment.Center,
                    ) {
                        Text(centreTitle, style = MichiTypography.cardTitle,
                            color = PureWhite, textAlign = TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    window.relations.forEachIndexed { index, edge ->
                        AtlasGraphNode(
                            edge = edge,
                            selected = atlasRelationSelectionKey(edge) == selectedRelationId,
                            hasLocalTracks = hasLocalTracks(edge.toGenreId),
                            identity = generation,
                            onClick = { if (windowIsCurrent()) onSelect(atlasRelationSelectionKey(edge)) },
                            modifier = Modifier.offset(x = nodeX[index], y = nodeY[index])
                                .width(nodeWidth).height(80.dp),
                        )
                    }
                }
            }
        }
        if (window.totalPages > 1) {
            AtlasPager(summary = "${window.page + 1} de ${window.totalPages}", identity = generation,
                previousTag = "michi_atlas_graph_previous", nextTag = "michi_atlas_graph_next",
                canPrevious = window.page > 0, canNext = window.page + 1 < window.totalPages,
                onPrevious = { if (windowIsCurrent() && window.page > 0) { pageIndex = window.page - 1; onPageChange() } },
                onNext = { if (windowIsCurrent() && window.page + 1 < window.totalPages) { pageIndex = window.page + 1; onPageChange() } },
                modifier = Modifier.testTag("michi_atlas_graph_pager"))
        }
        Text("Flechas: influencia declarada por la fuente. Línea discontinua: " +
            "asociación o relación no causal. Pulsa un género para consultar su evidencia.",
            style = MichiTypography.microLabel, color = TextSecondary,
            modifier = Modifier.testTag("michi_atlas_graph_legend"))
    }
}

@Composable
private fun AtlasGraphNode(
    edge: AtlasVerifiedRelation,
    selected: Boolean,
    hasLocalTracks: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    identity: Any,
    allowWrap: Boolean = false,
) {
    val title = edge.targetDisplayName.ifBlank { edge.toGenreId }
    val highContrast = LocalVisualPreferences.current.highContrast
    val guard = rememberUI9RowGuard(listOf(identity, edge, selected))
    AeroSurface(role = AeroSurfaceRole.Raised, finish = AeroFinish.Satin,
        onClick = UI9BoundRowAction(guard, onClick), contentPadding = 6.dp, contentAlignment = Alignment.Center,
        borderStroke = if (selected) BorderStroke(1.5.dp,
            if (highContrast) PureWhite else PrimaryPinkContainer) else null,
        modifier = modifier.heightIn(min = MichiSpacing.minTouchTarget)
            .semantics {
                contentDescription = "$title, ${atlasRelationLabel(edge.kind)}. " +
                    (if (hasLocalTracks) "Con música local" else "Sin música local")
                stateDescription = if (selected) "Relación seleccionada" else "Ver fundamento"
                this.selected = selected
            }
            .testTag("michi_atlas_relation_${edge.toGenreId}"),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (selected) "✓ $title" else title, style = MichiTypography.microLabel,
                color = PureWhite, textAlign = TextAlign.Center,
                maxLines = if (allowWrap) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            Text(if (hasLocalTracks) "● En biblioteca" else "○ Sin pistas",
                style = MichiTypography.microLabel,
                color = if (hasLocalTracks && !highContrast) PrimaryPinkContainer else TextSecondary,
                maxLines = if (allowWrap) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
