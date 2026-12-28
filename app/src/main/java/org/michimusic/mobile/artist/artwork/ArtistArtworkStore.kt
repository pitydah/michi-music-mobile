package org.michimusic.mobile.artist.artwork

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkLinkRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.repository.MusicRootStamp
import org.michimusic.data.repository.MusicRootPreferences
import org.michimusic.mobile.artist.ArtistEnrichmentDiagnostics
import org.michimusic.mobile.artist.ArtistEnrichmentPersistence
import java.io.File

private const val PRUNE_GRACE_MS = 15 * 60 * 1000L

interface ArtistArtworkStore {
    suspend fun load(anchor: ArtistIdentityAnchor): List<ArtistArtworkSelection>
    suspend fun loadAsset(assetId: String): ArtistArtworkSelection?
    /** Legacy manual entry captures its own pre-network generation; fakes fail closed. */
    fun currentRootStamp(): MusicRootStamp? = null
    suspend fun save(
        anchor: ArtistIdentityAnchor,
        candidate: ArtistArtworkCandidate,
        slot: ArtworkSlot,
        downloaded: DownloadedArtwork,
        focus: ArtworkFocus,
        manuallyChosen: Boolean,
    ): ArtistArtworkSelection

    /** One surface-level observation, including selection/link/asset changes. */
    fun observePresentationArtworkInvalidations(libraryIds: List<String>): Flow<Unit> =
        observeLegacyArtworkInvalidations(libraryIds, ::observeLibraryRevision)

    /** null means the store cannot prove an exact snapshot; never reuse an old image then. */
    suspend fun readPresentationArtworkStamps(anchors: List<ArtistIdentityAnchor>, slot: ArtworkSlot):
        List<ArtistArtworkSlotStamp>? = null

    /** Both slots in one local snapshot. null is the legacy/unsupported contract. */
    suspend fun readBatchArtworkStamps(anchor: ArtistIdentityAnchor): List<ArtistArtworkSlotStamp>? = null

    /** Optional local reuse path; unsupported stores must not write through generic save. */
    suspend fun saveBatchReusedArtwork(anchor: ArtistIdentityAnchor, source: ArtistArtworkSlotStamp,
        target: ArtworkSlot, albumIds: List<String>, expectedRootStamp: MusicRootStamp): ArtistArtworkSelection? = null

    /** Foreground batch writes are a separate purpose; no generic-save fallback. */
    fun supportsBatchWrites(): Boolean = false
    suspend fun saveBatchGuarded(
        anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate, slot: ArtworkSlot,
        downloaded: DownloadedArtwork, focus: ArtworkFocus, albumIds: List<String>,
        expected: ArtistManualArtworkSnapshot, expectedRootStamp: MusicRootStamp,
    ): ArtistArtworkSelection = error("El almacén no admite CAS de lote")

    /** D15: manual replacement CAS; all non-Room stores fail closed by default. */
    suspend fun saveManualGuarded(
        anchor: ArtistIdentityAnchor,
        candidate: ArtistArtworkCandidate,
        slot: ArtworkSlot,
        downloaded: DownloadedArtwork,
        expected: ArtistManualArtworkSnapshot,
        replaceManualAuthorized: Boolean,
        expectedRootStamp: MusicRootStamp,
    ): ArtistArtworkSelection = throw kotlinx.coroutines.CancellationException(
        "El almacén no admite sustitución manual protegida",
    )

    /** Explicit auto-only entry point. Test/fake stores must opt into it, never silently fallback. */
    suspend fun saveAutomated(
        anchor: ArtistIdentityAnchor,
        candidate: ArtistArtworkCandidate,
        slot: ArtworkSlot,
        downloaded: DownloadedArtwork,
        focus: ArtworkFocus,
        expectedSourceId: String,
        expectedRootEpoch: Long? = null,
    ): ArtistArtworkSelection = throw kotlinx.coroutines.CancellationException(
        "El almacén no admite escritura automática verificada",
    )

    suspend fun updateFocus(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus): Boolean

    /** No unguarded fallback: other stores must explicitly implement CAS to edit existing art. */
    suspend fun updateFocusGuarded(
        anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus,
        expectedAssetId: String, expectedRevision: Long,
        expectedRootStamp: MusicRootStamp? = null,
    ): Boolean = false
    suspend fun clear(anchor: ArtistIdentityAnchor)
    suspend fun counts(): Pair<Int, Int>

    /** Emits whenever a selection in this library changes, so a composed mosaic can reload. */
    fun observeLibraryRevision(libraryId: String): Flow<Long> = flowOf(0L)

    /** Removes orphan files only; referenced artwork is never deleted by quota enforcement. */
    suspend fun pruneCache(): Long = 0L

    /**
     * Mirrors an already-verified artwork asset reference onto a secondary alias anchor
     * (zero duplicate download or disk copy). Never overwrites a manually chosen slot.
     */
    suspend fun mirrorVerifiedSelection(
        sourceAnchor: ArtistIdentityAnchor,
        targetAnchor: ArtistIdentityAnchor,
        slot: ArtworkSlot,
    ): Boolean = false
}

/** Absolute path is derived at read time; the database only stores a private relative path. */
class RoomArtistArtworkStore(
    private val database: ArtistEnrichmentCacheDatabase,
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
) : ArtistArtworkStore {
    private val dao get() = database.artistEnrichmentDao()
    private val musicRootPreferences by lazy { MusicRootPreferences(context.applicationContext) }

    override fun currentRootStamp(): MusicRootStamp = musicRootPreferences.currentRootStamp()

    override suspend fun load(anchor: ArtistIdentityAnchor): List<ArtistArtworkSelection> {
        val rows = dao.getArtworkSelections(
            anchor.libraryId, anchor.creditKey, anchor.albumGroupKey, anchor.confirmedMbid,
        )
        return rows.mapNotNull { row ->
            row.toSelection(
                asset = dao.getArtworkAsset(row.assetId),
                link = dao.getArtworkLink(
                    anchor.libraryId, anchor.creditKey, anchor.albumGroupKey, row.slot,
                    anchor.confirmedMbid,
                ),
            )
        }.onEach { selection ->
            ArtistEnrichmentDiagnostics.event(
                if (selection.status == ArtworkLoadStatus.READY) {
                    "AE_ARTWORK_FILE_READY"
                } else {
                    "AE_ARTWORK_FILE_MISSING"
                },
                selection.status.name,
            )
        }
    }

    override suspend fun loadAsset(assetId: String): ArtistArtworkSelection? {
        val asset = dao.getArtworkAsset(assetId) ?: return null
        return asset.toSelection(null)
    }

    override suspend fun save(
        anchor: ArtistIdentityAnchor,
        candidate: ArtistArtworkCandidate,
        slot: ArtworkSlot,
        downloaded: DownloadedArtwork,
        focus: ArtworkFocus,
        manuallyChosen: Boolean,
    ): ArtistArtworkSelection = persistSelection(
        anchor, candidate, slot, downloaded, focus, manuallyChosen,
        expectedSourceId = null, expectedRootEpoch = null,
    )

    override suspend fun saveManualGuarded(
        anchor: ArtistIdentityAnchor,
        candidate: ArtistArtworkCandidate,
        slot: ArtworkSlot,
        downloaded: DownloadedArtwork,
        expected: ArtistManualArtworkSnapshot,
        replaceManualAuthorized: Boolean,
        expectedRootStamp: MusicRootStamp,
    ): ArtistArtworkSelection = persistSelection(
        anchor, candidate, slot, downloaded, ArtworkFocus(), manuallyChosen = true,
        expectedSourceId = null, expectedRootEpoch = null,
        expectedManualSnapshot = expected,
        replaceManualAuthorized = replaceManualAuthorized,
        expectedManualRootStamp = expectedRootStamp,
    )

    override suspend fun saveAutomated(
        anchor: ArtistIdentityAnchor,
        candidate: ArtistArtworkCandidate,
        slot: ArtworkSlot,
        downloaded: DownloadedArtwork,
        focus: ArtworkFocus,
        expectedSourceId: String,
        expectedRootEpoch: Long?,
    ): ArtistArtworkSelection = persistSelection(
        anchor, candidate, slot, downloaded, focus, manuallyChosen = false,
        expectedSourceId = expectedSourceId, expectedRootEpoch = expectedRootEpoch,
    )

    override fun observePresentationArtworkInvalidations(libraryIds: List<String>): Flow<Unit> =
        kotlinx.coroutines.flow.callbackFlow {
            val tracker = database.invalidationTracker
            val observer = object : androidx.room.InvalidationTracker.Observer(
                "artist_artwork_selection", "artist_artwork_asset", "artist_artwork_link", "artist_artwork_revision",
            ) {
                override fun onInvalidated(tables: Set<String>) { trySend(Unit) }
            }
            tracker.addObserver(observer)
            trySend(Unit)
            awaitClose { tracker.removeObserver(observer) }
        }.buffer(kotlinx.coroutines.channels.Channel.CONFLATED).flowOn(Dispatchers.IO)

    override suspend fun readPresentationArtworkStamps(
        anchors: List<ArtistIdentityAnchor>, slot: ArtworkSlot,
    ): List<ArtistArtworkSlotStamp>? {
        // Bound the optimized path; larger/legacy groups retain the uncached resolver.
        if (anchors.isEmpty() || anchors.size > 32 || anchors.distinct().size != anchors.size) return null
        return readArtworkStamps(anchors.map { it to slot })
    }

    override suspend fun readBatchArtworkStamps(anchor: ArtistIdentityAnchor): List<ArtistArtworkSlotStamp> =
        readArtworkStamps(ArtworkSlot.entries.map { anchor to it })

    private suspend fun readArtworkStamps(requests: List<Pair<ArtistIdentityAnchor, ArtworkSlot>>):
        List<ArtistArtworkSlotStamp> {
        val rows = database.withTransaction {
            requests.map { (anchor, slot) ->
                // Read ALL MBIDs for this exact slot, so a foreign replacement cannot look absent.
                val row = dao.artworkSelectionForExactSlot(anchor.libraryId, anchor.creditKey,
                    anchor.albumGroupKey, slot.name)
                val asset = row?.let { dao.getArtworkAsset(it.assetId) }
                val link = row?.let { dao.getArtworkLink(anchor.libraryId, anchor.creditKey,
                    anchor.albumGroupKey, slot.name, anchor.confirmedMbid) }
                ArtistArtworkSlotStamp(anchor, slot, row, asset, link)
            }
        }
        // No file access while holding the Room transaction. Check cheap file metadata only;
        // the existing verifier must still validate bytes before publishing a changed resource.
        return withContext(Dispatchers.IO) {
            val directory = File(context.filesDir, ArtworkDownloader.DIRECTORY).canonicalFile
            rows.map { row ->
                val path = row.asset?.localRelativePath?.let { File(context.filesDir, it).canonicalFile }
                val stat = path?.takeIf { it.parentFile == directory && it.isFile }
                    ?.let { ArtistArtworkFileStamp(it.length(), it.lastModified()) }
                // Foreign identity/provenance is rejected by the scoped resolver. Never
                // turn a path outside the private artwork directory into a candidate.
                val candidate = row.row?.takeIf { row.matchesIdentity() &&
                    (path == null || path.parentFile == directory) }?.toSelection(row.asset, row.link)
                row.copy(file = stat, presentation = candidate)
            }
        }
    }

    override fun supportsBatchWrites(): Boolean = true

    private data class BatchExpected(val albumIds: List<String>, val slot: ArtistManualArtworkSnapshot,
        val root: MusicRootStamp, val reuseSource: ArtistArtworkSlotStamp? = null)

    override suspend fun saveBatchReusedArtwork(anchor: ArtistIdentityAnchor, source: ArtistArtworkSlotStamp,
        target: ArtworkSlot, albumIds: List<String>, expectedRootStamp: MusicRootStamp): ArtistArtworkSelection? {
        val stamps = readBatchArtworkStamps(anchor)
        val plan = planArtistLocalArtworkReuse(anchor, stamps, target) ?: return null
        check(plan.source == source) { "La fotografía de origen cambió" }
        return persistSelection(anchor, plan.candidate, target, plan.downloaded, plan.focus,
            manuallyChosen = false, expectedSourceId = null, expectedRootEpoch = null,
            batchExpected = BatchExpected(albumIds.toList(), ArtistManualArtworkSnapshot(null, null), expectedRootStamp, source))
    }

    override suspend fun saveBatchGuarded(
        anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate, slot: ArtworkSlot,
        downloaded: DownloadedArtwork, focus: ArtworkFocus, albumIds: List<String>,
        expected: ArtistManualArtworkSnapshot, expectedRootStamp: MusicRootStamp,
    ): ArtistArtworkSelection = persistSelection(
        anchor, candidate, slot, downloaded, focus, manuallyChosen = false,
        expectedSourceId = null, expectedRootEpoch = null,
        batchExpected = BatchExpected(albumIds.toList(), expected, expectedRootStamp),
    )

    private suspend fun persistSelection(
        anchor: ArtistIdentityAnchor,
        candidate: ArtistArtworkCandidate,
        slot: ArtworkSlot,
        downloaded: DownloadedArtwork,
        focus: ArtworkFocus,
        manuallyChosen: Boolean,
        expectedSourceId: String?,
        expectedRootEpoch: Long?,
        expectedManualSnapshot: ArtistManualArtworkSnapshot? = null,
        replaceManualAuthorized: Boolean = false,
        expectedManualRootStamp: MusicRootStamp? = null,
        batchExpected: BatchExpected? = null,
    ): ArtistArtworkSelection {
        val hash = downloaded.sha256.lowercase()
        require(hash.matches(Regex("^[0-9a-f]{64}$"))) { "SHA-256 de artwork no válido" }
        require(downloaded.relativePath.startsWith("artist-artwork/")) { "Ruta de artwork no privada" }
        val now = clock()
        val assetId = "sha256:$hash"
        val asset = ArtistArtworkAssetRecord(
            assetId = assetId,
            confirmedMbid = anchor.confirmedMbid,
            verifiedQid = anchor.verifiedQid,
            source = candidate.source.name,
            sourcePageUrl = candidate.canonicalSourcePage,
            imageUrl = candidate.imageUrl,
            localRelativePath = downloaded.relativePath,
            sha256 = hash,
            mimeType = downloaded.mimeType,
            width = downloaded.width,
            height = downloaded.height,
            licenseId = candidate.licenseId.orEmpty(),
            licenseUrl = candidate.licenseUrl.orEmpty(),
            attribution = candidate.attribution.orEmpty(),
            evidence = candidate.evidence.name,
            downloadedAtMs = now,
        )
        val selection = ArtistArtworkSelectionRecord(
            libraryId = anchor.libraryId,
            creditKey = anchor.creditKey,
            albumGroupKey = anchor.albumGroupKey,
            slot = slot.name,
            assetId = assetId,
            confirmedMbid = anchor.confirmedMbid,
            focusX = focus.normalized().x,
            focusY = focus.normalized().y,
            manuallyChosen = manuallyChosen,
            revision = now,
            updatedAtMs = now,
        )
        val link = ArtistArtworkLinkRecord(
            libraryId = anchor.libraryId,
            creditKey = anchor.creditKey,
            albumGroupKey = anchor.albumGroupKey,
            slot = slot.name,
            confirmedMbid = anchor.confirmedMbid,
            assetId = assetId,
            verifiedQid = candidate.verifiedQid,
            source = candidate.source.name,
            sourcePageUrl = candidate.canonicalSourcePage,
            imageUrl = candidate.imageUrl,
            licenseId = candidate.licenseId.orEmpty(),
            licenseUrl = candidate.licenseUrl.orEmpty(),
            attribution = candidate.attribution.orEmpty(),
            evidence = candidate.evidence.name,
            linkedAtMs = now,
        )
        val persistedRevision = if (batchExpected != null) {
            // The download is outside both locks. This guard covers the root and the
            // artist DB only; the foreground host still needs a musical catalogue lease.
            org.michimusic.mobile.artist.requireArtistBatchCommitTarget(org.michimusic.mobile.artist.ArtistBatchCommitPurpose.ARTWORK, anchor.libraryId, anchor.creditKey, batchExpected.albumIds,
                batchExpected.root.sourceId, batchExpected.root.epoch)
            require(!manuallyChosen && expectedSourceId == null && expectedManualSnapshot == null)
            require(anchor.libraryId.isNotBlank() && anchor.libraryId != "SCOPE_ALL" &&
                batchExpected.albumIds.size in 1..512 && batchExpected.albumIds.none(String::isBlank) &&
                batchExpected.albumIds.distinct().size == batchExpected.albumIds.size &&
                validWikidataQid(anchor.verifiedQid) && candidate.verifiedQid == anchor.verifiedQid &&
                candidate.rights == ArtworkRights.VERIFIED_ALLOWED && candidate.source in setOf(
                    ArtworkSource.COMMONS_P18, ArtworkSource.COMMONS_P180, ArtworkSource.WIKIPEDIA_PAGEIMAGE,
                    ArtworkSource.COMMONS_CATEGORY, ArtworkSource.COMMONS_GALLERY) && allowedArtworkCandidate(candidate, anchor))
            ArtistArtworkWriteGate.guarding {
                suspend fun checkRoot() {
                    org.michimusic.mobile.artist.requireArtistBatchCommitTarget(org.michimusic.mobile.artist.ArtistBatchCommitPurpose.ARTWORK, anchor.libraryId, anchor.creditKey, batchExpected.albumIds,
                        batchExpected.root.sourceId, batchExpected.root.epoch)
                    check(isArtistArtworkRootCurrent(batchExpected.root, musicRootPreferences.currentRootStamp()))
                }
                checkRoot()
                database.withTransaction {
                    checkRoot()
                    val bindings = dao.getAlbumCreditBindings(anchor.libraryId, anchor.creditKey, batchExpected.albumIds)
                    check(org.michimusic.mobile.artist.artistBatchDirectBindingsMatch(batchExpected.albumIds,
                        bindings.map { it.albumKey to it.associationId }, anchor.albumGroupKey))
                    val association = requireNotNull(dao.getDurableAssociation(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey))
                    val identity = requireNotNull(dao.get(anchor.libraryId, anchor.creditKey, association.identityAssociationId))
                    check(identity.confirmedMbid == anchor.confirmedMbid &&
                        identity.source != "musicbrainz-manual-selection-pending" &&
                        org.json.JSONObject(identity.profileJson).optString("wikidataQid") == anchor.verifiedQid &&
                        asset.confirmedMbid == anchor.confirmedMbid && asset.verifiedQid == anchor.verifiedQid &&
                        link.verifiedQid == anchor.verifiedQid)
                    check(dao.countForeignArtworkSelections(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey, anchor.confirmedMbid) == 0 &&
                        dao.countForeignArtworkLinks(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey, anchor.confirmedMbid) == 0)
                    val current = dao.artworkSelectionForExactSlot(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey, slot.name)
                    val oldLink = dao.getArtworkLink(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey, slot.name, anchor.confirmedMbid)
                    check(artistBatchArtworkSlotMatches(batchExpected.slot, current?.assetId, current?.revision,
                        current?.confirmedMbid, current?.manuallyChosen == true, anchor.confirmedMbid, oldLink?.assetId)) {
                        "La fotografía cambió durante la consulta; vuelve a comprobarla"
                    }
                    batchExpected.reuseSource?.let { source ->
                        val original = requireNotNull(source.row)
                        check(artistLocalReuseCommitMatches(source, anchor, slot,
                            dao.artworkSelectionForExactSlot(anchor.libraryId, anchor.creditKey,
                                anchor.albumGroupKey, source.slot.name),
                            dao.getArtworkAsset(original.assetId),
                            dao.getArtworkLink(anchor.libraryId, anchor.creditKey, anchor.albumGroupKey,
                                source.slot.name, anchor.confirmedMbid), current, oldLink)) {
                            "El recurso local o su destino cambió antes de guardar"
                        }
                    }
                    checkRoot()
                    // The nested DAO transaction executes within this same Room transaction.
                    dao.persistArtwork(asset, link, selection).also { checkRoot() }
                }
            }
        } else if (expectedManualSnapshot != null) {
            // D15: the checked snapshot and the actual write are in the SAME Room transaction.
            // A consent checkbox alone cannot authorize a post-download race.
            require(manuallyChosen && expectedSourceId == null)
            ArtistArtworkWriteGate.guarding {
                if (expectedManualRootStamp == null ||
                    !isArtistArtworkRootCurrent(expectedManualRootStamp, musicRootPreferences.currentRootStamp())
                ) throw IllegalStateException("La raíz de música cambió durante la elección")
                dao.persistArtworkManuallyAuthorized(
                    asset, link, selection, expectedManualSnapshot.assetId,
                    expectedManualSnapshot.revision, replaceManualAuthorized,
                ) ?: throw IllegalStateException("La fotografía cambió o la sustitución no fue autorizada")
            }
        } else if (expectedSourceId == null) {
            ArtistArtworkWriteGate.guarding { dao.persistArtwork(asset, link, selection) }
        } else {
            // Preferences and root are external to Room: check immediately BEFORE its
            // transactional identity/binding/manual-selection guard. No remote I/O here.
            // The preference opt-out and this write share a process-local mutex;
            // a completed opt-out must not race a late Room publication. Provider
            // networking is outside the mutex, and Room still verifies identity.
            ArtistArtworkWriteGate.guarding {
                val activeStamp = org.michimusic.data.repository.MusicRootPreferences(context)
                    .currentRootStamp()
                if (!ArtistArtworkAutoScheduler.isEnabled(context) ||
                    ArtistArtworkAutoScheduler.isPaused(context) ||
                    expectedRootEpoch == null || activeStamp.sourceId != expectedSourceId ||
                    activeStamp.epoch != expectedRootEpoch || !ArtistArtworkAutoNetwork.permitted(context)
                ) throw kotlinx.coroutines.CancellationException("La autorización automática cambió")
                dao.persistArtworkAutomated(asset, link, selection, expectedSourceId)
                    ?: throw kotlinx.coroutines.CancellationException("Identidad, vínculo o selección cambiaron")
            }
        }
        return requireNotNull(
            selection.copy(revision = persistedRevision).toSelection(asset, link),
        ) { "Selección de artwork no legible" }
    }

    override suspend fun updateFocus(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus): Boolean {
        val normalized = focus.normalized()
        return dao.updateArtworkFocus(
            libraryId = anchor.libraryId,
            creditKey = anchor.creditKey,
            albumGroupKey = anchor.albumGroupKey,
            slot = slot.name,
            confirmedMbid = anchor.confirmedMbid,
            focusX = normalized.x,
            focusY = normalized.y,
            nowMs = clock(),
        ) > 0
    }

    override suspend fun updateFocusGuarded(
        anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus,
        expectedAssetId: String, expectedRevision: Long,
        expectedRootStamp: MusicRootStamp?,
    ): Boolean {
        if (expectedRootStamp == null || expectedAssetId.isBlank() || expectedRevision < 0) return false
        val normalized = focus.normalized()
        if (!focus.x.isFinite() || !focus.y.isFinite()) return false
        return ArtistArtworkWriteGate.guarding {
            if (!isArtistArtworkRootCurrent(expectedRootStamp, musicRootPreferences.currentRootStamp())) {
                return@guarding false
            }
            dao.updateArtworkFocusGuarded(
                libraryId = anchor.libraryId, creditKey = anchor.creditKey,
                albumGroupKey = anchor.albumGroupKey, slot = slot.name,
                confirmedMbid = anchor.confirmedMbid,
                expectedAssetId = expectedAssetId, expectedRevision = expectedRevision,
                focusX = normalized.x, focusY = normalized.y, nowMs = clock(),
            ) == 1
        }
    }

    override suspend fun clear(anchor: ArtistIdentityAnchor) {
        dao.clearArtworkForMbid(
            libraryId = anchor.libraryId,
            creditKey = anchor.creditKey,
            albumGroupKey = anchor.albumGroupKey,
            confirmedMbid = anchor.confirmedMbid,
            nowMs = clock(),
        )
    }

    override fun observeLibraryRevision(libraryId: String): Flow<Long> =
        dao.observeLibraryArtworkRevision(libraryId).map { it ?: 0L }

    override suspend fun counts(): Pair<Int, Int> =
        dao.countArtworkSelections() to dao.countArtworkAssets()

    override suspend fun mirrorVerifiedSelection(
        sourceAnchor: ArtistIdentityAnchor,
        targetAnchor: ArtistIdentityAnchor,
        slot: ArtworkSlot,
    ): Boolean {
        if (sourceAnchor.confirmedMbid != targetAnchor.confirmedMbid) return false
        if (sourceAnchor.libraryId != targetAnchor.libraryId) return false
        if (sourceAnchor.creditKey == targetAnchor.creditKey &&
            sourceAnchor.albumGroupKey == targetAnchor.albumGroupKey
        ) return true
        return ArtistArtworkWriteGate.guarding {
            database.withTransaction {
                // DeepSeek #11: fail closed on foreign MBIDs, verify target durable association,
                // never overwrite manual slots, and bump library artwork revision atomically.
                if (dao.countForeignArtworkSelections(
                        targetAnchor.libraryId, targetAnchor.creditKey,
                        targetAnchor.albumGroupKey, targetAnchor.confirmedMbid,
                    ) != 0 || dao.countForeignArtworkLinks(
                        targetAnchor.libraryId, targetAnchor.creditKey,
                        targetAnchor.albumGroupKey, targetAnchor.confirmedMbid,
                    ) != 0
                ) return@withTransaction false
                val targetAssoc = dao.getDurableAssociation(
                    targetAnchor.libraryId, targetAnchor.creditKey, targetAnchor.albumGroupKey,
                ) ?: return@withTransaction false
                val targetIdentity = dao.get(
                    targetAnchor.libraryId, targetAnchor.creditKey, targetAssoc.identityAssociationId,
                ) ?: return@withTransaction false
                if (targetIdentity.confirmedMbid != targetAnchor.confirmedMbid) return@withTransaction false
                val srcRow = dao.artworkSelectionForExactSlot(
                    sourceAnchor.libraryId, sourceAnchor.creditKey, sourceAnchor.albumGroupKey, slot.name,
                ) ?: return@withTransaction false
                if (srcRow.confirmedMbid != targetAnchor.confirmedMbid) return@withTransaction false
                val srcLink = dao.getArtworkLink(
                    sourceAnchor.libraryId, sourceAnchor.creditKey, sourceAnchor.albumGroupKey,
                    slot.name, sourceAnchor.confirmedMbid,
                ) ?: return@withTransaction false
                val existing = dao.artworkSelectionForExactSlot(
                    targetAnchor.libraryId, targetAnchor.creditKey, targetAnchor.albumGroupKey, slot.name,
                )
                if (existing?.manuallyChosen == true) return@withTransaction false
                if (existing != null && existing.confirmedMbid != targetAnchor.confirmedMbid) return@withTransaction false
                val now = clock()
                val nextRev = dao.bumpArtworkRevisionAndReturn(targetAnchor.libraryId, now)
                dao.putArtworkSelection(
                    srcRow.copy(
                        libraryId = targetAnchor.libraryId,
                        creditKey = targetAnchor.creditKey,
                        albumGroupKey = targetAnchor.albumGroupKey,
                        manuallyChosen = false,
                        revision = nextRev,
                        updatedAtMs = now,
                    ),
                )
                dao.putArtworkLink(
                    srcLink.copy(
                        libraryId = targetAnchor.libraryId,
                        creditKey = targetAnchor.creditKey,
                        albumGroupKey = targetAnchor.albumGroupKey,
                        linkedAtMs = now,
                    ),
                )
                true
            }
        }
    }

    override suspend fun pruneCache(): Long = withContext(Dispatchers.IO) {
        // Orphan asset rows are removed first; files referenced by any selection are kept.
        dao.deleteUnreferencedArtworkAssets()
        val referenced = dao.getAllArtworkAssets().map { it.localRelativePath }.toSet()
        val root = File(context.filesDir, ArtworkDownloader.DIRECTORY)
        if (!root.isDirectory) return@withContext 0L
        var freed = 0L
        root.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            // Asset rows store the path relative to filesDir ("artist-artwork/<sha>.jpg").
            // Comparing against relativeTo(root) would treat every referenced file as an
            // orphan and delete the very bytes the selection points at.
            val relative = file.relativeTo(context.filesDir).invariantSeparatorsPath
            // Downloads publish through a short-lived .tmp file. Only old temporaries are
            // orphans; deleting a fresh one would race an active download.
            val isTemp = file.name.endsWith(".tmp")
            val ageMs = System.currentTimeMillis() - file.lastModified()
            val staleTemp = isTemp && ageMs > PRUNE_GRACE_MS
            // A download publishes its final file before the asset row is committed.
            // Keep fresh final files during that window so a concurrent prune belonging
            // to another artist cannot delete them. Referenced files are never orphans.
            val freshFinal = !isTemp && ageMs < PRUNE_GRACE_MS
            val orphan = if (isTemp) staleTemp else relative !in referenced && !freshFinal
            if (orphan) {
                val length = file.length()
                if (file.delete()) freed += length
            }
        }
        freed
    }

    private fun ArtistArtworkSelectionRecord.toSelection(
        asset: ArtistArtworkAssetRecord?,
        link: ArtistArtworkLinkRecord?,
    ): ArtistArtworkSelection? {
        val slotValue = runCatching { ArtworkSlot.valueOf(slot) }.getOrNull() ?: return null
        if (asset == null || link == null || link.assetId != asset.assetId ||
            link.confirmedMbid != confirmedMbid
        ) {
            return ArtistArtworkSelection(
                slot = slotValue,
                assetId = assetId,
                confirmedMbid = confirmedMbid,
                localImagePath = null,
                focus = ArtworkFocus(focusX, focusY),
                manuallyChosen = manuallyChosen,
                revision = revision,
                status = ArtworkLoadStatus.IDENTITY_MISMATCH,
            )
        }
        val path = java.io.File(context.filesDir, asset.localRelativePath)
        val exists = path.isFile && path.length() > 0
        return ArtistArtworkSelection(
            slot = slotValue,
            assetId = asset.assetId,
            confirmedMbid = confirmedMbid,
            localImagePath = path.absolutePath.takeIf { exists },
            focus = ArtworkFocus(focusX, focusY),
            manuallyChosen = manuallyChosen,
            revision = revision,
            sourcePageUrl = link.sourcePageUrl,
            licenseId = link.licenseId,
            licenseUrl = link.licenseUrl,
            attribution = link.attribution,
            source = runCatching { ArtworkSource.valueOf(link.source) }.getOrNull(),
            status = if (exists) ArtworkLoadStatus.READY else ArtworkLoadStatus.CACHE_ERROR,
        )
    }

    private fun ArtistArtworkAssetRecord.toSelection(selection: ArtistArtworkSelectionRecord?): ArtistArtworkSelection? {
        val path = java.io.File(context.filesDir, localRelativePath)
        val exists = path.isFile && path.length() > 0
        return ArtistArtworkSelection(
            slot = selection?.let { runCatching { ArtworkSlot.valueOf(it.slot) }.getOrNull() }
                ?: ArtworkSlot.ARTIST_THUMB,
            assetId = assetId,
            confirmedMbid = confirmedMbid,
            localImagePath = path.absolutePath.takeIf { exists },
            focus = selection?.let { ArtworkFocus(it.focusX, it.focusY) } ?: ArtworkFocus(),
            manuallyChosen = selection?.manuallyChosen ?: false,
            revision = selection?.revision ?: downloadedAtMs,
            sourcePageUrl = sourcePageUrl,
            licenseId = licenseId,
            licenseUrl = licenseUrl,
            attribution = attribution,
            source = runCatching { ArtworkSource.valueOf(source) }.getOrNull(),
            status = if (exists) ArtworkLoadStatus.READY else ArtworkLoadStatus.CACHE_ERROR,
        )
    }
}

object ArtistArtworkPersistence {
    @Volatile private var instance: ArtistArtworkStore? = null

    fun from(context: Context): ArtistArtworkStore = instance ?: synchronized(this) {
        instance ?: RoomArtistArtworkStore(
            database = ArtistEnrichmentPersistence.database(context),
            context = context.applicationContext,
        ).also { instance = it }
    }
}
