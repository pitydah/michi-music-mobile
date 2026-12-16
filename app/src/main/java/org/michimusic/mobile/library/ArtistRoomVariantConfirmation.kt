package org.michimusic.mobile.library

import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.artist.*

/** Fresh independent ONE read; no aggregate URI is used to establish a commit. */
internal suspend fun readVariantConfirmationAlbums(plan: ArtistVariantConfirmationPlan,
    sourceAlbums: List<LocalAlbum>, repository: MusicLibraryRepository): List<LocalAlbum>? = withTimeoutOrNull(12_000L) {
    if (!plan.valid()) return@withTimeoutOrNull null
    val libraries = repository.observeLibraries().first()
    if (libraries.count { it.id == plan.libraryId } != 1) return@withTimeoutOrNull null
    val scope = LibraryScope.One(plan.libraryId)
    val rows = repository.observeTracks(scope).first()
    if (rows.map { it.identity.id }.distinct().size != rows.size) return@withTimeoutOrNull null
    val projection = resolveArtistScopedCollection(sourceAlbums, scope, libraries, rows)
    val complete = artistCompleteLiteralAlbums(projection)
    val family = projection.albums.filter { g -> variantCreditKey(g.album.artist) == plan.creditKey ||
        g.tracks.any { variantCreditKey(it.artist.ifBlank { g.album.artist }) == plan.creditKey } }
    val selected = plan.destinations.flatMap { r ->
        val independent = artistContextDestinationAlbums(r, projection) ?: return@withTimeoutOrNull null
        if (artistContextAlbumShape(independent) != artistContextAlbumShape(complete[r.credit].orEmpty())) return@withTimeoutOrNull null
        independent
    }
    if (artistContextAlbumShape(family) != artistContextAlbumShape(selected)) return@withTimeoutOrNull null
    if (selected.any { g -> g.tracks.any { t -> t.source != TrackSource.LOCAL || !t.filepath.startsWith("content://") ||
            t.album != g.album.title || t.artist != g.album.artist } }) return@withTimeoutOrNull null
    selected
}

/** A whole case-variant family is not a fake D04 literal destination. Reuse D11's
 * verified transaction boundary with an explicit identity target for the union. */
internal suspend fun captureVariantConfirmationLease(plan: ArtistVariantConfirmationPlan,
    database: MichiDatabase, visible: List<LocalAlbum>, current: () -> Boolean): ArtistBatchCommitLease? =
    captureReviewedIdentityLease(plan, database, visible, current, ArtistIdentityReviewKind.CASE_VARIANTS)

internal suspend fun captureIndividualConfirmationLease(plan: ArtistVariantConfirmationPlan,
    database: MichiDatabase, visible: List<LocalAlbum>, current: () -> Boolean): ArtistBatchCommitLease? =
    captureReviewedIdentityLease(plan, database, visible, current, ArtistIdentityReviewKind.SINGLE_CREDIT)

private suspend fun captureReviewedIdentityLease(request: ArtistVariantConfirmationPlan,
    database: MichiDatabase, visible: List<LocalAlbum>, current: () -> Boolean,
    kind: ArtistIdentityReviewKind): ArtistBatchCommitLease? = withTimeoutOrNull(12_000L) {
    if (!request.valid() || request.kind != kind) return@withTimeoutOrNull null
    val plan = request.frozen()
    fun allowed() = current() && request == plan
    if (kotlinx.coroutines.currentCoroutineContext()[ArtistBatchCommitAuthority] != null ||
        plan.kind != kind || !plan.valid() || !allowed() || visible.any { g -> g.album.artist !in plan.credits || g.tracks.isEmpty() ||
            g.tracks.any { t -> t.source != TrackSource.LOCAL || !t.filepath.startsWith("content://") ||
                t.artist != g.album.artist || t.album != g.album.title } }) return@withTimeoutOrNull null
    val pairs = visible.flatMap { g -> g.tracks.map { t ->
        ArtistContextOccurrence(g.album.id, t.id) to ArtistLeaseTrack(t.id, t.artist, t.title, t.album, t.duration, t.contentHash, t.filepath)
    } }
    if (visible.map { it.album.id }.sorted() != plan.albumIds || pairs.size != plan.claims.size ||
        pairs.map { it.first }.distinct().size != pairs.size || pairs.associate { it.first to it.second.credit } != plan.occurrences)
        return@withTimeoutOrNull null
    val expected = pairs.toMap()
    val titles = expected.values.map { it.album }.distinct()
    suspend fun read(): ArtistLeaseEvidence? {
        if (!allowed() || database.libraryDao().getLibraryById(plan.libraryId) == null) return null
        val rows = database.libraryMembershipDao().artistLeaseIdentityRows(plan.libraryId, plan.creditKey, titles)
        if (rows.size != expected.size) return null
        val locations = database.libraryMembershipDao().artistLeaseLocations(rows.map { it.trackId })
        if (locations.size > 24 * 32) return null
        val byId = locations.groupBy { it.trackId }
        return ArtistLeasePolicy.proveExactRows(expected, rows.map { row ->
            ArtistLeaseRow(row.trackId, row.artist, row.title, row.album, row.durationMs, row.contentHash,
                row.albumTrackNumber, row.identityScheme, byId[row.trackId].orEmpty().map { loc ->
                    ArtistLeaseLocation(loc.locationId, loc.trackId, loc.kind, loc.uri, loc.sourceDeviceId, loc.remoteTrackId, loc.availability)
                })
        })
    }
    val captured = database.withTransaction { read() } ?: return@withTimeoutOrNull null
    if (!allowed()) return@withTimeoutOrNull null
    val transaction = object : ArtistLeaseCatalogueTransaction {
        override suspend fun <T> inTransaction(block: suspend () -> T): T = database.withTransaction { block() }
    }
    ArtistVerifiedCommitLease(transaction, captured, { read() }, ::allowed, plan.target(),
        if (kind == ArtistIdentityReviewKind.SINGLE_CREDIT) ArtistBatchCommitPurpose.INDIVIDUAL_IDENTITY
        else ArtistBatchCommitPurpose.IDENTITY)
}

/** A successful return is based on independent rereads, not the pre-commit proof report. */
internal suspend fun verifyVariantIdentityReadback(plan: ArtistVariantConfirmationPlan, store: ArtistEnrichmentSelectionStore): Boolean {
    val all = store.load(plan.libraryId, plan.creditKey, plan.albumIds) ?: return false
    if (all.profile.mbid != plan.candidateMbid || all.needsConfirmation || all.unboundAlbumIds.isNotEmpty() || all.associationGroupKey.isNullOrBlank()) return false
    return plan.destinations.all { receipt ->
        receipt.destination.albumIds.all { id ->
            val row = store.load(plan.libraryId, receipt.credit, listOf(id))
            row != null && row.profile.mbid == plan.candidateMbid && row.associationGroupKey == all.associationGroupKey &&
                !row.needsConfirmation && row.unboundAlbumIds.isEmpty()
        }
    }
}
