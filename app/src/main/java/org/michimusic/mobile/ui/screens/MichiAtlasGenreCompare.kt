package org.michimusic.mobile.ui.screens

import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.components.AeroActionKind
import org.michimusic.mobile.ui.components.AeroActionButton
import org.michimusic.mobile.ui.components.AeroSurface
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.AeroFinish
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TextSecondary

/**
 * K12 — two documented genre pages, one already-approved directed relation.
 * Comparison never infers a shared parent, new edge, musical genealogy, album,
 * artist identity or provenance. It remains read-only and independent of Kitty AI.
 */
internal data class AtlasComparisonSide(
    val page: AtlasEditorialPage,
    val local: AtlasGenreSnapshot?,
)

internal data class AtlasDocumentedComparison(
    val left: AtlasComparisonSide,
    val right: AtlasComparisonSide,
    val relation: AtlasVerifiedRelation,
)

/**
 * Only allows an edge that still belongs to the canonical published source.
 * Duplicate IDs in the active library deliberately yield NO local projection;
 * the historical articles remain browsable but cannot claim other owners' data.
 */
internal fun atlasDocumentedComparison(
    currentGenreId: String,
    chosenRelation: AtlasVerifiedRelation,
    scopedGenres: List<LibraryGenre>,
    leftEvidence: AtlasKnowledgeEvidence? = null,
    rightEvidence: AtlasKnowledgeEvidence? = null,
    checkpoint: () -> Unit = {},
): AtlasDocumentedComparison? {
    return atlasDocumentedComparison(currentGenreId, chosenRelation,
        AtlasScopedGenreIndex.build(scopedGenres, checkpoint), leftEvidence, rightEvidence, checkpoint)
}

internal fun atlasDocumentedComparison(
    currentGenreId: String,
    chosenRelation: AtlasVerifiedRelation,
    index: AtlasScopedGenreIndex,
    leftEvidence: AtlasKnowledgeEvidence? = null,
    rightEvidence: AtlasKnowledgeEvidence? = null,
    checkpoint: () -> Unit = {},
): AtlasDocumentedComparison? {
    checkpoint()
    if (currentGenreId != chosenRelation.fromGenreId) return null
    val present = index.presentIds
    val left = atlasEvidencePage(currentGenreId,
        index[currentGenreId]?.title ?: currentGenreId,
        leftEvidence?.takeIf { currentGenreId in present }) ?: return null
    val right = atlasEvidencePage(chosenRelation.toGenreId,
        index[chosenRelation.toGenreId]?.title ?: chosenRelation.toGenreId,
        rightEvidence?.takeIf { chosenRelation.toGenreId in present }) ?: return null
    val accepted = atlasAcceptedRelations(currentGenreId, left.relations)
    // Return the admitted edge itself, never a caller-owned mutable source list
    // that merely compared equal at admission time.
    val admittedRelation = accepted.singleOrNull { it == chosenRelation } ?: return null
    if (!atlasSourceIsSafe(left.overviewSource) || !atlasSourceIsSafe(right.overviewSource)) {
        return null
    }
    return AtlasDocumentedComparison(
        left = AtlasComparisonSide(left,
            index[left.genreId]?.let { atlasGenreSnapshot(it, checkpoint) }),
        right = AtlasComparisonSide(right,
            index[right.genreId]?.let { atlasGenreSnapshot(it, checkpoint) }),
        relation = admittedRelation,
    )
}

/**
 * Scope-aware coverage: excludes the unclassified group and duplicate canonical
 * IDs. Does not calculate coverage of the world/music taxonomies or source QA.
 */
internal data class AtlasScopedEditorialCoverage(
    val unambiguousGenreCount: Int,
    val withEditorialPage: Int,
    val duplicateCanonicalIds: Int,
)

internal fun atlasScopedEditorialCoverage(
    scopedGenres: List<LibraryGenre>,
): AtlasScopedEditorialCoverage {
    return atlasScopedEditorialCoverage(AtlasScopedGenreIndex.build(scopedGenres))
}

internal fun atlasScopedEditorialCoverage(index: AtlasScopedGenreIndex): AtlasScopedEditorialCoverage =
    AtlasScopedEditorialCoverage(index.uniqueCount, index.seedCount(), index.duplicateCanonicalIds)

/** Two equal reading columns only when the content width and type scale allow it. */
@Composable
internal fun MichiAtlasGenreComparePanel(
    comparison: AtlasDocumentedComparison,
    onDismiss: () -> Unit,
    onOpenSource: (AtlasSource) -> Unit,
) {
    AeroSurface(role = AeroSurfaceRole.Content, finish = AeroFinish.Plain,
        modifier = Modifier.fillMaxWidth().testTag("michi_atlas_comparison"),
        contentPadding = 12.dp) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Comparación documentada", style = MichiTypography.cardTitle,
            color = PureWhite)
        Text("Solo se comparan las fichas disponibles. Una asociación no " +
            "demuestra descendencia ni influencia causal.",
            style = MichiTypography.metadata, color = TextSecondary)
        AtlasEditorialPair(minWidth = 600.dp, spacing = 16.dp,
            first = { AtlasComparisonSideCard(comparison.left, "Género actual", onOpenSource) },
            second = { AtlasComparisonSideCard(comparison.right, "Género relacionado", onOpenSource) })
        HorizontalDivider(color = TextSecondary.copy(alpha =
            if (LocalVisualPreferences.current.highContrast) 0.8f else 0.24f))
        Text("Vínculo: ${atlasRelationLabel(comparison.relation.kind)}",
            style = MichiTypography.microLabel, color = if (LocalVisualPreferences.current.highContrast) PureWhite else PrimaryPinkContainer)
        Text(comparison.relation.explanation,
            style = MichiTypography.metadata, color = TextSecondary)
        comparison.relation.sources.filter(::atlasSourceIsSafe).take(3).forEachIndexed { index, source ->
            AtlasTextAction(label = "Fuente de la conexión: ${source.title}", external = true,
                identity = listOf(comparison.relation, source),
                modifier = Modifier.testTag("michi_atlas_comparison_relation_source_$index"),
                onClick = { onOpenSource(source) })
        }
        AeroActionButton(label = "Cerrar comparación", onClick = onDismiss,
            kind = AeroActionKind.Quiet, modifier = Modifier.fillMaxWidth(),
            gestureIdentity = comparison.relation, testTag = "michi_atlas_comparison_close")
    }
    }
}

@Composable
private fun AtlasComparisonSideCard(
    side: AtlasComparisonSide,
    role: String,
    onOpenSource: (AtlasSource) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(role, style = MichiTypography.microLabel,
            color = if (LocalVisualPreferences.current.highContrast) PureWhite else PrimaryPinkContainer)
        Text(side.page.displayName, style = MichiTypography.cardTitle,
            color = PureWhite, modifier = Modifier.semantics { heading() })
        Text(side.page.overview, style = MichiTypography.metadata,
            color = TextSecondary)
        Text("Contenido editorial: ${side.page.milestones.size} hitos · " +
            "${side.page.scenes.size} escenas redactadas",
            style = MichiTypography.microLabel, color = TextSecondary)
        if (side.local == null) {
            Text("Sin atribución local inequívoca en esta biblioteca.",
                style = MichiTypography.microLabel, color = TextSecondary)
        } else {
            Text("En tu biblioteca: ${side.local.songCount} canciones · " +
                "${side.local.albumCount} álbumes",
                style = MichiTypography.microLabel, color = PureWhite)
        }
        if (atlasSourceIsSafe(side.page.overviewSource)) {
            AtlasTextAction(label = "Fuente de la ficha: ${side.page.overviewSource.title}", external = true,
                identity = listOf(side.page.genreId, side.page.overviewSource),
                onClick = { onOpenSource(side.page.overviewSource) })
        }
    }
}
