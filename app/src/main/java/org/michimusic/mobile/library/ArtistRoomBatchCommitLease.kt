package org.michimusic.mobile.library

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.*

/** D11: read the real registered catalogue directly, with no Flow or network inside
 * the transaction. Fail closed for legacy/unregistered or title-ambiguous groups.
 * Capture before provider work; acquire the actual transaction only during local CAS.
 * Not a release gate: the two-DB lock ordering must be certified on Android first. */
internal class ArtistRoomBatchCommitLeaseFactory(
    private val database: MichiDatabase,
    private val visibleAlbums: List<LocalAlbum>,
    private val authorityCurrent: (ArtistDestinationReceipt) -> Boolean,
) : ArtistBatchLeaseFactory {
    override suspend fun capture(receipt: ArtistDestinationReceipt): ArtistBatchCommitLease? = try {
        withTimeoutOrNull(12_000L) {
            val d = receipt.destination
            if (!authorityCurrent(receipt) || d.albumIds.size !in 1..512 ||
                d.occurrences.size !in 1..ArtistLeasePolicy.MAX_TRACKS) return@withTimeoutOrNull null
            val groups = visibleAlbums.filter { it.album.id in d.albumIds }
            if (groups.size != d.albumIds.size || groups.map { it.album.id }.toSet() != d.albumIds.toSet() ||
                groups.any { it.album.artist != receipt.credit || it.tracks.isEmpty() ||
                    it.tracks.any { t -> t.album != it.album.title } }) return@withTimeoutOrNull null
            val pairs = groups.flatMap { group ->
                group.tracks.map { track ->
                    ArtistContextOccurrence(group.album.id, track.id) to ArtistLeaseTrack(
                        track.id, track.artist, track.title, track.album, track.duration,
                        track.contentHash, track.filepath,
                    )
                }
            }
            if (pairs.map { it.first }.distinct().size != pairs.size || pairs.map { it.first }.toSet() != d.occurrences)
                return@withTimeoutOrNull null
            val expected = pairs.toMap()
            val titles = expected.values.map { it.album }.distinct()
            if (titles.size !in 1..512 || titles.any(String::isBlank)) return@withTimeoutOrNull null
            suspend fun read(): ArtistLeaseEvidence? {
                if (!authorityCurrent(receipt) || database.libraryDao().getLibraryById(d.libraryId) == null) return null
                // Include other artists sharing an album title and all literal-credit tracks.
                // A conservative false rejection is preferable to a partial ownership grant.
                val identities = database.libraryMembershipDao().artistLeaseIdentityRows(d.libraryId, receipt.credit, titles)
                if (identities.size != expected.size) return null
                val locationRows = mutableListOf<org.michimusic.data.cache.TrackLocationEntity>()
                for (ids in identities.map { it.trackId }.chunked(256)) {
                    val chunk = database.libraryMembershipDao().artistLeaseLocations(ids)
                    if (chunk.size > 8192 || locationRows.size + chunk.size > ArtistLeasePolicy.MAX_LOCATIONS) return null
                    locationRows += chunk
                }
                val byTrack = locationRows.groupBy { it.trackId }
                val rows = identities.map { i ->
                    val locations = byTrack[i.trackId].orEmpty()
                    ArtistLeaseRow(i.trackId, i.artist, i.title, i.album, i.durationMs, i.contentHash,
                        i.albumTrackNumber, i.identityScheme, locations.map { l ->
                            ArtistLeaseLocation(l.locationId, l.trackId, l.kind, l.uri, l.sourceDeviceId, l.remoteTrackId, l.availability)
                        })
                }
                return ArtistLeasePolicy.prove(receipt, expected, rows)
            }
            val captured = database.withTransaction { read() } ?: return@withTimeoutOrNull null
            if (!authorityCurrent(receipt)) return@withTimeoutOrNull null
            val transaction = object : ArtistLeaseCatalogueTransaction {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = database.withTransaction { block() }
            }
            ArtistVerifiedCommitLease(transaction, captured, { read() }, { authorityCurrent(receipt) }, ArtistBatchCommitTarget.from(receipt))
        }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }
}
