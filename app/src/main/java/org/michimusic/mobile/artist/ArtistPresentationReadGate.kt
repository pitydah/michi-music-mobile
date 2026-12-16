package org.michimusic.mobile.artist

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/** Canonical structural key; layout and album ordering never grant identity authority. */
internal data class ArtistPresentationReadIdentity private constructor(
    val entryKey: String,
    val displayCredit: String,
    val albumIds: List<String>,
    val trackCount: Int,
    val partitionMbid: String?,
    val scopes: List<ArtistProfileScope>,
    val suppressed: Boolean,
) {
    companion object {
        fun create(entryKey: String, displayCredit: String, albumIds: List<String>, trackCount: Int,
            partitionMbid: String?, scopes: List<ArtistProfileScope>, suppressed: Boolean): ArtistPresentationReadIdentity =
            ArtistPresentationReadIdentity(entryKey, displayCredit, albumIds.sorted(), trackCount, partitionMbid,
                scopes.map { it.copy(albumIds = it.albumIds.sorted()) }
                    .sortedWith(compareBy<ArtistProfileScope> { it.libraryId }.thenBy { it.credit }
                        .thenBy { it.expectedMbid }), suppressed)
        // Do not collapse duplicate scopes or albums: the consensus reader must reject them.
    }
}

/** A shared, cancellation-safe admission budget for foreground presentation reads. */
internal class ArtistPresentationReadGate(
    maxConcurrent: Int = 4,
) {
    init { require(maxConcurrent in 1..16) }
    private val permits = Semaphore(maxConcurrent)

    suspend fun <T> read(block: suspend () -> T): T = permits.withPermit {
        currentCoroutineContext().ensureActive()
        val result = block()
        currentCoroutineContext().ensureActive()
        result
    }

    /** Include queue admission in the existing snapshot deadline. The caller handles
     * its own timeout as a revoked slot. No permit is held across separate stages. */
    suspend fun <T> readWithin(timeoutMs: Long, block: suspend () -> T): T {
        require(timeoutMs > 0)
        return withTimeout(timeoutMs) { read(block) }
    }
}

// No CoroutineScope, cache, persistent worker or retained context in this singleton.
internal val artistPresentationReadGate = ArtistPresentationReadGate()
