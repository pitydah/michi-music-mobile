package org.michimusic.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.michimusic.core.models.LibraryScope
import org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.artist.ArtistBatchNavigationCard
import org.michimusic.mobile.artist.ArtistCenterDestination
import org.michimusic.mobile.artist.ArtistEnrichmentBatchCoordinator
import org.michimusic.mobile.artist.ArtistEnrichmentSelectionStore
import org.michimusic.mobile.artist.ArtistEnrichmentSessionStatus
import org.michimusic.mobile.artist.ArtistIdentityProjectionMap
import org.michimusic.mobile.artist.ArtistPresentationPlan
import org.michimusic.mobile.artist.artistBatchResultEntryKey
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.resolveArtistCenterEntryKey
import org.michimusic.mobile.library.ArtistContextEpoch
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.library.ArtistScopedCollection
import org.michimusic.mobile.library.planArtistContextDestinations
import org.michimusic.mobile.library.verifyArtistResearchDestination
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceContainer
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextSecondary

/**
 * Extracted cohesive host for the Library Artists bulk enrichment entry row and
 * [ArtistBatchCenterHost]. Keeping this out of `AlbumsScreen` prevents ART register-limit
 * `VerifyError` rejections on `AlbumsScreenKt.AlbumsScreen`.
 */
@Composable
internal fun ArtistLibraryBulkEnrichmentHost(
    openRequestId: Int,
    onOpenRequestConsumed: () -> Unit,
    scoped: ArtistScopedCollection,
    scopedAlbumsNotEmpty: Boolean,
    multiMemberships: ArtistIdentityMemberships,
    presentationEpoch: ArtistContextEpoch,
    presentation: ArtistPresentationPlan,
    activeScope: LibraryScope,
    contextCurrent: () -> Boolean,
    selectionStore: ArtistEnrichmentSelectionStore,
    artworkStore: ArtistArtworkStore,
    libraryNames: Map<String, String>,
    sourceAlbums: List<LocalAlbum>,
    musicDatabase: MichiDatabase,
    musicRepository: MusicLibraryRepository,
    openExactArtist: (credit: String, entryKey: String?) -> Boolean,
    onNavigateToAlbum: (String) -> Unit,
    unifiedGroups: List<ArtistIdentityGroupRecord> = emptyList(),
    unifiedAliases: List<ArtistIdentityAliasRecord> = emptyList(),
    unifiedAlbumBindings: List<ArtistIdentityAlbumBindingRecord> = emptyList(),
) {
    val context = LocalContext.current
    val variantAlbumLabels = remember(scoped.albums) {
        scoped.albums.groupBy { it.album.id }.mapNotNull { (id, groups) ->
            groups.singleOrNull()?.let { id to it.album.title }
        }.toMap()
    }
    var artistEntryIntent by remember(presentationEpoch, presentation.variantHints) {
        mutableStateOf<ArtistBatchCenterEntryIntent>(ArtistBatchCenterEntryIntent.None)
    }
    var nextIntentSeq by remember { mutableIntStateOf(0) }
    val aeCoord = remember(context) { ArtistEnrichmentBatchCoordinator.from(context) }
    val aeSnap by aeCoord.state.collectAsStateWithLifecycle()
    val aeStatusSubtitle = when {
        aeSnap.isBusy -> "Análisis en curso…"
        aeSnap.status == ArtistEnrichmentSessionStatus.PAUSED_QUOTA -> "En espera de cuota del proveedor"
        aeSnap.progress.decisionCount > 0 -> {
            val n = aeSnap.progress.decisionCount
            if (n == 1) "1 decisión pendiente por revisar" else "$n decisiones pendientes por revisar"
        }
        aeSnap.status == ArtistEnrichmentSessionStatus.COMPLETED -> "Revisión terminada · ver resultados"
        else -> "Biografías, retratos e identidades"
    }
    val scopeKey = (activeScope as? LibraryScope.One)?.let { "one:${it.libraryId}" } ?: "all"
    val navigationCards = remember(
        presentation.entries,
        scoped.identityLibraryId,
        unifiedGroups,
        unifiedAliases,
        unifiedAlbumBindings,
    ) {
        val raw = presentation.entries.map {
            ArtistBatchNavigationCard(
                it.presentationKey ?: it.credit,
                it.credit,
                it.mergedCredits,
                it.albumIds,
                it.trackCount,
                it.libraryId,
                it.identityPartitioned,
            )
        }
        if (unifiedGroups.isEmpty() ||
            (unifiedAliases.isEmpty() && unifiedAlbumBindings.isEmpty()) ||
            scoped.identityLibraryId.isNullOrBlank()
        ) {
            raw
        } else {
            val unifiedProj = ArtistIdentityProjectionMap.from(
                groups = unifiedGroups,
                aliases = unifiedAliases,
                ownerLibraryId = scoped.identityLibraryId,
                albumBindings = unifiedAlbumBindings,
            )
            val result = mutableListOf<ArtistBatchNavigationCard>()
            val buckets = linkedMapOf<String, MutableList<Pair<ArtistBatchNavigationCard, String?>>>()
            presentation.entries.zip(raw).forEach { (entry, card) ->
                val literalKey = entry.credit.trim()
                val albumMatchedIds = entry.albumIds
                    .mapNotNull { unifiedProj.albumCreditToIdentityId[it to literalKey] }
                    .distinct()
                val group = when {
                    albumMatchedIds.size == 1 -> unifiedProj.groupsById[albumMatchedIds.single()]
                    albumMatchedIds.size > 1 -> null
                    literalKey in unifiedProj.ambiguousCreditKeys -> null
                    else -> unifiedProj.resolveGroup(literalKey)
                }
                if (group != null &&
                    !entry.identityPartitioned &&
                    (entry.mbid == null || entry.mbid == group.externalMbid)
                ) {
                    buckets.getOrPut(group.identityId) { mutableListOf() }.add(card to entry.libraryId)
                } else {
                    result.add(card)
                }
            }
            buckets.forEach { (id, items) ->
                val group = unifiedProj.groupsById.getValue(id)
                result.add(
                    ArtistBatchNavigationCard(
                        entryKey = "unified:$id",
                        credit = group.preferredName,
                        mergedCredits = items.flatMap { it.first.mergedCredits }.distinct(),
                        albumIds = items.flatMap { it.first.albumIds }.distinct().sorted(),
                        trackCount = items.sumOf { it.first.trackCount },
                        libraryId = scoped.identityLibraryId,
                        partitioned = false,
                    ),
                )
            }
            // Keep both the merged unified card (for confirmed UnifiedGroup lookups) and any
            // untouched raw cards so existing literal lookups keep resolving strictly.
            result
        }
    }

    ArtistBatchCenterHost(
        openRequestId = openRequestId,
        onOpenRequestConsumed = onOpenRequestConsumed,
        scoped = scoped,
        memberships = multiMemberships,
        epoch = presentationEpoch,
        contextCurrent = contextCurrent,
        selectionStore = selectionStore,
        artworkStore = artworkStore,
        libraryNames = libraryNames,
        revalidateDestination = { receipt ->
            verifyArtistResearchDestination(receipt, sourceAlbums, musicRepository)
        },
        onOpenArtist = { receipt ->
            val currentPlan = planArtistContextDestinations(
                receipt.credit,
                receipt.plan.snapshot.entryKey,
                scoped,
                scoped.albums.filter { it.album.artist == receipt.credit },
                multiMemberships,
                presentationEpoch,
            )
            val key = artistBatchResultEntryKey(receipt, currentPlan, scopeKey, navigationCards)
            key != null && openExactArtist(receipt.credit, key)
        },
        onOpenArtistDestination = { destination ->
            val key = resolveArtistCenterEntryKey(destination, scopeKey, navigationCards)
            when (destination) {
                is ArtistCenterDestination.LocalLiteral -> key != null && openExactArtist(destination.credit, key)
                is ArtistCenterDestination.PartitionedIdentity -> key != null && openExactArtist(destination.credit, key)
                is ArtistCenterDestination.UnifiedGroup -> key != null && openExactArtist(destination.credits.first(), key)
                is ArtistCenterDestination.ExternalCandidate,
                is ArtistCenterDestination.Rejected,
                -> false
            }
        },
        resolvePartitionedEntryKey = { libId, credit, mbid, albumIds ->
            presentation.entries.singleOrNull { entry ->
                entry.identityPartitioned &&
                    entry.libraryId == libId &&
                    entry.credit == credit &&
                    entry.mbid == mbid &&
                    entry.albumIds.toSet() == albumIds
            }?.presentationKey
        },
        onNavigateToAlbum = onNavigateToAlbum,
        variantCount = presentation.variantHints.size,
        variantHints = presentation.variantHints,
        variantAlbumLabels = variantAlbumLabels,
        entryIntent = artistEntryIntent,
        onEntryIntentConsumed = { artistEntryIntent = ArtistBatchCenterEntryIntent.None },
        onOpenVariants = {
            nextIntentSeq++
            artistEntryIntent = ArtistBatchCenterEntryIntent.OpenVariants(nextIntentSeq)
        },
        musicDatabase = musicDatabase,
        sourceAlbums = sourceAlbums,
        musicRepository = musicRepository,
    )

    if (scopedAlbumsNotEmpty) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(SurfaceContainer),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable {
                        nextIntentSeq++
                        artistEntryIntent = ArtistBatchCenterEntryIntent.OpenCenter(nextIntentSeq)
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("library_artist_bulk_enrichment_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.LibraryMusic,
                    contentDescription = null,
                    tint = TertiaryCyan,
                    modifier = Modifier.size(22.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Completar artistas",
                        color = PureWhite,
                        fontFamily = InterFontFamily,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        text = aeStatusSubtitle,
                        color = TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
            if (presentation.variantHints.isNotEmpty()) {
                val reviewLabel = if (presentation.variantHints.size == 1) {
                    "Revisar 1 coincidencia"
                } else {
                    "Revisar ${presentation.variantHints.size} coincidencias"
                }
                androidx.compose.material3.HorizontalDivider(
                    color = org.michimusic.mobile.ui.theme.AeroHairline,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                TextButton(
                    onClick = {
                        nextIntentSeq++
                        artistEntryIntent = ArtistBatchCenterEntryIntent.OpenVariants(nextIntentSeq)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("library_artist_compare_variants_btn"),
                ) {
                    Text(reviewLabel, color = TertiaryCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
