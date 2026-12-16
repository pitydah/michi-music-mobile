package org.michimusic.mobile.artist

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** A lease is NOT a consent, an identity grant, or a resumable transaction. */
internal enum class ArtistBatchCommitPurpose { PROFILE, ARTWORK, IDENTITY, INDIVIDUAL_IDENTITY, CONTEXT_PROFILE, CONTEXT_IDENTITY, CONTEXT_MEMBERSHIP, CONTEXT_REPLACE, CONTEXT_RESOLUTION, CONTEXT_DELETE }

internal interface ArtistBatchCommitLease {
    suspend fun <T> commit(block: suspend () -> T): T
    // The production lease composes purpose-specific live permissions with its own authority.
    fun restricted(purpose: ArtistBatchCommitPurpose, permission: () -> Boolean): ArtistBatchCommitLease
    /** Bind an explicit contextual candidate to a fresh catalogue lease. Other
     * authorities cannot mint this purpose or replace an existing MBID. */
    fun contextualIdentity(mbid: String, permission: () -> Boolean): ArtistBatchCommitLease =
        error("El lease no ofrece confirmación contextual de identidad")
}

/** Propagated only to the local commit child, never to network work. A production
 * batch-specific Room method must reject a call outside this guarded boundary. */
internal data class ArtistBatchCommitTarget(
    val libraryId: String, val creditKey: String, val albumIds: Set<String>,
    val rootSource: String, val rootEpoch: Long, val identityMbid: String? = null,
) {
    companion object {
        fun from(receipt: ArtistDestinationReceipt) = ArtistBatchCommitTarget(
            receipt.destination.libraryId, receipt.credit.trim().lowercase(java.util.Locale.ROOT),
            receipt.destination.albumIds.toSet(), receipt.plan.snapshot.rootSourceId, receipt.plan.snapshot.rootEpoch,
        )
    }
    fun matches(libraryId: String, credit: String, albums: List<String>, root: String, epoch: Long): Boolean =
        this.libraryId == libraryId && creditKey == credit.trim().lowercase(java.util.Locale.ROOT) &&
            albums.isNotEmpty() && albums.size == albumIds.size && albums.toSet() == albumIds &&
            rootSource == root && rootEpoch == epoch
}
internal class ArtistBatchCommitAuthority(private val current: () -> Boolean,
    private val target: ArtistBatchCommitTarget? = null, private val purpose: ArtistBatchCommitPurpose? = null) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ArtistBatchCommitAuthority>
    fun checkCurrent() { if (!current()) throw ArtistBatchLeaseRevoked() }
    fun checkTarget(expectedPurpose: ArtistBatchCommitPurpose, libraryId: String, credit: String, albums: List<String>, root: String, epoch: Long) {
        checkCurrent()
        if (purpose != expectedPurpose || target?.matches(libraryId, credit, albums, root, epoch) != true) throw ArtistBatchLeaseRevoked()
    }
    fun checkIdentity(expectedPurpose: ArtistBatchCommitPurpose, libraryId: String, credit: String, albums: List<String>, root: String, epoch: Long, mbid: String) {
        if (expectedPurpose !in setOf(ArtistBatchCommitPurpose.IDENTITY, ArtistBatchCommitPurpose.INDIVIDUAL_IDENTITY, ArtistBatchCommitPurpose.CONTEXT_IDENTITY))
            throw ArtistBatchLeaseRevoked()
        checkTarget(expectedPurpose, libraryId, credit, albums, root, epoch)
        if (target?.identityMbid != mbid || canonicalArtistMbid(mbid) != mbid) throw ArtistBatchLeaseRevoked()
    }
}
internal suspend fun requireArtistBatchCommitAuthority() {
    val context = currentCoroutineContext()
    context.ensureActive()
    val authority = context[ArtistBatchCommitAuthority] ?: throw ArtistBatchLeaseRevoked()
    authority.checkCurrent()
}
internal suspend fun requireArtistBatchCommitTarget(purpose: ArtistBatchCommitPurpose, libraryId: String, credit: String, albums: List<String>, root: String, epoch: Long) {
    val context = currentCoroutineContext()
    context.ensureActive()
    (context[ArtistBatchCommitAuthority] ?: throw ArtistBatchLeaseRevoked()).checkTarget(purpose, libraryId, credit, albums, root, epoch)
}
internal suspend fun requireArtistVariantCommitTarget(libraryId: String, credit: String, albums: List<String>, root: String, epoch: Long, mbid: String) {
    val context = currentCoroutineContext()
    context.ensureActive()
    (context[ArtistBatchCommitAuthority] ?: throw ArtistBatchLeaseRevoked()).checkIdentity(ArtistBatchCommitPurpose.IDENTITY, libraryId, credit, albums, root, epoch, mbid)
}
internal suspend fun requireArtistIndividualCommitTarget(libraryId: String, credit: String, albums: List<String>, root: String, epoch: Long, mbid: String) {
    val context = currentCoroutineContext()
    context.ensureActive()
    (context[ArtistBatchCommitAuthority] ?: throw ArtistBatchLeaseRevoked()).checkIdentity(
        ArtistBatchCommitPurpose.INDIVIDUAL_IDENTITY, libraryId, credit, albums, root, epoch, mbid)
}
internal suspend fun requireArtistContextIdentityCommitTarget(libraryId: String, credit: String, albums: List<String>, root: String, epoch: Long, mbid: String) {
    val context = currentCoroutineContext()
    context.ensureActive()
    (context[ArtistBatchCommitAuthority] ?: throw ArtistBatchLeaseRevoked()).checkIdentity(
        ArtistBatchCommitPurpose.CONTEXT_IDENTITY, libraryId, credit, albums, root, epoch, mbid)
}
internal fun interface ArtistBatchLeaseFactory {
    suspend fun capture(receipt: ArtistDestinationReceipt): ArtistBatchCommitLease?
}
internal class ArtistBatchLeaseRevoked : CancellationException("La pertenencia musical cambió")

/** Private, in-memory evidence only. Neither paths nor these rows are persisted or sent. */
internal data class ArtistLeaseTrack(
    val id: String, val credit: String, val title: String, val album: String,
    val duration: Long, val hash: String?, val uri: String,
)
internal data class ArtistLeaseLocation(
    val id: String, val trackId: String, val kind: String, val uri: String?,
    val source: String?, val remoteId: String?, val availability: String,
)
internal data class ArtistLeaseRow(
    val id: String, val credit: String, val title: String, val album: String,
    val duration: Long, val hash: String?, val number: Int?, val scheme: String,
    val locations: List<ArtistLeaseLocation>,
)
internal data class ArtistLeaseEvidence(val rows: List<ArtistLeaseRow>)

/** Track identities have no canonical album ID. Accept only complete, unambiguous
 * album-title projections with a registered, available location for every track.
 * Names are used as conservative exclusion predicates, never as identity grants. */
internal object ArtistLeasePolicy {
    const val MAX_TRACKS = 8192
    const val MAX_LOCATIONS = 32768
    fun prove(receipt: ArtistDestinationReceipt, expected: Map<ArtistContextOccurrence, ArtistLeaseTrack>,
        rows: List<ArtistLeaseRow>): ArtistLeaseEvidence? {
        val d = receipt.destination
        if (!receipt.permits(d.libraryId, receipt.credit, d.albumIds) || d.libraryId == "SCOPE_ALL" ||
            receipt.plan.select(d) != d || d.albumIds.size !in 1..512 || expected.size !in 1..MAX_TRACKS || expected.keys != d.occurrences ||
            expected.keys.map { it.trackId }.distinct().size != expected.size) return null
        if (expected.values.any { it.credit != receipt.credit }) return null
        return proveExactRows(expected, rows)
    }

    /** Called only after the caller validates the complete destination(s). No name-based grants. */
    fun proveExactRows(expected: Map<ArtistContextOccurrence, ArtistLeaseTrack>, rows: List<ArtistLeaseRow>): ArtistLeaseEvidence? {
        if (expected.size !in 1..MAX_TRACKS || rows.size != expected.size ||
            rows.map { it.id }.distinct().size != rows.size || expected.keys.map { it.trackId }.distinct().size != expected.size) return null
        if (expected.any { (o, t) ->
                !o.isValid() || t.id != o.trackId || t.credit.isBlank() || t.album.isBlank() ||
                    t.title.isBlank() || t.uri.isBlank() || t.duration < 0
            }) return null
        val byAlbum = expected.entries.groupBy { it.key.albumId }.values
        val titles = byAlbum.map { group -> group.map { it.value.album }.distinct().singleOrNull() ?: return null }
        if (titles.map { it.lowercase(java.util.Locale.ROOT) }.distinct().size != titles.size) return null
        if (rows.sumOf { it.locations.size.toLong() } > MAX_LOCATIONS) return null
        val byId = expected.values.associateBy { it.id }
        for (row in rows) {
            val t = byId[row.id] ?: return null
            if (row.credit != t.credit || row.title != t.title || row.album != t.album ||
                row.duration != t.duration || row.hash.orEmpty() != t.hash.orEmpty() || row.scheme.isBlank() ||
                row.locations.size !in 1..32 || row.locations.map { it.id }.distinct().size != row.locations.size ||
                row.locations.any { it.id.isBlank() || it.trackId != row.id } ||
                row.locations.none { it.uri == t.uri && it.availability == "AVAILABLE" &&
                    it.kind in setOf("MEDIASTORE", "SAF", "SYNCED_MANAGED", "REMOTE_URL") }) return null
        }
        return ArtistLeaseEvidence(rows.sortedBy { it.id }.map { it.copy(locations = it.locations.sortedBy { l -> l.id }) })
    }
}

/** A transaction seam, intentionally not a Flow: never await a Room invalidation while
 * holding the transaction. The implementation must exclude concurrent catalogue writes. */
internal interface ArtistLeaseCatalogueTransaction {
    suspend fun <T> inTransaction(block: suspend () -> T): T
}

/** Keep the music transaction alive until the artist commit returns, including cancellation.
 * The child has a fresh dispatcher/context to avoid inheriting Room's transaction element
 * into the OTHER database; it remains a structured child and is joined before release.
 * Only local CAS commit blocks may be passed here; never provider work or catalogue reads.
 * Cross-DB ordering and SQLite lock behavior still need real Room integration tests. */
internal class ArtistVerifiedCommitLease(
    private val transaction: ArtistLeaseCatalogueTransaction,
    private val captured: ArtistLeaseEvidence,
    private val readCurrent: suspend () -> ArtistLeaseEvidence?,
    private val authorityCurrent: () -> Boolean,
    private val target: ArtistBatchCommitTarget? = null,
    private val purpose: ArtistBatchCommitPurpose? = null,
) : ArtistBatchCommitLease {
    override fun restricted(purpose: ArtistBatchCommitPurpose, permission: () -> Boolean): ArtistBatchCommitLease =
        ArtistVerifiedCommitLease(transaction, captured, readCurrent, { authorityCurrent() && permission() && (this.purpose == null || this.purpose == purpose) &&
            (purpose != ArtistBatchCommitPurpose.CONTEXT_IDENTITY || this.purpose == ArtistBatchCommitPurpose.CONTEXT_IDENTITY) }, target, purpose)

    override fun contextualIdentity(mbid: String, permission: () -> Boolean): ArtistBatchCommitLease {
        check(purpose == null && target != null && target.identityMbid == null && canonicalArtistMbid(mbid) == mbid)
        return ArtistVerifiedCommitLease(transaction, captured, readCurrent,
            { authorityCurrent() && permission() }, target.copy(identityMbid = mbid), ArtistBatchCommitPurpose.CONTEXT_IDENTITY)
    }

    override suspend fun <T> commit(block: suspend () -> T): T = withTimeout(8_000L) {
        // A nested lease from a commit child would wait for its own parent transaction.
        if (currentCoroutineContext()[ArtistBatchCommitAuthority] != null) throw ArtistBatchLeaseRevoked()
        transaction.inTransaction {
            currentCoroutineContext().ensureActive()
            if (!authorityCurrent() || readCurrent() != captured || !authorityCurrent()) throw ArtistBatchLeaseRevoked()
            val live = AtomicBoolean(true)
            try {
                coroutineScope {
                    // No inherited Room transaction element. This child is joined before
                    // the catalogue lock is released, even when cancellation is requested.
                    val authority = ArtistBatchCommitAuthority({ live.get() && authorityCurrent() }, target, purpose)
                    CoroutineScope(coroutineContext.job + Dispatchers.IO + authority).async {
                        requireArtistBatchCommitAuthority()
                        block()
                    }.await()
                }
            } finally {
                // An escaped context element must not authorize a later write after the lock.
                live.set(false)
            }
        }
    }
}
