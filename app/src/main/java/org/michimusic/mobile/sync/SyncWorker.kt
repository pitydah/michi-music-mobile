package org.michimusic.mobile.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.koin.java.KoinJavaComponent
import org.michimusic.core.models.DownloadItem
import org.michimusic.core.sync.SyncIdentityPolicy
import org.michimusic.data.cache.PlaylistDao
import org.michimusic.data.cache.TrackDao
import org.michimusic.data.repository.SyncedTrackRepository
import org.michimusic.mobile.di.trackDao
import org.michimusic.mobile.di.playlistDao
import org.michimusic.link.LinkClient
import org.michimusic.link.LinkTransferManager
import org.michimusic.link.errors.LinkException
import java.io.File
import java.security.MessageDigest

private data class SyncOrigin(val scheme: String, val host: String, val port: Int)

private fun parseSyncOrigin(url: String): SyncOrigin? {
    val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
    val host = uri.host?.lowercase()?.trim('[', ']')?.takeIf { it.isNotBlank() } ?: return null
    val effectivePort = if (uri.port >= 0) uri.port else if (scheme == "https") 443 else 80
    if (effectivePort !in 1..65535) return null
    return SyncOrigin(scheme, host, effectivePort)
}

/** Exact canonical origin match; an empty historical URL keeps legacy compatibility. */
internal fun syncOriginAllowed(registeredUrl: String?, targetUrl: String): Boolean {
    val target = parseSyncOrigin(targetUrl) ?: return false
    if (registeredUrl.isNullOrBlank()) return true
    val registered = parseSyncOrigin(registeredUrl) ?: return false
    if (registered.scheme == "https" && target.scheme != "https") return false
    return registered == target
}

class SyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    companion object {
        const val PROGRESS_TOTAL = "progress_total"
        const val PROGRESS_CURRENT = "progress_current"
        const val RESULT_DOWNLOADED = "result_downloaded"
        const val RESULT_ERROR = "result_error"
        const val CHANNEL_ID = "michi_sync"
        const val NOTIFICATION_ID = 1001
        private const val SYNC_WAKELOCK_TIMEOUT_MS = 30 * 60 * 1000L
        private const val WAKE_LOCK_TAG = "michi:sync"
        private val planJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

        @androidx.annotation.VisibleForTesting
        var clientFactory: ((baseUrl: String, token: String, clientDeviceId: String) -> LinkClient)? = null

        fun buildInputData(
            baseUrl: String,
            deviceId: String,
            alias: String,
            clientDeviceId: String = "",
            selectedTrackIds: String = "",
            profile: String = "ORIGINAL",
            scope: String = "FULL_LIBRARY",
            planId: String = "",
            expectedBytes: Long = 0L,
        ) = workDataOf(
            "baseUrl" to baseUrl,
            "deviceId" to deviceId,
            "alias" to alias,
            "clientDeviceId" to clientDeviceId,
            "selectedTrackIds" to selectedTrackIds,
            "profile" to profile,
            "scope" to scope,
            "planId" to planId,
            "expectedBytes" to expectedBytes,
        )
    }

    override suspend fun doWork(): Result {
        // WorkManager keeps a wake lock only while the worker is running, but a library
        // transfer can outlive that window in Doze, so this worker owns one lease for
        // the whole run. It is acquired once here and released in a single `finally`,
        // because the body below returns from more than a dozen early exits and the
        // per-branch releases it used to carry left the 30-minute lock held on every
        // path that forgot one.
        val wakeLock = newSyncWakeLock()
        return try {
            runSync()
        } finally {
            releaseSyncWakeLock(wakeLock)
        }
    }

    private fun newSyncWakeLock(): PowerManager.WakeLock? {
        val powerManager = applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val lock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
        runCatching { lock?.acquire(SYNC_WAKELOCK_TIMEOUT_MS) }
        return lock
    }

    private fun releaseSyncWakeLock(lock: PowerManager.WakeLock?) {
        // Releasing an already-released or timed-out lock throws; a worker that has
        // finished its work must never fail because of cleanup.
        runCatching { if (lock?.isHeld == true) lock.release() }
    }

    private suspend fun runSync(): Result {
        val baseUrl = inputData.getString("baseUrl") ?: return Result.failure()
        val deviceId = inputData.getString("deviceId") ?: ""
        val alias = inputData.getString("alias") ?: ""
        val clientDeviceId = inputData.getString("clientDeviceId") ?: ""
        val scope = inputData.getString("scope") ?: if (inputData.getString("selectedTrackIds").isNullOrEmpty()) "FULL_LIBRARY" else "TRACKS"
        val expectedBytes = inputData.getLong("expectedBytes", 0L)

        // Security: resolve credentials strictly for target device from encrypted registry
        // KR-27: background work must not run on an unverifiable historical snapshot.
        val pairedDevice = org.michimusic.mobile.di.pairedDeviceRegistry?.getAuthorizedDevice(deviceId)
        if (pairedDevice == null || pairedDevice.isRevoked) {
            // Unregistered or explicitly revoked device: reject immediately
            return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
        }

        // Endpoint validation: the target must be the same canonical origin as the
        // authorized peer. Scheme, host and effective port are all part of identity;
        // loopback is never a wildcard and HTTPS may not downgrade to HTTP.
        if (!syncOriginAllowed(pairedDevice.lastUrl, baseUrl)) {
            return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
        }

        val resolvedDeviceToken = pairedDevice.deviceToken.ifEmpty { "" }
        if (resolvedDeviceToken.isEmpty()) {
            // Unauthenticated: do not proceed without valid scoped token
            return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
        }

        // Check available storage (strictly enforcing 100 MB safety reserve + expected payload)
        val storage = StatFs(applicationContext.filesDir.absolutePath)
        val freeBytes = storage.availableBytes
        val minFree = org.michimusic.core.sync.StoragePreflightEvaluator.SAFETY_BUFFER_BYTES // 100 MB minimum
        if (freeBytes < minFree || (expectedBytes > 0 && freeBytes < minFree + expectedBytes)) {
            return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
        }

        safeSetForeground(createForegroundInfo(0, 0, "Iniciando sincronización..."))

        val client = clientFactory?.invoke(baseUrl, resolvedDeviceToken, clientDeviceId.ifEmpty { deviceId })
            ?: LinkClient(
                baseUrl = baseUrl,
                sessionToken = resolvedDeviceToken,
                deviceToken = resolvedDeviceToken,
                clientDeviceId = clientDeviceId.ifEmpty { deviceId },
            )
        val trackDao = trackDao
        if (trackDao == null) {
            client.close()
            return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
        }
        val playlistDao = playlistDao
        val repository = SyncedTrackRepository(trackDao, playlistDao)
        val checkpointRepo = org.michimusic.mobile.di.transferCheckpointRepository
        val transferManager = LinkTransferManager(applicationContext, checkpointRepo)

        val planId = inputData.getString("planId") ?: ""
        val approvedPlanRepo = org.michimusic.mobile.di.approvedSyncPlanRepository
        val approvedPlan = if (planId.isNotEmpty()) {
            val plan = approvedPlanRepo?.getPlan(planId)
            if (plan == null) {
                client.close()
                return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
            }
            if (plan.endpointId != deviceId) {
                client.close()
                return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
            }
            if (plan.executionState == org.michimusic.core.models.TransferLifecycleState.CANCELLED.name) {
                client.close()
                return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
            }
            if (plan.executionState == org.michimusic.core.models.TransferLifecycleState.COMPLETED.name) {
                client.close()
                return Result.success(workDataOf(RESULT_DOWNLOADED to 0))
            }

            // Authoritative Execution Control (CAS): Acquire exclusive execution rights
            // before any mutations, network calls or checkpoint recoveries.
            // Accepts plans in QUEUED or RETRY_PENDING state ONLY.
            // Terminal FAILED plans must NOT be automatically re-acquired.
            val transitionedFromQueued = approvedPlanRepo?.tryTransitionState(
                planId = planId,
                expectedState = org.michimusic.core.models.TransferLifecycleState.QUEUED,
                nextState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
            ) ?: false
            val transitioned = if (!transitionedFromQueued) {
                approvedPlanRepo?.tryTransitionState(
                    planId = planId,
                    expectedState = org.michimusic.core.models.TransferLifecycleState.RETRY_PENDING,
                    nextState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                ) ?: false
            } else {
                true
            }
            if (!transitioned) {
                // Plan is already claimed by another active worker, cancelled, or in terminal FAILED state.
                // Fail closed immediately to prevent unauthorized or automatic loops.
                client.close()
                return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
            }
            plan
        } else {
            null
        }

        return try {
            val manifestResult = client.fetchSyncManifest(deviceId)
            if (manifestResult.isFailure) {
                val error = manifestResult.exceptionOrNull()
                client.close()
                if (approvedPlan != null && planId.isNotEmpty()) {
                    if (error is LinkException) {
                        approvedPlanRepo?.tryTransitionState(
                            planId = planId,
                            expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                            nextState = org.michimusic.core.models.TransferLifecycleState.FAILED,
                            errorMessage = error.message ?: "Error de sincronización Link"
                        )
                    } else {
                        // Transient failure, roll back to RETRY_PENDING for worker retry
                        approvedPlanRepo?.tryTransitionState(
                            planId = planId,
                            expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                            nextState = org.michimusic.core.models.TransferLifecycleState.RETRY_PENDING,
                            errorMessage = error?.message ?: "Error transitorio de red"
                        )
                    }
                }
                if (error is LinkException) {
                    return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
                }
                return Result.retry()
            }
            val manifest = manifestResult.getOrThrow()
            val manifestTracks = manifest.effectiveTracks

            // Manifest version validation if plan is present
            if (approvedPlan != null && approvedPlan.manifestChecksum.isNotEmpty()) {
                val currentChecksum = manifest.manifestId.ifEmpty { manifest.createdAt }
                if (currentChecksum.isNotEmpty() && currentChecksum != approvedPlan.manifestChecksum) {
                    approvedPlanRepo?.tryTransitionState(
                        planId = planId,
                        expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                        nextState = org.michimusic.core.models.TransferLifecycleState.FAILED,
                        errorMessage = "PLAN_STALE: El catálogo del servidor ha cambiado desde que se aprobó el plan."
                    )
                    client.close()
                    return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
                }
            }

            // K16-01 / K16-02: every manifest row is scoped to the peer that sent
            // it, so two libraries can share a track or playlist ID without the
            // second sync overwriting the first one.
            repository.saveLibrary(
                manifestTracks.map { it.toTrackDto() },
                sourceId = deviceId,
            )

            if (manifest.playlists.isNotEmpty()) {
                repository.saveManifestPlaylists(
                    manifest.playlists.map { it.toDomainPlaylist() },
                    sourceId = deviceId,
                )
            }

            val selectedTrackIdsStr = inputData.getString("selectedTrackIds") ?: ""
            val selectedTrackIds = if (selectedTrackIdsStr.isNotEmpty()) {
                selectedTrackIdsStr.split(",").filter { it.isNotBlank() }.toSet()
            } else {
                emptySet()
            }

            // Invariant: If approvedPlan exists, it is the sole authoritative source of truth.
            // DownloadedItems(P) ⊆ AuthorizedDownloadItems(P)
            var rejectedPlanTracksCount = 0
            val candidateTracks = if (approvedPlan != null) {
                val approvedItems = runCatching {
                    planJson.decodeFromString<List<org.michimusic.core.models.SyncItemDecision>>(approvedPlan.itemsJson)
                }.getOrNull()

                if (approvedItems == null) {
                    approvedPlanRepo?.tryTransitionState(
                        planId = planId,
                        expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                        nextState = org.michimusic.core.models.TransferLifecycleState.FAILED,
                        errorMessage = "Plan corrupto o no deserializable"
                    )
                    client.close()
                    return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
                }

                val approvedDownloadableItems = approvedItems
                    .filter { it.action == org.michimusic.core.models.SyncItemAction.DOWNLOAD || it.action == org.michimusic.core.models.SyncItemAction.RESUME_PARTIAL }
                val approvedDecisionsMap = approvedDownloadableItems
                    .associateBy { it.trackId }

                val filtered = manifestTracks.filter { track ->
                    val decision = approvedDecisionsMap[track.trackId]
                    if (decision == null) {
                        false
                    } else if (decision.action == org.michimusic.core.models.SyncItemAction.DOWNLOAD &&
                        decision.estimatedDownloadBytes > 0L && track.size > decision.estimatedDownloadBytes
                    ) {
                        android.util.Log.w(
                            "SyncWorker",
                            "Track ${track.trackId} size (${track.size}) exceeds approved DOWNLOAD budget (${decision.estimatedDownloadBytes}). Rejecting unbudgeted transfer."
                        )
                        false
                    } else if (decision.action == org.michimusic.core.models.SyncItemAction.RESUME_PARTIAL &&
                        decision.sourceSizeBytes > 0L && track.size > decision.sourceSizeBytes
                    ) {
                        android.util.Log.w(
                            "SyncWorker",
                            "Track ${track.trackId} size (${track.size}) exceeds approved RESUME_PARTIAL total size (${decision.sourceSizeBytes}). Rejecting unbudgeted transfer."
                        )
                        false
                    } else {
                        true
                    }
                }
                rejectedPlanTracksCount = (approvedDownloadableItems.size - filtered.size).coerceAtLeast(0)
                filtered
            } else {
                // Fallback strictly for non-plan sync invocations:
                when {
                    selectedTrackIds.isNotEmpty() -> manifestTracks.filter { it.trackId in selectedTrackIds }
                    scope.equals("FULL_LIBRARY", ignoreCase = true) -> manifestTracks
                    else -> emptyList() // Strictly zero downloads for empty selection!
                }
            }

            val destLibId = "lib_synced_${deviceId.ifEmpty { "node" }}"
            org.michimusic.mobile.di.libraryDao?.insertLibrary(
                org.michimusic.data.cache.LibraryEntity(
                    libraryId = destLibId,
                    name = "Biblioteca Sincronizada (${if (alias.isNotBlank()) alias else deviceId})",
                    type = "SYNCED",
                    ownerId = deviceId,
                    isWritable = false,
                )
            )

            // Recover incomplete/paused AirCat checkpoints strictly linked to authorized tracks and plan tuple
            val aircatClient = org.michimusic.mobile.di.airCatTransferClient
            if (aircatClient != null) {
                val authorizedIdsForRecovery = candidateTracks.map { it.trackId }.toSet()
                val authorizedCriteria = candidateTracks.map {
                    org.michimusic.mobile.devices.aircat.AuthorizedTransferCriteria(
                        trackId = it.trackId,
                        destinationLibraryId = destLibId,
                        expectedSize = if (it.size > 0L) it.size else null,
                        expectedSha256 = it.checksum?.ifEmpty { null },
                        planId = planId.ifEmpty { null },
                    )
                }
                val recoveryResult = aircatClient.recoverIncompleteTransfers(
                    remoteDeviceId = deviceId,
                    linkClient = client,
                    authorizedTrackIds = authorizedIdsForRecovery,
                    authorizedCriteria = authorizedCriteria,
                )
                if (recoveryResult.isFailure) {
                    val ex = recoveryResult.exceptionOrNull()
                    if (ex is java.util.concurrent.CancellationException || ex is kotlinx.coroutines.CancellationException) {
                        throw ex
                    }
                    if (ex is org.michimusic.mobile.devices.aircat.AirCatException.UnauthorizedPeer) {
                        client.close()
                        return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
                    }
                    android.util.Log.w("SyncWorker", "Error recuperando checkpoints incompletos: ${ex?.message}")
                }
            }

            // The worker must not implement a second, weaker deduplication rule.
            // Preflight and transfer share SyncIdentityPolicy: only a trusted
            // remote hash can skip; local presence/size never can.
            val localEvidence = repository.getDownloadedTrackEvidence(deviceId)

            val itemsToDownload = candidateTracks
                .filter { track ->
                    !SyncIdentityPolicy.classify(
                        deviceId,
                        track.toCoreManifestTrack(),
                        localEvidence,
                    ).canSkip
                }
                .map { track ->
                    track.toDownloadItem().copy(
                        remoteDeviceId = deviceId,
                        destinationLibraryId = destLibId,
                        transferKey = if (planId.isNotEmpty()) "$deviceId:$destLibId:${track.trackId}:$planId" else "$deviceId:$destLibId:${track.trackId}",
                        planId = planId,
                    )
                }

            val total = itemsToDownload.size
            if (total == 0) {
                safeSetForeground(createForegroundInfo(0, 0, "Todo sincronizado"))
                safeSetProgress(workDataOf(PROGRESS_TOTAL to 0, PROGRESS_CURRENT to 0))
                if (planId.isNotEmpty()) {
                    if (rejectedPlanTracksCount > 0) {
                        approvedPlanRepo?.tryTransitionState(
                            planId = planId,
                            expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                            nextState = org.michimusic.core.models.TransferLifecycleState.FAILED,
                            errorMessage = "$rejectedPlanTracksCount pista(s) autorizada(s) fueron rechazadas por exceder presupuesto",
                        )
                        client.close()
                        return Result.failure(workDataOf(RESULT_ERROR to rejectedPlanTracksCount, RESULT_DOWNLOADED to 0))
                    } else {
                        val completed = approvedPlanRepo?.tryTransitionState(
                            planId = planId,
                            expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                            nextState = org.michimusic.core.models.TransferLifecycleState.COMPLETED,
                        ) ?: false
                        if (!completed) {
                            approvedPlanRepo?.tryTransitionState(
                                planId = planId,
                                expectedState = org.michimusic.core.models.TransferLifecycleState.QUEUED,
                                nextState = org.michimusic.core.models.TransferLifecycleState.COMPLETED,
                            )
                        }
                    }
                }
                client.close()
                return Result.success(workDataOf(RESULT_DOWNLOADED to 0))
            }

            safeSetProgress(workDataOf(PROGRESS_TOTAL to total, PROGRESS_CURRENT to 0))

            val libraryRepo = org.michimusic.mobile.di.musicLibraryRepository
            if (libraryRepo == null) {
                android.util.Log.e("SyncWorker", "MusicLibraryRepository no disponible en Koin DI. Abortando sincronización.")
                if (planId.isNotEmpty()) {
                    approvedPlanRepo?.tryTransitionState(
                        planId = planId,
                        expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                        nextState = org.michimusic.core.models.TransferLifecycleState.FAILED,
                        errorMessage = "MusicLibraryRepository no disponible",
                    )
                }
                client.close()
                return Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
            }

            val manifestTrackMap = manifestTracks.associateBy { it.trackId }

            // Save initial checkpoints for all tracks scheduled to download
            itemsToDownload.forEach { item ->
                val transferKey = item.effectiveTransferKey
                val (finalFile, tempFile) = org.michimusic.core.models.TransferFileIdentity.resolveFiles(
                    musicDir = transferManager.musicDir,
                    remoteDeviceId = deviceId,
                    destinationLibraryId = destLibId,
                    trackId = item.trackId,
                    format = item.format,
                    planId = planId,
                    representationId = item.representationId,
                )
                val finalPath = finalFile.absolutePath
                val tempPartPath = tempFile.absolutePath

                val existingCp = checkpointRepo?.getCheckpoint(transferKey)
                val existingBytes = if (tempFile.exists()) tempFile.length() else 0L
                val initialReceived = if (existingBytes > 0 && existingCp != null && existingCp.receivedBytes > 0) {
                    minOf(existingBytes, existingCp.receivedBytes)
                } else if (existingBytes > 0) {
                    existingBytes
                } else {
                    0L
                }

                checkpointRepo?.saveCheckpoint(
                    org.michimusic.core.models.PersistentCheckpoint(
                        transferKey = transferKey,
                        transferId = if (planId.isNotEmpty()) planId else "sync_${deviceId}_${item.trackId}",
                        remoteDeviceId = deviceId,
                        sourceLibraryId = deviceId,
                        destinationLibraryId = destLibId,
                        trackId = item.trackId,
                        remoteTrackId = item.trackId,
                        tempFilePath = tempPartPath,
                        finalFilePath = finalPath,
                        expectedSize = item.size,
                        receivedBytes = initialReceived,
                        verifiedBytes = existingCp?.verifiedBytes ?: 0L,
                        expectedSha256 = item.checksum,
                        transferState = org.michimusic.core.models.TransferStatus.DOWNLOADING,
                        createdAt = existingCp?.createdAt ?: System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
            // Reconcile any orphan .bak files from previous interrupted promotions (Room-aware)
            val libraryRepoForReconcile = org.michimusic.mobile.di.musicLibraryRepository
            transferManager.reconcileOrphanBackups(
                targetDir = transferManager.musicDir,
                isRegisteredInDatabase = { file ->
                    libraryRepoForReconcile?.isLocationRegistered(file.absolutePath) ?: false
                }
            )

            val results = transferManager.downloadTracks(
                client = client,
                items = itemsToDownload,
            ) { completed, _ ->
                safeSetProgress(workDataOf(
                    PROGRESS_TOTAL to total,
                    PROGRESS_CURRENT to completed,
                ))
                val msg = "Sincronizando $completed de $total"
                safeSetForeground(createForegroundInfo(completed, total, msg))
            }

            var downloaded = 0
            var errors = 0

            results.forEach { (id, result) ->
                val itemForTrack = itemsToDownload.find { it.trackId == id }
                val transferKey = itemForTrack?.effectiveTransferKey ?: "$deviceId:$destLibId:$id"
                result.fold(
                    onSuccess = { file ->
                        val regResult = runCatching {
                            if (!file.exists() || file.length() == 0L) {
                                error("Archivo descargado no existe o está vacío: ${file.absolutePath}")
                            }
                            val manifestChecksum = manifestTrackMap[id]?.checksum
                            val manifestHasSha256 = manifestChecksum?.let(::isSha256Hex) == true
                            val computedSha256 = if (manifestHasSha256) null else sha256OfFile(file)
                            val verifiedSha256 = manifestChecksum
                                ?.takeIf { isSha256Hex(it) }
                                ?: computedSha256

                            manifestTrackMap[id]?.let { meta ->
                                // Integrity check: Reject if an existing track identity has conflicting content hash
                                val metaChecksum = meta.checksum
                                val existingIdentity = libraryRepo.getTrackIdentity(meta.trackId)
                                if (existingIdentity != null &&
                                    existingIdentity.contentHash != null &&
                                    !metaChecksum.isNullOrEmpty() &&
                                    !existingIdentity.contentHash.equals(metaChecksum, ignoreCase = true)
                                ) {
                                    throw IllegalStateException("CONTENT_HASH_CONFLICT: Track ${meta.trackId} existing hash ${existingIdentity.contentHash} conflicts with incoming hash $metaChecksum")
                                }

                                val identity = org.michimusic.core.models.TrackIdentity(
                                    id = meta.trackId,
                                    title = meta.title,
                                    artist = meta.artist,
                                    album = meta.album,
                                    durationMs = meta.duration.toLong(),
                                    contentHash = meta.checksum?.ifEmpty { null } ?: computedSha256,
                                )
                                val location = org.michimusic.core.models.TrackLocation(
                                    id = "loc_synced_${meta.trackId}",
                                    trackId = meta.trackId,
                                    type = org.michimusic.core.models.TrackLocationType.SYNCED_MANAGED,
                                    uri = file.absolutePath,
                                    sourceDeviceId = deviceId,
                                    remoteTrackId = meta.trackId,
                                    availability = org.michimusic.core.models.LocationAvailability.AVAILABLE,
                                )
                                val regOp = libraryRepo.registerTrackWithLocation(
                                    identity = identity,
                                    location = location,
                                    libraryId = destLibId,
                                    origin = "SYNCED",
                                )
                                if (regOp.isFailure) {
                                    throw regOp.exceptionOrNull() ?: IllegalStateException("Error registrando pista en Room")
                                }
                            }
                            if (verifiedSha256 != null) {
                                trackDao.markDownloadedVerified(
                                    sourceId = deviceId,
                                    id = id,
                                    filepath = file.absolutePath,
                                    size = file.length(),
                                    sha256 = verifiedSha256,
                                    verifiedAt = System.currentTimeMillis(),
                                    algorithm = "sha256",
                                )
                            } else {
                                trackDao.markDownloadedWithPath(deviceId, id, file.absolutePath)
                            }
                        }

                        if (regResult.isSuccess) {
                            transferManager.discardBackup(file)
                            checkpointRepo?.updateProgress(
                                transferKey = transferKey,
                                receivedBytes = file.length(),
                                verifiedBytes = file.length(),
                                state = org.michimusic.core.models.TransferStatus.COMPLETED
                            )
                            downloaded++
                        } else {
                            android.util.Log.e("SyncWorker", "Error al registrar pista $id en la biblioteca: ${regResult.exceptionOrNull()?.message}")
                            val restored = transferManager.restoreBackup(file)
                            if (!restored && file.exists()) {
                                file.delete()
                            }
                            checkpointRepo?.updateProgress(
                                transferKey = transferKey,
                                receivedBytes = if (file.exists()) file.length() else 0L,
                                verifiedBytes = 0L,
                                state = org.michimusic.core.models.TransferStatus.FAILED
                            )
                            errors++
                        }
                    },
                    onFailure = {
                        val (_, tempCandidate) = org.michimusic.core.models.TransferFileIdentity.resolveFiles(
                            musicDir = transferManager.musicDir,
                            remoteDeviceId = deviceId,
                            destinationLibraryId = destLibId,
                            trackId = id,
                            format = manifestTrackMap[id]?.format ?: "mp3",
                            planId = planId,
                        )
                        val preservedBytes = if (tempCandidate.exists()) tempCandidate.length() else 0L
                        val existingCp = checkpointRepo?.getCheckpoint(transferKey)
                        checkpointRepo?.updateProgress(
                            transferKey = transferKey,
                            receivedBytes = preservedBytes,
                            verifiedBytes = existingCp?.verifiedBytes ?: 0L,
                            state = org.michimusic.core.models.TransferStatus.FAILED
                        )
                        errors++
                    },
                )
            }

            client.close()
            setProgress(workDataOf(PROGRESS_TOTAL to total, PROGRESS_CURRENT to downloaded))

            val totalPlanErrors = errors + rejectedPlanTracksCount

            if (totalPlanErrors > 0 && downloaded == 0) {
                val hasTransientError = results.values.any { res ->
                    val ex = res.exceptionOrNull()
                    ex is java.io.IOException && ex !is org.michimusic.link.errors.LinkException &&
                        ex !is org.michimusic.link.transfer.TransferChecksumMismatchException &&
                        ex !is org.michimusic.link.transfer.TransferSizeMismatchException
                }
                if (hasTransientError && runAttemptCount < 3) {
                    if (planId.isNotEmpty()) {
                        approvedPlanRepo?.tryTransitionState(
                            planId = planId,
                            expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                            nextState = org.michimusic.core.models.TransferLifecycleState.RETRY_PENDING,
                            errorMessage = "Fallo transitorio de red, reintento pendiente",
                        )
                    }
                    Result.retry()
                } else {
                    if (planId.isNotEmpty()) {
                        approvedPlanRepo?.tryTransitionState(
                            planId = planId,
                            expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                            nextState = org.michimusic.core.models.TransferLifecycleState.FAILED,
                            errorMessage = "$totalPlanErrors error(es) en sincronización",
                        )
                    }
                    Result.failure(workDataOf(RESULT_ERROR to totalPlanErrors, RESULT_DOWNLOADED to 0))
                }
            } else if (totalPlanErrors > 0 && downloaded > 0) {
                if (planId.isNotEmpty()) {
                    approvedPlanRepo?.tryTransitionState(
                        planId = planId,
                        expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                        nextState = org.michimusic.core.models.TransferLifecycleState.PARTIAL_SUCCESS,
                        errorMessage = "$totalPlanErrors error(es) en sincronización parcial",
                    )
                }
                Result.success(workDataOf(
                    RESULT_DOWNLOADED to downloaded,
                    RESULT_ERROR to totalPlanErrors,
                ))
            } else {
                if (planId.isNotEmpty()) {
                    approvedPlanRepo?.tryTransitionState(
                        planId = planId,
                        expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                        nextState = org.michimusic.core.models.TransferLifecycleState.COMPLETED,
                    )
                }
                Result.success(workDataOf(
                    RESULT_DOWNLOADED to downloaded,
                    RESULT_ERROR to 0,
                ))
            }
        } catch (e: java.util.concurrent.CancellationException) {
            client.close()
            val planId = inputData.getString("planId") ?: ""
            if (planId.isNotEmpty()) {
                val transitioned = org.michimusic.mobile.di.approvedSyncPlanRepository?.tryTransitionState(
                    planId = planId,
                    expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                    nextState = org.michimusic.core.models.TransferLifecycleState.CANCELLED,
                ) ?: false
                if (!transitioned) {
                    org.michimusic.mobile.di.approvedSyncPlanRepository?.tryTransitionState(
                        planId = planId,
                        expectedState = org.michimusic.core.models.TransferLifecycleState.QUEUED,
                        nextState = org.michimusic.core.models.TransferLifecycleState.CANCELLED,
                    )
                }
            }
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            client.close()
            val planId = inputData.getString("planId") ?: ""
            if (planId.isNotEmpty()) {
                val transitioned = org.michimusic.mobile.di.approvedSyncPlanRepository?.tryTransitionState(
                    planId = planId,
                    expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                    nextState = org.michimusic.core.models.TransferLifecycleState.CANCELLED,
                ) ?: false
                if (!transitioned) {
                    org.michimusic.mobile.di.approvedSyncPlanRepository?.tryTransitionState(
                        planId = planId,
                        expectedState = org.michimusic.core.models.TransferLifecycleState.QUEUED,
                        nextState = org.michimusic.core.models.TransferLifecycleState.CANCELLED,
                    )
                }
            }
            throw e
        } catch (e: LinkException) {
            client.close()
            val planId = inputData.getString("planId") ?: ""
            if (planId.isNotEmpty()) {
                val transitioned = org.michimusic.mobile.di.approvedSyncPlanRepository?.tryTransitionState(
                    planId = planId,
                    expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                    nextState = org.michimusic.core.models.TransferLifecycleState.FAILED,
                    errorMessage = e.message,
                ) ?: false
                if (!transitioned) {
                    org.michimusic.mobile.di.approvedSyncPlanRepository?.tryTransitionState(
                        planId = planId,
                        expectedState = org.michimusic.core.models.TransferLifecycleState.QUEUED,
                        nextState = org.michimusic.core.models.TransferLifecycleState.FAILED,
                        errorMessage = e.message,
                    )
                }
            }
            Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
        } catch (e: Exception) {
            client.close()
            val retryable = SyncRetryPolicy.shouldRetryUnhandled(e, runAttemptCount)
            val targetState = if (retryable)
                org.michimusic.core.models.TransferLifecycleState.RETRY_PENDING
                else org.michimusic.core.models.TransferLifecycleState.FAILED
            val planId = inputData.getString("planId") ?: ""
            if (planId.isNotEmpty()) {
                val transitioned = org.michimusic.mobile.di.approvedSyncPlanRepository?.tryTransitionState(
                    planId = planId,
                    expectedState = org.michimusic.core.models.TransferLifecycleState.TRANSFERRING,
                    nextState = targetState,
                    errorMessage = e.message,
                ) ?: false
                if (!transitioned) {
                    org.michimusic.mobile.di.approvedSyncPlanRepository?.tryTransitionState(
                        planId = planId,
                        expectedState = org.michimusic.core.models.TransferLifecycleState.QUEUED,
                        nextState = targetState,
                        errorMessage = e.message,
                    )
                }
            }
            if (retryable) Result.retry()
            else Result.failure(workDataOf(RESULT_ERROR to 1, RESULT_DOWNLOADED to 0))
        }
    }

    private suspend fun safeSetForeground(info: ForegroundInfo) {
        try {
            setForeground(info)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Ignored in test/headless environments
        }
    }

    private suspend fun safeSetProgress(data: Data) {
        try {
            setProgress(data)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Ignored in test/headless environments
        }
    }

    private fun createForegroundInfo(current: Int, total: Int, msg: String): ForegroundInfo {
        val intent = applicationContext.packageManager
            .getLaunchIntentForPackage(applicationContext.packageName)
            ?.let { PendingIntent.getActivity(applicationContext, 0, it, PendingIntent.FLAG_IMMUTABLE) }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle("Michi Sync")
            .setContentText(msg)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(intent)
            .setOngoing(true)
            .setProgress(total, current, false)
            .build()

        return ForegroundInfo(NOTIFICATION_ID, notification)
    }
}

private fun org.michimusic.link.dto.ManifestTrackDto.toCoreManifestTrack() =
    org.michimusic.core.models.ManifestTrack(
        trackId = trackId,
        title = title,
        artist = artist,
        album = album,
        size = size,
        format = format,
        duration = duration,
        year = year,
        genre = genre,
        coverId = coverId,
        checksum = checksum ?: "",
        downloadPath = downloadPath,
    )

private fun org.michimusic.core.models.ManifestTrack.toTrackDto() = org.michimusic.core.models.TrackDto(
    id = trackId,
    title = title,
    artist = artist,
    album = album,
    genre = genre,
    duration = duration,
    size = size,
    format = format,
    coverId = coverId,
    year = year,
)

private fun isSha256Hex(value: String): Boolean =
    value.length == 64 && value.all { char -> char in '0'..'9' || char.lowercaseChar() in 'a'..'f' }

/** One-time hash used to persist a verifiable managed-copy record. */
private fun sha256OfFile(file: File): String? = runCatching {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}.getOrNull()
