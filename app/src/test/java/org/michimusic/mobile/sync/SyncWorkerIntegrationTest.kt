package org.michimusic.mobile.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.michimusic.core.models.ApprovedSyncPlanRepository
import org.michimusic.core.models.SyncItemAction
import org.michimusic.core.models.SyncItemDecision
import org.michimusic.core.models.TransferCheckpointRepository
import org.michimusic.core.models.TransferLifecycleState
import org.michimusic.data.cache.ApprovedSyncPlanDao
import org.michimusic.data.cache.ApprovedSyncPlanEntity
import org.michimusic.data.cache.LibraryDao
import org.michimusic.data.cache.LibraryMembershipDao
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.PlaylistDao
import org.michimusic.data.cache.TrackDao
import org.michimusic.data.cache.TrackIdentityDao
import org.michimusic.data.cache.TrackLocationDao
import org.michimusic.data.cache.TransferCheckpointDao
import org.michimusic.data.repository.DefaultMusicLibraryRepository
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.data.repository.RoomApprovedSyncPlanRepository
import org.michimusic.data.repository.RoomTransferCheckpointRepository
import org.michimusic.link.LinkClient
import org.michimusic.link.PairedDevice
import org.michimusic.link.PairedDeviceRegistry
import org.michimusic.link.dto.ManifestTrackDto
import org.michimusic.link.dto.SyncManifestDto
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class SyncWorkerIntegrationTest {

    private lateinit var context: Context
    private lateinit var db: MichiDatabase
    private lateinit var mockPairedRegistry: PairedDeviceRegistry
    private lateinit var mockClient: LinkClient
    private val json = Json { ignoreUnknownKeys = true }

    private val testDeviceId = "server_node_integration"
    private val testDeviceToken = "token_secret_12345"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()

        // 1. In-memory Room database
        db = Room.inMemoryDatabaseBuilder(context, MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        org.robolectric.shadows.ShadowStatFs.registerStats(
            context.filesDir.absolutePath,
            1_000_000,
            1_000_000,
            1_000_000
        )

        mockPairedRegistry = mockk(relaxed = true)
        val pairedDevice = PairedDevice(
            deviceId = testDeviceId,
            deviceName = "Production Desktop Node",
            deviceToken = testDeviceToken,
            lastUrl = "http://127.0.0.1:8400",
            isRevoked = false,
        )
        every { mockPairedRegistry.getAuthorizedDevice(testDeviceId) } returns pairedDevice

        val musicLibraryRepo = DefaultMusicLibraryRepository(
            libraryDao = db.libraryDao(),
            identityDao = db.trackIdentityDao(),
            locationDao = db.trackLocationDao(),
            membershipDao = db.libraryMembershipDao(),
        )

        val approvedPlanRepo = RoomApprovedSyncPlanRepository(db.approvedSyncPlanDao())
        val checkpointRepo = RoomTransferCheckpointRepository(db.transferCheckpointDao())

        // 2. Setup Koin test context
        stopKoin()
        startKoin {
            modules(
                module {
                    single<MichiDatabase> { db }
                    single<TrackDao> { db.trackDao() }
                    single<PlaylistDao> { db.playlistDao() }
                    single<LibraryDao> { db.libraryDao() }
                    single<TrackIdentityDao> { db.trackIdentityDao() }
                    single<TrackLocationDao> { db.trackLocationDao() }
                    single<LibraryMembershipDao> { db.libraryMembershipDao() }
                    single<ApprovedSyncPlanDao> { db.approvedSyncPlanDao() }
                    single<TransferCheckpointDao> { db.transferCheckpointDao() }
                    single<PairedDeviceRegistry> { mockPairedRegistry }
                    single<MusicLibraryRepository> { musicLibraryRepo }
                    single<ApprovedSyncPlanRepository> { approvedPlanRepo }
                    single<TransferCheckpointRepository> { checkpointRepo }
                }
            )
        }

        // 3. Mock LinkClient responding to manifest and stream requests
        mockClient = mockk(relaxed = true)
        every { mockClient.deviceToken } returns testDeviceToken

        SyncWorker.clientFactory = { _, _, _ -> mockClient }
    }

    @After
    fun tearDown() {
        SyncWorker.clientFactory = null
        stopKoin()
        db.close()
    }

    @Test
    fun syncWorker_executesAuthoritativePlan_downloadsOnlyAuthorized2TracksOutOf100() = runBlocking {
        // Manifest containing 100 tracks
        val manifestTracks = (1..100).map { i ->
            ManifestTrackDto(
                trackId = "trk_$i",
                title = "Title $i",
                artist = "Artist $i",
                album = "Album $i",
                duration = 180,
                size = 1000L,
                format = "mp3",
                checksum = "",
            )
        }

        coEvery { mockClient.fetchSyncManifest(testDeviceId) } returns Result.success(
            SyncManifestDto(
                version = 1,
                tracks = manifestTracks,
                manifestId = "sha_manifest_100",
            )
        )

        // Stream simulation writing actual dummy bytes to disk
        coEvery {
            mockClient.streamTrackRange(
                trackId = any(),
                outputStream = any(),
                startBytes = any(),
                expectedEtag = any(),
                bufferSize = any(),
                onProgress = any(),
            )
        } answers {
            val stream = secondArg<OutputStream>()
            val onProg = arg<((Long, Long?) -> Unit)?>(5)
            val bytes = ByteArray(1000) { 0x42 }
            stream.write(bytes)
            onProg?.invoke(1000L, 1000L)
            Result.success(
                org.michimusic.link.StreamRangeResult(
                    bytesRead = 1000L,
                    statusCode = 200,
                    isPartialContent = false,
                    etag = "etag_test",
                )
            )
        }

        // Authorize ONLY trk_7 and trk_42 in the approved plan
        val approvedDecisions = listOf(
            SyncItemDecision(
                trackId = "trk_7",
                title = "Title 7",
                artist = "Artist 7",
                album = "Album 7",
                action = SyncItemAction.DOWNLOAD,
                sourceSizeBytes = 1000L,
                estimatedDownloadBytes = 1000L,
            ),
            SyncItemDecision(
                trackId = "trk_42",
                title = "Title 42",
                artist = "Artist 42",
                album = "Album 42",
                action = SyncItemAction.DOWNLOAD,
                sourceSizeBytes = 1000L,
                estimatedDownloadBytes = 1000L,
            ),
            SyncItemDecision(
                trackId = "trk_99",
                title = "Title 99",
                artist = "Artist 99",
                album = "Album 99",
                action = SyncItemAction.SKIP_ALREADY_EXISTS,
                sourceSizeBytes = 1000L,
                estimatedDownloadBytes = 0L,
            ),
        )

        val planId = "plan_test_100_tracks"
        val planEntity = ApprovedSyncPlanEntity(
            planId = planId,
            endpointId = testDeviceId,
            endpointName = "Production Desktop Node",
            scope = "FULL_LIBRARY",
            selectionJson = "{}",
            deliveryChoiceJson = "{}",
            itemsJson = json.encodeToString(approvedDecisions),
            manifestVersion = 1,
            manifestChecksum = "sha_manifest_100",
            totalSelectedTracks = 3,
            tracksToDownloadCount = 2,
            totalDownloadBytes = 2000L,
            status = "READY",
            executionState = TransferLifecycleState.QUEUED.name,
            createdAt = System.currentTimeMillis(),
        )
        db.approvedSyncPlanDao().insertPlan(planEntity)

        // Build and execute SyncWorker with WorkManager testing framework
        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planId,
                    expectedBytes = 2000L,
                )
            )
            .build()

        val workResult = worker.doWork()

        // 1. Verify Worker success and counts
        assertTrue("SyncWorker must return Result.Success, but returned $workResult", workResult is ListenableWorker.Result.Success)
        val output = (workResult as ListenableWorker.Result.Success).outputData
        assertEquals(2, output.getInt(SyncWorker.RESULT_DOWNLOADED, -1))
        assertEquals(0, output.getInt(SyncWorker.RESULT_ERROR, -1))

        // 2. Verify Room database state: exactly 2 downloaded tracks
        val downloadedTracks = db.trackDao().getDownloadedTracks().first()
        assertEquals(2, downloadedTracks.size)
        assertEquals(setOf("trk_7", "trk_42"), downloadedTracks.map { it.id }.toSet())

        // 3. Multi-Library domain identity and location registration
        val identity7 = db.trackIdentityDao().getTrackIdentity("trk_7")
        assertNotNull("trk_7 must be registered in track_identities", identity7)
        assertEquals("Title 7", identity7?.title)

        val identity42 = db.trackIdentityDao().getTrackIdentity("trk_42")
        assertNotNull("trk_42 must be registered in track_identities", identity42)
        assertEquals("Title 42", identity42?.title)

        // 4. Verify unauthorized tracks from the 100-track manifest were NEVER downloaded or registered
        assertNull("trk_1 was not authorized and must not exist in track_identities", db.trackIdentityDao().getTrackIdentity("trk_1"))
        assertNull("trk_50 was not authorized and must not exist in track_identities", db.trackIdentityDao().getTrackIdentity("trk_50"))

        // 5. Verify CAS state transition from QUEUED -> TRANSFERRING -> COMPLETED
        val updatedPlan = db.approvedSyncPlanDao().getPlan(planId)
        assertNotNull("Plan must exist in database", updatedPlan)
        assertEquals(TransferLifecycleState.COMPLETED.name, updatedPlan?.executionState)
    }

    @Test
    fun syncWorker_failsClosedImmediately_whenPlanAlreadyClaimedByAnotherWorker() = runBlocking {
        val planId = "plan_claimed_concurrent"
        val approvedDecisions = listOf(
            SyncItemDecision(
                trackId = "trk_concurrent",
                title = "Concurrent Track",
                artist = "Artist",
                album = "Album",
                action = SyncItemAction.DOWNLOAD,
                sourceSizeBytes = 1000L,
                estimatedDownloadBytes = 1000L,
            )
        )

        // Insert plan already in TRANSFERRING state (simulating a concurrent worker that won the CAS race)
        val planEntity = ApprovedSyncPlanEntity(
            planId = planId,
            endpointId = testDeviceId,
            endpointName = "Production Desktop Node",
            scope = "FULL_LIBRARY",
            selectionJson = "{}",
            deliveryChoiceJson = "{}",
            itemsJson = json.encodeToString(approvedDecisions),
            manifestVersion = 1,
            manifestChecksum = "sha_concurrent",
            totalSelectedTracks = 1,
            tracksToDownloadCount = 1,
            totalDownloadBytes = 1000L,
            status = "READY",
            executionState = TransferLifecycleState.TRANSFERRING.name, // Already claimed!
            createdAt = System.currentTimeMillis(),
        )
        db.approvedSyncPlanDao().insertPlan(planEntity)

        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planId,
                    expectedBytes = 1000L,
                )
            )
            .build()

        val workResult = worker.doWork()

        // Must fail closed immediately
        assertTrue("SyncWorker must return Result.Failure, but returned $workResult", workResult is ListenableWorker.Result.Failure)
        val output = (workResult as ListenableWorker.Result.Failure).outputData
        assertEquals(0, output.getInt(SyncWorker.RESULT_DOWNLOADED, -1))
        assertEquals(1, output.getInt(SyncWorker.RESULT_ERROR, -1))

        // Ensure 0 downloaded tracks and no side effects in database
        val downloaded = db.trackDao().getDownloadedTracks().first()
        assertTrue("No tracks must be downloaded", downloaded.isEmpty())
        assertNull(db.trackIdentityDao().getTrackIdentity("trk_concurrent"))
    }

    @Test
    fun syncWorker_resumesPartialTrack_whenEstimatedDownloadBytesIsLessThanSourceSize() = runBlocking {
        val trackId = "trk_partial_resume"
        // A69-02 case B: the legacy /download protocol publishes no revision
        // validator, so a resume is only legitimate when the manifest declares the
        // digest of the finished file. Without it the manager must restart from
        // zero rather than concatenate bytes nobody vouched for.
        val firstHalf = ByteArray(1000) { 0x41 }
        val secondHalf = ByteArray(1000) { 0x42 }
        val resumeDigest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(firstHalf + secondHalf)
            .joinToString("") { "%02x".format(it) }
        val manifestTracks = listOf(
            ManifestTrackDto(
                trackId = trackId,
                title = "Partial Track",
                artist = "Artist",
                album = "Album",
                duration = 200,
                size = 2000L, // Total file size is 2000 bytes
                format = "mp3",
                checksum = resumeDigest,
            )
        )

        coEvery { mockClient.fetchSyncManifest(testDeviceId) } returns Result.success(
            SyncManifestDto(
                version = 1,
                tracks = manifestTracks,
                manifestId = "sha_partial",
            )
        )

        // Ensure synced_music dir exists and prepare .part file with 1000 bytes bound to plan_partial_resume
        val syncedMusicDir = File(context.filesDir, "synced_music").also { it.mkdirs() }
        val safeDev = testDeviceId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "device" }
        val destLibId = "lib_synced_$safeDev"
        val safeLib = destLibId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "lib" }
        val safeTrack = trackId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "track" }
        val partFile = File(syncedMusicDir, "${safeDev}_${safeLib}_${safeTrack}.mp3_plan_partial_resume.part")
        partFile.writeBytes(firstHalf)

        // Mock streamTrackRange resuming at offset 1000L
        coEvery {
            mockClient.streamTrackRange(
                trackId = trackId,
                outputStream = any(),
                startBytes = 1000L,
                expectedEtag = any(),
                bufferSize = any(),
                onProgress = any(),
            )
        } answers {
            val stream = secondArg<OutputStream>()
            val onProg = arg<((Long, Long?) -> Unit)?>(5)
            stream.write(secondHalf)
            onProg?.invoke(2000L, 2000L)
            Result.success(
                org.michimusic.link.StreamRangeResult(
                    bytesRead = 1000L,
                    statusCode = 206,
                    isPartialContent = true,
                    etag = "etag_partial",
                )
            )
        }

        // Decision specifies RESUME_PARTIAL with sourceSizeBytes = 2000L and estimatedDownloadBytes = 1000L
        val approvedDecisions = listOf(
            SyncItemDecision(
                trackId = trackId,
                title = "Partial Track",
                artist = "Artist",
                album = "Album",
                action = SyncItemAction.RESUME_PARTIAL,
                sourceSizeBytes = 2000L,
                estimatedDownloadBytes = 1000L,
            )
        )

        val planId = "plan_partial_resume"
        val planEntity = ApprovedSyncPlanEntity(
            planId = planId,
            endpointId = testDeviceId,
            endpointName = "Production Desktop Node",
            scope = "FULL_LIBRARY",
            selectionJson = "{}",
            deliveryChoiceJson = "{}",
            itemsJson = json.encodeToString(approvedDecisions),
            manifestVersion = 1,
            manifestChecksum = "sha_partial",
            totalSelectedTracks = 1,
            tracksToDownloadCount = 1,
            totalDownloadBytes = 1000L,
            status = "READY",
            executionState = TransferLifecycleState.QUEUED.name,
            createdAt = System.currentTimeMillis(),
        )
        db.approvedSyncPlanDao().insertPlan(planEntity)

        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planId,
                    expectedBytes = 1000L,
                )
            )
            .build()

        val workResult = worker.doWork()

        assertTrue("SyncWorker must succeed for RESUME_PARTIAL, but returned $workResult", workResult is ListenableWorker.Result.Success)
        val output = (workResult as ListenableWorker.Result.Success).outputData
        assertEquals(1, output.getInt(SyncWorker.RESULT_DOWNLOADED, -1))
        assertEquals(0, output.getInt(SyncWorker.RESULT_ERROR, -1))

        // Verify the track is registered in DB
        val downloaded = db.trackDao().getDownloadedTracks().first()
        assertEquals(1, downloaded.size)
        assertEquals(trackId, downloaded.first().id)

        // Verify final file size is 2000 bytes (1000 pre-existing + 1000 resumed)
        val finalFile = File(downloaded.first().filepath)
        assertTrue("Final file must exist", finalFile.exists())
        assertEquals(2000L, finalFile.length())
    }

    @Test
    fun syncWorker_trackRejectedBySize_neverProducesTotalSuccess() = runBlocking {
        // P0 Decisive Test: Una pista rechazada por tamaño nunca produce éxito total
        val manifestTracks = listOf(
            ManifestTrackDto(
                trackId = "trk_budget_ok",
                title = "OK Track",
                artist = "Artist",
                album = "Album",
                duration = 100,
                size = 1000L,
                format = "mp3",
                checksum = "",
            ),
            ManifestTrackDto(
                trackId = "trk_budget_exceeded",
                title = "Exceeded Track",
                artist = "Artist",
                album = "Album",
                duration = 500,
                size = 999999L, // Exceeds approved budget!
                format = "mp3",
                checksum = "",
            ),
        )

        coEvery { mockClient.fetchSyncManifest(testDeviceId) } returns Result.success(
            SyncManifestDto(
                version = 1,
                tracks = manifestTracks,
                manifestId = "sha_manifest_budget",
            )
        )

        coEvery {
            mockClient.streamTrackRange(
                trackId = "trk_budget_ok",
                outputStream = any(),
                startBytes = any(),
                expectedEtag = any(),
                bufferSize = any(),
                onProgress = any(),
            )
        } answers {
            val stream = secondArg<OutputStream>()
            stream.write(ByteArray(1000) { 0x41 })
            Result.success(
                org.michimusic.link.StreamRangeResult(
                    bytesRead = 1000L,
                    statusCode = 200,
                    isPartialContent = false,
                    etag = "etag_ok",
                )
            )
        }

        val approvedDecisions = listOf(
            SyncItemDecision(
                trackId = "trk_budget_ok",
                title = "OK Track",
                artist = "Artist",
                album = "Album",
                action = SyncItemAction.DOWNLOAD,
                sourceSizeBytes = 1000L,
                estimatedDownloadBytes = 1000L,
            ),
            SyncItemDecision(
                trackId = "trk_budget_exceeded",
                title = "Exceeded Track",
                artist = "Artist",
                album = "Album",
                action = SyncItemAction.DOWNLOAD,
                sourceSizeBytes = 5000L,
                estimatedDownloadBytes = 5000L, // Approved max 5000, but manifest has 999999L
            ),
        )

        val planId = "plan_budget_rejection_test"
        val planEntity = ApprovedSyncPlanEntity(
            planId = planId,
            endpointId = testDeviceId,
            endpointName = "Production Desktop Node",
            scope = "FULL_LIBRARY",
            selectionJson = "{}",
            deliveryChoiceJson = "{}",
            itemsJson = json.encodeToString(approvedDecisions),
            manifestVersion = 1,
            manifestChecksum = "sha_manifest_budget",
            totalSelectedTracks = 2,
            tracksToDownloadCount = 2,
            totalDownloadBytes = 6000L,
            status = "READY",
            executionState = TransferLifecycleState.QUEUED.name,
            createdAt = System.currentTimeMillis(),
        )
        db.approvedSyncPlanDao().insertPlan(planEntity)

        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planId,
                    expectedBytes = 6000L,
                )
            )
            .build()

        val workResult = worker.doWork()

        // Decisive Assertion: Must NEVER produce total success (must be PARTIAL_SUCCESS with error count > 0)
        assertTrue("Worker must complete with partial success result, but returned $workResult", workResult is ListenableWorker.Result.Success)
        val output = (workResult as ListenableWorker.Result.Success).outputData
        assertEquals(1, output.getInt(SyncWorker.RESULT_DOWNLOADED, -1))
        assertEquals(1, output.getInt(SyncWorker.RESULT_ERROR, -1))

        // Plan lifecycle state in Room must be PARTIAL_SUCCESS, NEVER COMPLETED
        val planInDb = db.approvedSyncPlanDao().getPlan(planId)
        assertNotNull("Plan must exist", planInDb)
        assertEquals(TransferLifecycleState.PARTIAL_SUCCESS.name, planInDb?.executionState)
    }

    @Test
    fun syncWorker_twoPlansWithSameTrack_doNotShareOrExchangePartials() = runBlocking {
        // P0 Decisive Test: Dos planes con la misma pista no intercambian parciales
        val trackId = "trk_shared_isolation"
        val manifestTracks = listOf(
            ManifestTrackDto(
                trackId = trackId,
                title = "Shared Track",
                artist = "Artist",
                album = "Album",
                duration = 100,
                size = 2000L,
                format = "mp3",
                checksum = "",
            )
        )

        coEvery { mockClient.fetchSyncManifest(testDeviceId) } returns Result.success(
            SyncManifestDto(
                version = 1,
                tracks = manifestTracks,
                manifestId = "sha_shared",
            )
        )

        // Seed a .part file belonging to Plan A with byte pattern 0xAA (500 bytes)
        val syncedMusicDir = File(context.filesDir, "synced_music").also { it.mkdirs() }
        val safeDev = testDeviceId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "device" }
        val destLibId = "lib_synced_$safeDev"
        val safeLib = destLibId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "lib" }
        val safeTrack = trackId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "track" }

        val planAId = "plan_alpha"
        val planBId = "plan_beta"

        val partFilePlanA = File(syncedMusicDir, "${safeDev}_${safeLib}_${safeTrack}.mp3_${planAId}.part")
        partFilePlanA.writeBytes(ByteArray(500) { 0xAA.toByte() })

        // When Plan B executes, mockClient streamTrackRange must receive startBytes = 0L (NOT 500L from Plan A!)
        var capturedStartBytes: Long = -1L
        coEvery {
            mockClient.streamTrackRange(
                trackId = trackId,
                outputStream = any(),
                startBytes = any(),
                expectedEtag = any(),
                bufferSize = any(),
                onProgress = any(),
            )
        } answers {
            capturedStartBytes = thirdArg<Long>()
            val stream = secondArg<OutputStream>()
            stream.write(ByteArray(2000) { 0xBB.toByte() })
            Result.success(
                org.michimusic.link.StreamRangeResult(
                    bytesRead = 2000L,
                    statusCode = 200,
                    isPartialContent = false,
                    etag = "etag_beta",
                )
            )
        }

        val approvedDecisionsPlanB = listOf(
            SyncItemDecision(
                trackId = trackId,
                title = "Shared Track",
                artist = "Artist",
                album = "Album",
                action = SyncItemAction.DOWNLOAD,
                sourceSizeBytes = 2000L,
                estimatedDownloadBytes = 2000L,
            )
        )

        val planBEntity = ApprovedSyncPlanEntity(
            planId = planBId,
            endpointId = testDeviceId,
            endpointName = "Production Desktop Node",
            scope = "FULL_LIBRARY",
            selectionJson = "{}",
            deliveryChoiceJson = "{}",
            itemsJson = json.encodeToString(approvedDecisionsPlanB),
            manifestVersion = 1,
            manifestChecksum = "sha_shared",
            totalSelectedTracks = 1,
            tracksToDownloadCount = 1,
            totalDownloadBytes = 2000L,
            status = "READY",
            executionState = TransferLifecycleState.QUEUED.name,
            createdAt = System.currentTimeMillis(),
        )
        db.approvedSyncPlanDao().insertPlan(planBEntity)

        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planBId,
                    expectedBytes = 2000L,
                )
            )
            .build()

        val workResult = worker.doWork()

        assertTrue(workResult is ListenableWorker.Result.Success)
        // Decisive check: Plan B started from byte 0, ignoring Plan A's partial file
        assertEquals("Plan B must not adopt Plan A's partial offset", 0L, capturedStartBytes)
        // Plan A's partial file must still exist and be intact
        assertTrue("Plan A's partial file must not be modified or deleted by Plan B", partFilePlanA.exists())
        assertEquals(500L, partFilePlanA.length())
    }

    @Test
    fun syncWorker_sameTrackIdWithDifferentContentHash_isRejectedFailClosed() = runBlocking {
        // P1 Decisive Test: Mismo trackId con contenido distinto se rechaza
        val trackId = "trk_content_conflict"
        val manifestTracks = listOf(
            ManifestTrackDto(
                trackId = trackId,
                title = "Conflict Track",
                artist = "Artist",
                album = "Album",
                duration = 150,
                size = 1000L,
                format = "mp3",
                checksum = "sha256_incoming_NEW",
            )
        )

        // Seed existing track identity in Room with a conflicting content hash
        db.trackIdentityDao().insertIdentity(
            org.michimusic.data.cache.TrackIdentityEntity(
                trackId = trackId,
                title = "Old Title",
                artist = "Old Artist",
                album = "Old Album",
                durationMs = 150000L,
                contentHash = "sha256_existing_OLD",
            )
        )

        coEvery { mockClient.fetchSyncManifest(testDeviceId) } returns Result.success(
            SyncManifestDto(
                version = 1,
                tracks = manifestTracks,
                manifestId = "sha_conflict",
            )
        )

        coEvery {
            mockClient.streamTrackRange(
                trackId = trackId,
                outputStream = any(),
                startBytes = any(),
                expectedEtag = any(),
                bufferSize = any(),
                onProgress = any(),
            )
        } answers {
            val stream = secondArg<OutputStream>()
            stream.write(ByteArray(1000) { 0x41 })
            Result.success(
                org.michimusic.link.StreamRangeResult(
                    bytesRead = 1000L,
                    statusCode = 200,
                    isPartialContent = false,
                    etag = "etag_incoming",
                )
            )
        }

        val approvedDecisions = listOf(
            SyncItemDecision(
                trackId = trackId,
                title = "Conflict Track",
                artist = "Artist",
                album = "Album",
                action = SyncItemAction.DOWNLOAD,
                sourceSizeBytes = 1000L,
                estimatedDownloadBytes = 1000L,
            )
        )

        val planId = "plan_content_conflict"
        val planEntity = ApprovedSyncPlanEntity(
            planId = planId,
            endpointId = testDeviceId,
            endpointName = "Production Desktop Node",
            scope = "FULL_LIBRARY",
            selectionJson = "{}",
            deliveryChoiceJson = "{}",
            itemsJson = json.encodeToString(approvedDecisions),
            manifestVersion = 1,
            manifestChecksum = "sha_conflict",
            totalSelectedTracks = 1,
            tracksToDownloadCount = 1,
            totalDownloadBytes = 1000L,
            status = "READY",
            executionState = TransferLifecycleState.QUEUED.name,
            createdAt = System.currentTimeMillis(),
        )
        db.approvedSyncPlanDao().insertPlan(planEntity)

        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planId,
                    expectedBytes = 1000L,
                )
            )
            .build()

        val workResult = worker.doWork()

        // Decisive check: Worker fails closed, reporting errors and 0 downloads
        assertTrue("SyncWorker must fail when content hash conflicts, but returned $workResult", workResult is ListenableWorker.Result.Failure)
        val output = (workResult as ListenableWorker.Result.Failure).outputData
        assertEquals(0, output.getInt(SyncWorker.RESULT_DOWNLOADED, -1))
        assertEquals(1, output.getInt(SyncWorker.RESULT_ERROR, -1))

        // Plan lifecycle in Room must be FAILED
        val planInDb = db.approvedSyncPlanDao().getPlan(planId)
        assertEquals(TransferLifecycleState.FAILED.name, planInDb?.executionState)
    }

    @Test
    fun syncWorker_restartsFromZero_whenTheLegacyManifestDeclaresNoChecksum() = runBlocking {
        // A69-02 case C: with no digest there is no authenticated prefix, so the
        // partial file must not be appended to. The whole file is requested again
        // and the final length has to be the file's, never part + file.
        val trackId = "trk_partial_no_digest"

        coEvery { mockClient.fetchSyncManifest(testDeviceId) } returns Result.success(
            SyncManifestDto(
                version = 1,
                tracks = listOf(
                    ManifestTrackDto(
                        trackId = trackId,
                        title = "No Digest Track",
                        artist = "Artist",
                        album = "Album",
                        duration = 200,
                        size = 2000L,
                        format = "mp3",
                        checksum = "",
                    )
                ),
                manifestId = "sha_partial_no_digest",
            )
        )

        val syncedMusicDir = File(context.filesDir, "synced_music").also { it.mkdirs() }
        val safeDev = testDeviceId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "device" }
        val destLibId = "lib_synced_$safeDev"
        val safeLib = destLibId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "lib" }
        val safeTrack = trackId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "track" }
        val planId = "plan_partial_no_digest"
        val partFile = File(syncedMusicDir, "${safeDev}_${safeLib}_${safeTrack}.mp3_${planId}.part")
        partFile.writeBytes(ByteArray(1000) { 0x41 })

        var requestedStartBytes = -1L
        coEvery {
            mockClient.streamTrackRange(
                trackId = trackId,
                outputStream = any(),
                startBytes = any(),
                expectedEtag = any(),
                bufferSize = any(),
                onProgress = any(),
            )
        } answers {
            requestedStartBytes = thirdArg<Long>()
            val stream = secondArg<OutputStream>()
            val onProg = arg<((Long, Long?) -> Unit)?>(5)
            stream.write(ByteArray(2000) { 0x43 })
            onProg?.invoke(2000L, 2000L)
            Result.success(
                org.michimusic.link.StreamRangeResult(
                    bytesRead = 2000L,
                    statusCode = 200,
                    isPartialContent = false,
                    etag = "etag_no_digest",
                )
            )
        }

        val approvedDecisions = listOf(
            SyncItemDecision(
                trackId = trackId,
                title = "No Digest Track",
                artist = "Artist",
                album = "Album",
                action = SyncItemAction.RESUME_PARTIAL,
                sourceSizeBytes = 2000L,
                estimatedDownloadBytes = 2000L,
            )
        )

        db.approvedSyncPlanDao().insertPlan(
            ApprovedSyncPlanEntity(
                planId = planId,
                endpointId = testDeviceId,
                endpointName = "Production Desktop Node",
                scope = "FULL_LIBRARY",
                selectionJson = "{}",
                deliveryChoiceJson = "{}",
                itemsJson = json.encodeToString(approvedDecisions),
                manifestVersion = 1,
                manifestChecksum = "sha_partial_no_digest",
                totalSelectedTracks = 1,
                tracksToDownloadCount = 1,
                totalDownloadBytes = 2000L,
                status = "READY",
                executionState = TransferLifecycleState.QUEUED.name,
                createdAt = System.currentTimeMillis(),
            )
        )

        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planId,
                    expectedBytes = 2000L,
                )
            )
            .build()

        val workResult = worker.doWork()

        assertTrue(
            "A digest-less legacy manifest must still transfer the whole file, but returned $workResult",
            workResult is ListenableWorker.Result.Success
        )
        assertEquals(
            "a checkpoint with no digest cannot authorise an append; the file must be asked for from zero",
            0L,
            requestedStartBytes,
        )
        val downloaded = db.trackDao().getDownloadedTracks().first()
        assertEquals(1, downloaded.size)
        val finalFile = File(downloaded.first().filepath)
        assertEquals("the partial bytes must not survive the restart", 2000L, finalFile.length())
    }

    @Test
    fun syncWorker_interruptedDownload_resumesRangeAndCompletesRoomRegistration() = runBlocking {
        // P1 Decisive Test: Interrupción después de inicio -> nuevo Worker -> reanudación de rango -> Room registration
        val trackId = "trk_e2e_resume"
        val totalBytes = 1000L
        val partialBytes = 400L
        val fullData = ByteArray(totalBytes.toInt()) { (it % 128).toByte() }

        val md = java.security.MessageDigest.getInstance("SHA-256")
        val expectedSha = md.digest(fullData).joinToString("") { "%02x".format(it) }

        val manifestTracks = listOf(
            ManifestTrackDto(
                trackId = trackId,
                title = "Resumable Track",
                artist = "Artist Resume",
                album = "Album Resume",
                duration = 180,
                size = totalBytes,
                format = "flac",
                checksum = expectedSha,
            )
        )

        coEvery { mockClient.fetchSyncManifest(testDeviceId) } returns Result.success(
            SyncManifestDto(
                version = 1,
                tracks = manifestTracks,
                manifestId = "sha_manifest_resume",
            )
        )

        val planId = "plan_e2e_resume"
        val destLibId = "lib_synced_${testDeviceId}"

        val musicDir = File(context.filesDir, "synced_music").also { it.mkdirs() }
        val (finalFile, tempFile) = org.michimusic.core.models.TransferFileIdentity.resolveFiles(
            musicDir = musicDir,
            remoteDeviceId = testDeviceId,
            destinationLibraryId = destLibId,
            trackId = trackId,
            format = "flac",
            planId = planId,
        )
        val transferKey = org.michimusic.core.models.TransferFileIdentity.buildTransferKey(
            remoteDeviceId = testDeviceId,
            destinationLibraryId = destLibId,
            trackId = trackId,
            planId = planId,
        )

        // Ensure clean state before Stage 1
        if (finalFile.exists()) finalFile.delete()
        if (tempFile.exists()) tempFile.delete()
        db.transferCheckpointDao().deleteCheckpoint(transferKey)

        val approvedDecisions = listOf(
            SyncItemDecision(
                trackId = trackId,
                title = "Resumable Track",
                artist = "Artist Resume",
                album = "Album Resume",
                action = SyncItemAction.DOWNLOAD,
                sourceSizeBytes = totalBytes,
                estimatedDownloadBytes = totalBytes,
            )
        )

        val planEntity = ApprovedSyncPlanEntity(
            planId = planId,
            endpointId = testDeviceId,
            endpointName = "Production Desktop Node",
            scope = "FULL_LIBRARY",
            selectionJson = "{}",
            deliveryChoiceJson = "{}",
            itemsJson = json.encodeToString(approvedDecisions),
            manifestVersion = 1,
            manifestChecksum = "sha_manifest_resume",
            totalSelectedTracks = 1,
            tracksToDownloadCount = 1,
            totalDownloadBytes = totalBytes,
            status = "READY",
            executionState = TransferLifecycleState.QUEUED.name,
            createdAt = System.currentTimeMillis(),
        )
        db.approvedSyncPlanDao().insertPlan(planEntity)

        // =========================================================================
        // STAGE 1: Genuine Worker 1 execution with network interruption mid-transfer
        // =========================================================================
        var stage1Called = false
        coEvery {
            mockClient.streamTrackRange(
                trackId = trackId,
                outputStream = any(),
                startBytes = 0L,
                expectedEtag = any(),
                bufferSize = any(),
                onProgress = any(),
            )
        } answers {
            stage1Called = true
            val stream = secondArg<OutputStream>()
            val onProg = arg<((Long, Long?) -> Unit)?>(5)
            // Stream writes first 400 bytes physically to disk
            stream.write(fullData.copyOfRange(0, partialBytes.toInt()))
            stream.flush()
            onProg?.invoke(partialBytes, totalBytes)
            // Simulate sudden network connection drop / socket reset
            Result.failure(java.io.IOException("Simulated network drop mid-transfer"))
        }

        val workerStage1 = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planId,
                    expectedBytes = totalBytes,
                )
            )
            .build()

        val stage1Result = workerStage1.doWork()
        assertTrue("Stage 1 was invoked", stage1Called)
        assertTrue("Stage 1 must request retry on transient network interruption, got $stage1Result", stage1Result is ListenableWorker.Result.Retry)

        // Stage 1 Invariant Verification:
        // 1. SyncWorker itself created the physical .part file on disk with exactly 400 bytes
        assertTrue(".part file must exist on disk after stage 1", tempFile.exists())
        assertEquals(partialBytes, tempFile.length())

        // 2. SyncWorker itself saved the persistent checkpoint in Room with 400 received bytes and 0 verified bytes
        val checkpointAfterStage1 = db.transferCheckpointDao().getCheckpoint(transferKey)
        assertNotNull("Checkpoint must have been written to Room by SyncWorker in Stage 1", checkpointAfterStage1)
        assertEquals(partialBytes, checkpointAfterStage1?.receivedBytes)
        assertEquals(0L, checkpointAfterStage1?.verifiedBytes)
        assertEquals(org.michimusic.core.models.TransferStatus.FAILED.name, checkpointAfterStage1?.transferState)

        // Plan lifecycle must be in RETRY_PENDING (transient network failure)
        val planAfterStage1 = db.approvedSyncPlanDao().getPlan(planId)
        assertEquals(TransferLifecycleState.RETRY_PENDING.name, planAfterStage1?.executionState)

        // 3. Final file must NOT exist yet and track must NOT be registered in Room
        assertFalse("Final file must not exist after Stage 1 failure", finalFile.exists())
        assertNull("TrackIdentity must not be registered after Stage 1 failure", db.trackIdentityDao().getTrackIdentity(trackId))

        // =========================================================================
        // STAGE 2: Second Worker instance executes with same plan and resumes transfer
        // =========================================================================
        var stage2StreamStartBytes: Long = -1L
        coEvery {
            mockClient.streamTrackRange(
                trackId = trackId,
                outputStream = any(),
                startBytes = any(),
                expectedEtag = any(),
                bufferSize = any(),
                onProgress = any(),
            )
        } answers {
            stage2StreamStartBytes = thirdArg<Long>()
            val stream = secondArg<OutputStream>()
            val remaining = fullData.copyOfRange(stage2StreamStartBytes.toInt(), fullData.size)
            stream.write(remaining)
            Result.success(
                org.michimusic.link.StreamRangeResult(
                    bytesRead = remaining.size.toLong(),
                    statusCode = 206,
                    isPartialContent = true,
                    etag = "etag_interrupted_123",
                )
            )
        }

        val workerStage2 = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planId,
                    expectedBytes = totalBytes,
                )
            )
            .build()

        val stage2Result = workerStage2.doWork()

        // Stage 2 Invariant Verification:
        // 1. Worker succeeds
        assertTrue("Stage 2 resumed worker must succeed, got $stage2Result", stage2Result is ListenableWorker.Result.Success)
        val output = (stage2Result as ListenableWorker.Result.Success).outputData
        assertEquals(1, output.getInt(SyncWorker.RESULT_DOWNLOADED, -1))
        assertEquals(0, output.getInt(SyncWorker.RESULT_ERROR, -1))

        // 2. Stream started precisely from partialBytes (400L) without restarting from 0L
        assertEquals(partialBytes, stage2StreamStartBytes)

        // 3. Final promoted file exists and has full length (1000L)
        assertTrue("Final file must exist", finalFile.exists())
        assertEquals(totalBytes, finalFile.length())
        assertFalse(".part file must be cleaned up upon promotion", tempFile.exists())

        // 4. Room Multi-Library registration completed atomically
        val trackIdentity = db.trackIdentityDao().getTrackIdentity(trackId)
        assertNotNull("TrackIdentity must be registered in Room", trackIdentity)
        assertEquals(expectedSha, trackIdentity?.contentHash)

        val locations = db.trackLocationDao().getLocationsForTrack(trackId)
        assertTrue("TrackLocation must be registered in Room", locations.any { it.uri == finalFile.absolutePath })

        // 5. Plan lifecycle in Room must be COMPLETED
        val planInDb = db.approvedSyncPlanDao().getPlan(planId)
        assertEquals(TransferLifecycleState.COMPLETED.name, planInDb?.executionState)
    }

    @Test
    fun syncWorker_terminalFailedPlan_failsClosedWithoutAutoRetry() = runBlocking {
        // P0 Invariant: A plan in FAILED terminal state must NEVER be automatically claimed or retried
        val planId = "plan_terminal_failed_test"
        val planEntity = ApprovedSyncPlanEntity(
            planId = planId,
            endpointId = testDeviceId,
            endpointName = "Production Desktop Node",
            scope = "FULL_LIBRARY",
            selectionJson = "{}",
            deliveryChoiceJson = "{}",
            itemsJson = "[]",
            manifestVersion = 1,
            manifestChecksum = "sha_test",
            totalSelectedTracks = 0,
            tracksToDownloadCount = 0,
            totalDownloadBytes = 0L,
            status = "FAILED",
            executionState = TransferLifecycleState.FAILED.name,
            createdAt = System.currentTimeMillis(),
        )
        db.approvedSyncPlanDao().insertPlan(planEntity)

        val worker = TestListenableWorkerBuilder<SyncWorker>(context)
            .setInputData(
                SyncWorker.buildInputData(
                    baseUrl = "http://127.0.0.1:8400",
                    deviceId = testDeviceId,
                    alias = "Production Desktop Node",
                    planId = planId,
                )
            )
            .build()

        val result = worker.doWork()

        // Must fail closed immediately
        assertTrue("Worker must fail closed on terminal FAILED plan, got $result", result is ListenableWorker.Result.Failure)

        // Plan state in Room must remain untouched as FAILED
        val planAfterWork = db.approvedSyncPlanDao().getPlan(planId)
        assertEquals(TransferLifecycleState.FAILED.name, planAfterWork?.executionState)
    }
}

