package org.michimusic.mobile.artist

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MediaResult
import org.michimusic.data.repository.groupAlbumsFromTracks
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtworkEvidence
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkResolutionReport
import org.michimusic.mobile.artist.artwork.ArtworkRights
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.ArtworkSource
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.artist.artwork.RoomArtistArtworkStore
import org.michimusic.mobile.library.ArtistContextEpoch
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.library.ArtistScopedCollection
import org.michimusic.mobile.library.planArtistBatchCatalogue
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/**
 * R514-AUD04 / Gate D — Full end-to-end scanner lab (`S01–S10`) on real Android MediaStore:
 * Synthetic decodable FLAC + MP3 fixtures (verified by flac/ffprobe + SHA-256 manifest) ->
 * real `MediaStore.Audio.Media.EXTERNAL_CONTENT_URI` -> unmodified `LocalMediaRepository.fetchTracksResult()` ->
 * real `groupAlbumsFromTracks` -> real `planArtistBatchCatalogue` ->
 * shared `buildRealArtistBatchSources` -> real `LocalArtistTagProbe` ->
 * real `ArtistEnrichmentBatchCoordinator` -> Room v22 -> rescan / URI swap / repair / SHA-256 / cleanup.
 */
@RunWith(AndroidJUnit4::class)
class ArtistEnrichmentR514ScannerLabAndroidTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val testAssets get() = InstrumentationRegistry.getInstrumentation().context.assets
    private val runId = "r514_lab_${System.nanoTime()}"
    private val relativeFolder = "Music/$runId/"
    private lateinit var enrichDbName: String
    private lateinit var enrichDb: ArtistEnrichmentCacheDatabase
    private lateinit var localRepo: LocalMediaRepository
    private lateinit var store: RoomArtistEnrichmentSelectionStore
    private lateinit var artworkStore: RoomArtistArtworkStore
    private lateinit var artworkDir: File
    private val manifestHashes = mutableMapOf<String, String>()
    private val insertedUris = linkedMapOf<String, Uri>()
    private val fixtureNames = listOf(
        "local_verified_a.flac",
        "variant_plain.flac",
        "variant_accent.flac",
        "homonym_uk.flac",
        "homonym_us.flac",
        "multi_credit_id3.mp3",
    )

    @Before
    fun setup() {
        val perm = if (Build.VERSION.SDK_INT >= 33) {
            "android.permission.READ_MEDIA_AUDIO"
        } else {
            "android.permission.READ_EXTERNAL_STORAGE"
        }
        runCatching {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, perm)
        }
        if (Build.VERSION.SDK_INT <= 29) {
            runCatching {
                InstrumentationRegistry.getInstrumentation().uiAutomation
                    .grantRuntimePermission(context.packageName, "android.permission.WRITE_EXTERNAL_STORAGE")
            }
        }

        enrichDbName = "r514-enrich-${System.nanoTime()}.db"
        artworkDir = File(context.filesDir, "artist-artwork").apply { mkdirs() }
        enrichDb = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, enrichDbName)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        localRepo = LocalMediaRepository(context)
        store = RoomArtistEnrichmentSelectionStore(enrichDb)
        artworkStore = RoomArtistArtworkStore(enrichDb, context)

        val manifestText = testAssets.open("r514_scanner_lab/manifest.json").bufferedReader().readText()
        val entries = Json.parseToJsonElement(manifestText).jsonObject["fixtures"]!!.jsonArray
        for (item in entries) {
            val obj = item.jsonObject
            manifestHashes[obj["file"]!!.jsonPrimitive.content] = obj["sha256"]!!.jsonPrimitive.content
        }

        for (name in fixtureNames) {
            val mime = if (name.endsWith(".flac")) "audio/flac" else "audio/mpeg"
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.MIME_TYPE, mime)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Audio.Media.RELATIVE_PATH, relativeFolder)
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to insert synthetic MediaStore fixture $name")
            insertedUris[name] = uri
            context.contentResolver.openOutputStream(uri, "rwt")?.use { out ->
                testAssets.open("r514_scanner_lab/$name").use { input -> input.copyTo(out) }
            } ?: error("Failed to open OutputStream for $uri")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                context.contentResolver.update(uri, publish, null, null)
            }
        }
    }

    @After
    fun teardown() {
        for (uri in insertedUris.values) {
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
        insertedUris.clear()
        if (::enrichDb.isInitialized) enrichDb.close()
        context.deleteDatabase(enrichDbName)
        if (::artworkDir.isInitialized) {
            artworkDir.listFiles()?.filter { it.name.startsWith("r514_lab_${runId}_") }?.forEach { it.delete() }
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun readUriBytes(uri: Uri): ByteArray =
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Unable to read MediaStore URI $uri")

    private fun verifyAllMediaStoreHashes(exclude: Set<String> = emptySet()) {
        for (name in fixtureNames) {
            if (name in exclude) continue
            val uri = insertedUris[name] ?: error("Missing URI for $name")
            val actualHash = sha256(readUriBytes(uri))
            assertEquals("SHA-256 mismatch on MediaStore fixture $name", manifestHashes[name], actualHash)
        }
    }

    private fun mediaStoreIdSet(): Set<String> =
        insertedUris.values.mapNotNull { it.lastPathSegment?.let { id -> "local_$id" } }.toSet()

    private suspend fun waitForIndexedLabTracks(expectedCount: Int): List<Track> {
        val targetIds = mediaStoreIdSet()
        val deadline = System.currentTimeMillis() + 8_000L
        var last = emptyList<Track>()
        while (System.currentTimeMillis() < deadline) {
            val res = localRepo.fetchTracksResult()
            if (res is MediaResult.Success) {
                last = res.data.filter { it.id in targetIds || it.filepath in insertedUris.values.map(Uri::toString) }
                if (last.size == expectedCount) return last
            }
            delay(250L)
        }
        return last
    }

    private suspend fun scanAndBuildSources(
        libraryId: String,
        expectedCount: Int,
    ): Pair<List<Track>, List<ArtistBatchSourceContext>> {
        val tracks = waitForIndexedLabTracks(expectedCount)
        assertEquals("Expected $expectedCount indexed lab tracks via LocalMediaRepository", expectedCount, tracks.size)
        val albums = groupAlbumsFromTracks(tracks)
        val scoped = ArtistScopedCollection(
            ready = true,
            albums = albums,
            identityLibraryId = libraryId,
            scope = LibraryScope.One(libraryId),
        )
        val epoch = ArtistContextEpoch(runId, 1L, 1L, 1L)
        val planning = planArtistBatchCatalogue(scoped, ArtistIdentityMemberships(true, emptyMap()), epoch)
        val plan = when (planning) {
            is ArtistBatchPlanning.Ready -> planning.plan
            is ArtistBatchPlanning.Paged -> planning.pages.first()
            else -> error("Unexpected planning state: $planning")
        }
        val pages = when (planning) {
            is ArtistBatchPlanning.Ready -> listOf(planning.plan)
            is ArtistBatchPlanning.Paged -> planning.pages
            else -> emptyList()
        }
        return tracks to buildRealArtistBatchSources(plan, pages, scoped)
    }

    private fun makeFakeGateway(): ArtistEnrichmentGateway = object : ArtistEnrichmentGateway {
        override suspend fun findCandidates(localCredit: String): List<ArtistLookupCandidate> = when (localCredit) {
            "R514 Alpha Band" -> listOf(ArtistLookupCandidate("00001111-0000-4000-8000-000000001111", "R514 Alpha Band"))
            "Cafe R514", "Café R514" -> listOf(ArtistLookupCandidate("00002222-0000-4000-8000-000000002222", "Café R514"))
            "R514 Mirage" -> listOf(
                ArtistLookupCandidate("00003333-0000-4000-8000-000000003331", "R514 Mirage", "UK band", "Group", "GB"),
                ArtistLookupCandidate("00003333-0000-4000-8000-000000003332", "R514 Mirage", "US band", "Group", "US"),
            )
            "R514 Synth Duo" -> listOf(ArtistLookupCandidate("00005555-0000-4000-8000-000000005555", "R514 Synth Duo"))
            "R514 Replacement" -> listOf(ArtistLookupCandidate("00004444-0000-4000-8000-000000004444", "R514 Replacement"))
            else -> emptyList()
        }
        override suspend fun confirmedProfile(mbid: String) = confirmedProfile(mbid, ArtistProfileFetchStages())
        override suspend fun confirmedProfile(mbid: String, stages: ArtistProfileFetchStages) =
            ArtistExternalProfile(
                mbid = mbid,
                name = "Profile $mbid",
                biography = "Synthetic verified biography for $mbid.",
                biographySourceUrl = "https://en.wikipedia.org/wiki/Test_$mbid",
                biographyOutcome = ArtistMetadataOutcome.SUCCESS,
                wikidataQid = "Q${mbid.take(4)}",
            )
    }

    private fun makeArtworkRunner(counter: AtomicInteger) =
        ArtistBatchSlotArtworkRunner { anchor, _, requested, _, _, validate ->
            validate()
            counter.incrementAndGet()
            val saved = mutableMapOf<ArtworkSlot, ArtistArtworkSelection>()
            for (slot in requested) {
                val img = File(artworkDir, "r514_lab_${runId}_${anchor.confirmedMbid}_${slot.name}.png").apply {
                    writeBytes(
                        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4) +
                            "${anchor.confirmedMbid}:${slot.name}".toByteArray(),
                    )
                }
                val rel = "artist-artwork/${img.name}"
                val hash = sha256(img.readBytes())
                val cand = ArtistArtworkCandidate(
                    ArtworkSource.COMMONS_P18, "commons:lab:${anchor.confirmedMbid}:$slot", anchor.confirmedMbid,
                    anchor.verifiedQid, "https://commons.wikimedia.org/wiki/File:Lab.png",
                    "https://upload.wikimedia.org/Lab.png", 600, 600, "image/png",
                    "CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/", "Lab", "Lab",
                    ArtworkEvidence.VERIFIED_QID_REFERENCE, ArtworkRights.VERIFIED_ALLOWED, rel, hash,
                )
                saved[slot] = artworkStore.save(
                    anchor, cand, slot, DownloadedArtwork(rel, hash, 600, 600, "image/png"),
                    ArtworkFocus(), manuallyChosen = false,
                )
            }
            ArtworkResolutionReport(ArtworkLoadStatus.READY, emptyList(), saved.mapValues { it.value.assetId }, saved)
        }

    private suspend fun triggerMediaRescan(uri: Uri) {
        val path = context.contentResolver.query(
            uri,
            arrayOf(MediaStore.Audio.Media.DATA),
            null,
            null,
            null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: return
        val done = CompletableDeferred<Unit>()
        MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, _ ->
            done.complete(Unit)
        }
        withTimeoutOrNull(5_000L) { done.await() }
    }

    @Test
    fun s01_to_s10_fullRealMediaStoreScannerLabEndToEnd() = runBlocking {
        // S01: Verify every fixture uploaded to MediaStore matches manifest SHA-256 byte-for-byte.
        assertEquals(6, insertedUris.size)
        verifyAllMediaStoreHashes()

        // S02 + S04: Real MediaStore -> LocalMediaRepository -> groupAlbumsFromTracks -> planArtistBatchCatalogue -> buildRealArtistBatchSources -> LocalArtistTagProbe.
        val libId = "lab-lib-$runId"
        val (tracksBefore, rawSources) = scanAndBuildSources(libId, expectedCount = 6)
        assertTrue("Expected scanned sources >= 5, got ${rawSources.size}", rawSources.size >= 5)

        // S03: Append unowned and read-only sources and verify coordinator blocks them cleanly.
        val sourcesWithGuards = rawSources + listOf(
            ArtistBatchSourceContext(null, "Unowned Artist", listOf("ua1"), setOf("U"), listOf("ut1"), setOf("UT"), hasVerifiedLocalOwner = false),
            ArtistBatchSourceContext(libId, "ReadOnly Artist", listOf("ro1"), setOf("RO"), listOf("rot1"), setOf("ROT"), hasVerifiedLocalOwner = true, sourceReadOnly = true),
        )

        val artCalls = AtomicInteger(0)
        val coord = ArtistEnrichmentBatchCoordinator(
            database = enrichDb,
            selectionStore = store,
            artworkStore = artworkStore,
            gatewayProvider = ::makeFakeGateway,
            artworkSlotRunnerProvider = { makeArtworkRunner(artCalls) },
            tagProbeProvider = { LocalArtistTagProbe(context) },
            verifySelection = { sel ->
                val p = sel.localImagePath
                val f = when {
                    p.isNullOrBlank() -> null
                    File(p).isAbsolute -> File(p)
                    else -> File(context.filesDir, p)
                }
                if (f != null && f.exists() && f.length() > 0L) sel
                else sel.copy(status = ArtworkLoadStatus.CACHE_ERROR, localImagePath = null)
            },
            networkPermitted = { true },
            storageAvailable = { true },
        )

        // S05: Run INTELLIGENT mode using real LocalArtistTagProbe over content://media/ URIs.
        val awaiting = coord.startSession(
            scopeKey = "one:$libId",
            mode = ArtistEnrichmentRunMode.INTELLIGENT,
            permissions = ArtistEnrichmentPermissions(
                allowIdentifyPending = true,
                allowSendTitlesForDisambiguation = true,
                allowBiography = true,
                allowPortrait = true,
                allowHero = false,
            ),
            sources = sourcesWithGuards,
        )
        assertTrue(
            "Unowned & read-only credits MUST be blocked",
            awaiting.units.filter { it.displayName in setOf("Unowned Artist", "ReadOnly Artist") }
                .all { it.classification == ArtistIdentityResolutionClass.BLOQUEADA },
        )
        val alphaProposal = awaiting.reliableProposals.firstOrNull {
            it.proposedMbid == "00001111-0000-4000-8000-000000001111"
        }
        assertNotNull("FLAC embedded MBID must produce reliable proposal for Alpha Band", alphaProposal)
        val synthProposal = awaiting.reliableProposals.firstOrNull {
            it.proposedMbid == "00005555-0000-4000-8000-000000005555"
        }
        assertNotNull("MP3 ID3v2.4 embedded MBID must produce reliable proposal for Synth Duo", synthProposal)

        // S04: Variant FLAC credits sharing same embedded MBID group cleanly; homonym Mirage stays unmerged.
        val cafeGroup = awaiting.reliableProposals.firstOrNull {
            it.proposedMbid == "00002222-0000-4000-8000-000000002222"
        }
        assertNotNull("Variant FLAC credits should group into one proposal", cafeGroup)
        assertTrue(cafeGroup!!.credits.containsAll(listOf("Cafe R514", "Café R514")))
        val mirageProposals = awaiting.reliableProposals.filter { it.displayName.contains("Mirage") }
        assertTrue("Ambiguous homonym R514 Mirage must NOT become a reliable auto-merge", mirageProposals.isEmpty())

        val approved = coord.approveProposals(awaiting.sessionId!!, awaiting.reliableProposals.map { it.unitId }.toSet())
        assertTrue(approved.confirmedUnits.any { it.proposedMbid == "00001111-0000-4000-8000-000000001111" })

        // S06: Rescan unchanged MediaStore directory -> exact same track count, zero duplicates.
        val (tracksRescan, _) = scanAndBuildSources(libId, expectedCount = 6)
        assertEquals(tracksBefore.map { it.id }.toSet(), tracksRescan.map { it.id }.toSet())

        // S08: Delete ONLY cached artwork PNG for Alpha Band, run REPAIR -> restored, audio hashes intact!
        val alphaArtFile = File(artworkDir, "r514_lab_${runId}_00001111-0000-4000-8000-000000001111_ARTIST_THUMB.png")
        assertTrue(alphaArtFile.exists())
        alphaArtFile.delete()
        assertFalse(alphaArtFile.exists())
        val callsBeforeRepair = artCalls.get()
        val repaired = coord.startSession(
            scopeKey = "one:$libId",
            mode = ArtistEnrichmentRunMode.REPAIR,
            permissions = ArtistEnrichmentPermissions(allowIdentifyPending = false, allowBiography = false, allowPortrait = true, allowHero = false),
            sources = listOf(rawSources.first { it.literalCredit == "R514 Alpha Band" }),
        )
        assertTrue("REPAIR must invoke artwork runner when cached file missing", artCalls.get() > callsBeforeRepair)
        assertTrue("REPAIR must restore cached artwork file", alphaArtFile.exists())
        assertEquals(ArtistEnrichmentFieldStatus.READY, repaired.units.single().portraitStatus)
        verifyAllMediaStoreHashes()

        // S07: Overwrite ONLY local_verified_a.flac's exact MediaStore URI with swap_replacement.flac (different artist & MBID).
        val swapUri = insertedUris["local_verified_a.flac"]!!
        context.contentResolver.openOutputStream(swapUri, "rwt")?.use { out ->
            testAssets.open("r514_scanner_lab/swap_replacement.flac").use { input -> input.copyTo(out) }
        } ?: error("Failed to overwrite swapUri")
        assertNotEquals(manifestHashes["local_verified_a.flac"], sha256(readUriBytes(swapUri)))
        triggerMediaRescan(swapUri)
        val probeReview = LocalArtistTagProbe(context).inspect(listOf(swapUri.toString()))
        assertTrue(
            "LocalArtistTagProbe must read new replacement artist MBID on swapped URI",
            probeReview.artistMbids.contains("00004444-0000-4000-8000-000000004444"),
        )
        // S09: All other 5 MediaStore files match original manifest SHA-256 byte-for-byte!
        verifyAllMediaStoreHashes(exclude = setOf("local_verified_a.flac"))

        // S10: Delete all 6 synthetic URIs from MediaStore and rescan using a fresh repository instance (bypassing in-memory TTL cache) -> 0 lab tracks left!
        val deletedIds = mediaStoreIdSet()
        for (uri in insertedUris.values) {
            context.contentResolver.delete(uri, null, null)
        }
        insertedUris.clear()
        val afterDelete = LocalMediaRepository(context).fetchTracksResult()
        assertTrue(afterDelete is MediaResult.Success)
        val remaining = (afterDelete as MediaResult.Success).data.filter { it.id in deletedIds }
        assertEquals("Zero lab tracks must remain after deleting fixtures", 0, remaining.size)
    }
}
