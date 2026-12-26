package org.michimusic.data.repository

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Thrown inside a Room `@Transaction` when a destructive pruning operation discovers that
 * its root/scan authorization was revoked before commit. Being a [RuntimeException], it
 * rolls back the SQLite transaction atomically without leaving partial changes.
 */
class ReconciliationAuthorizationRevokedException(message: String) : IllegalStateException(message)

/**
 * Short process-local serialization gate binding confirmed root commits (`saveRoot`) and
 * destructive Room membership pruning / removed-SAF cleanup transactions (R22-AUD-11 / R22-AUD-12).
 *
 * Strict lock ordering (NEVER invert; NEVER hold `cacheMutex`, UI thread, or callbacks inside):
 * 1. `MusicRootAuthority.changeMutex` -> `ArtistArtworkWriteGate` -> `MusicRootCommitGate` -> Room `@Transaction` -> `MusicRootPreferences.stateLock`
 * 2. `LocalMediaRepository.reconcileMutex` -> `MusicRootCommitGate` -> Room `@Transaction` -> `MusicRootPreferences.stateLock`
 * 3. `SafMediaRepository.clearSourceWithAuthority` / `reconcileRemovedSourceMemberships` -> `MusicRootCommitGate` -> Room `@Transaction` -> `MusicRootPreferences.stateLock`
 *
 * Process-local only; cross-process/worker writers must still revalidate Room ownership.
 */
object MusicRootCommitGate {
    private val mutex = Mutex()

    suspend fun <T> withCommitLock(block: suspend () -> T): T = mutex.withLock { block() }
}
