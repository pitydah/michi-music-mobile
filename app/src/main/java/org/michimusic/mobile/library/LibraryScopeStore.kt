package org.michimusic.mobile.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.michimusic.core.models.LibraryScope
import org.michimusic.data.cache.AppDao
import org.michimusic.data.cache.SettingsEntity
import org.michimusic.data.repository.MusicLibraryRepository

class LibraryScopeStore(
    private val appDao: AppDao,
    private val libraryRepository: MusicLibraryRepository,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
) {
    private val _activeScope = MutableStateFlow<LibraryScope>(LibraryScope.All)
    val activeScope: StateFlow<LibraryScope> = _activeScope.asStateFlow()
    // MI-17: All is only a placeholder until the persisted One-library selection
    // has been verified. Intelligence must not read the placeholder as authority.
    private val _hydrated = MutableStateFlow(false)
    val hydrated: StateFlow<Boolean> = _hydrated.asStateFlow()
    // K48-R02: a failed read is not a decision. The UI and Intelligence need to
    // distinguish "no persisted selection" from "the provider failed", and a
    // temporary failure must never be published as an explicit All selection.
    private val _resolution = MutableStateFlow<LibraryScopeResolution>(LibraryScopeResolution.Loading)
    val resolution: StateFlow<LibraryScopeResolution> = _resolution.asStateFlow()
    private val selectionEpoch = AtomicLong()
    private val _snapshot = MutableStateFlow(LibraryScopeSnapshot(LibraryScopeResolution.Loading, 0L))
    /** Atomic pair of resolution and monotonic selectionEpoch (R22-AUD-12). */
    val snapshot: StateFlow<LibraryScopeSnapshot> = _snapshot.asStateFlow()

    /** Atomic read of the current resolution and selectionEpoch without torn reads. */
    fun currentSnapshot(): LibraryScopeSnapshot = _snapshot.value

    /** D19: read-only epoch of the canonical selection, including A->B->A. */
    fun currentSelectionEpoch(): Long = _snapshot.value.selectionEpoch
    private val persistenceMutex = Mutex()

    init {
        scope.launch {
            val expected = selectionEpoch.get()
            // K48: the owner scope is long lived (application/IO). A failing
            // settings or library provider must never surface as an uncaught
            // coroutine exception, which is exactly what made the F-Droid CI
            // run flaky. Degrade to All and stay hydrated instead.
            try {
                loadPersistedScope()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // K48-R02: never publish All as if the user had chosen it. Keep
                // the placeholder unauthorised (hydrated = false) and expose a
                // retryable failure to the selector.
                reportReadFailure(LibraryScopeFailure.SETTINGS_UNAVAILABLE, expected)
            }
        }
    }

    suspend fun loadPersistedScope(force: Boolean = false) {
        // K48-R12-02: a hydrated store normally has nothing to restore, but a retry
        // after a read failure must be able to run again even when a selection is
        // already published. Without `force` that combination was unrecoverable.
        if (_hydrated.value && !force) return
        val expected = selectionEpoch.get()
        val saved = try {
            appDao.getSetting(KEY_ACTIVE_SCOPE)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            reportReadFailure(LibraryScopeFailure.SETTINGS_UNAVAILABLE, expected)
            return
        }
        if (saved.isNullOrBlank() || saved == VALUE_ALL) {
            publishRestored(expected, LibraryScope.All)
            return
        }
        val currentLibraries = try {
            libraryRepository.observeLibraries().first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            reportReadFailure(LibraryScopeFailure.LIBRARIES_UNAVAILABLE, expected)
            return
        }
        val exists = currentLibraries.any { it.id == saved }
        if (publishRestored(expected, if (exists) LibraryScope.One(saved) else LibraryScope.All) && !exists) {
            // Preserve legacy fallback persistence, but never overwrite a newer
            // user selection that raced with the asynchronous restoration.
            persistenceMutex.withLock {
                if (selectionEpoch.get() == expected) {
                    appDao.setSetting(SettingsEntity(key = KEY_ACTIVE_SCOPE, value = VALUE_ALL))
                }
            }
        }
    }

    /** K48-R02: explicit retry for a selector that failed to restore. */
    fun retryLoading() {
        scope.launch {
            val expected = selectionEpoch.get()
            try {
                loadPersistedScope(force = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                reportReadFailure(LibraryScopeFailure.SETTINGS_UNAVAILABLE, expected)
            }
        }
    }

    /** K48-R02: explicit retry for a selection that could not be persisted. */
    fun retryPersist() {
        val (current, issued) = synchronized(this) { _activeScope.value to selectionEpoch.get() }
        persist(current, issued)
    }

    private fun reportReadFailure(reason: LibraryScopeFailure, expected: Long) {
        synchronized(this) {
            if (expected != selectionEpoch.get()) return
            _hydrated.value = false
            val next = LibraryScopeResolution.ReadFailed(reason)
            _resolution.value = next
            _snapshot.value = LibraryScopeSnapshot(next, expected)
        }
    }

    private fun publishRestored(expected: Long, restored: LibraryScope): Boolean = synchronized(this) {
        if (expected != selectionEpoch.get()) false else {
            _activeScope.value = restored
            _hydrated.value = true
            val next = LibraryScopeResolution.Ready(restored, persisted = true)
            _resolution.value = next
            _snapshot.value = LibraryScopeSnapshot(next, expected)
            true
        }
    }

    fun setScope(newScope: LibraryScope) {
        val issued = synchronized(this) {
            val epoch = selectionEpoch.incrementAndGet()
            _activeScope.value = newScope
            _hydrated.value = true
            // Published immediately, but not persisted yet: the selector must not
            // claim the choice was saved until the write succeeded (K48-R02).
            val next = LibraryScopeResolution.Ready(newScope, persisted = false)
            _resolution.value = next
            _snapshot.value = LibraryScopeSnapshot(next, epoch)
            epoch
        }
        persist(newScope, issued)
    }

    private fun persist(scopeToStore: LibraryScope, issued: Long) {
        scope.launch {
            val valueToStore = when (scopeToStore) {
                is LibraryScope.All -> VALUE_ALL
                is LibraryScope.One -> scopeToStore.libraryId
            }
            // Newer selections supersede persistence tasks not yet started.
            // K48: persistence failures stay contained; the in-memory selection
            // is already published, and an escaping exception would crash the
            // host scope (and flake instrumented/unit runs).
            try {
                persistenceMutex.withLock {
                    if (selectionEpoch.get() == issued) {
                        appDao.setSetting(SettingsEntity(key = KEY_ACTIVE_SCOPE, value = valueToStore))
                    }
                }
                synchronized(this@LibraryScopeStore) {
                    if (selectionEpoch.get() == issued) {
                        val next = LibraryScopeResolution.Ready(scopeToStore, persisted = true)
                        _resolution.value = next
                        _snapshot.value = LibraryScopeSnapshot(next, issued)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the published selection and say so honestly: the choice is
                // active but was not stored. retryPersist() is the only retry.
                synchronized(this@LibraryScopeStore) {
                    if (selectionEpoch.get() == issued) {
                        val next = LibraryScopeResolution.WriteFailed(
                            activeScope = scopeToStore,
                            reason = LibraryScopeFailure.WRITE_UNAVAILABLE,
                        )
                        _resolution.value = next
                        _snapshot.value = LibraryScopeSnapshot(next, issued)
                    }
                }
            }
        }
    }

    companion object {
        const val KEY_ACTIVE_SCOPE = "active_library_scope"
        const val VALUE_ALL = "SCOPE_ALL"
    }
}

/**
 * R22-AUD-12 — atomically paired scope resolution and monotonic selection epoch.
 * Eliminates torn reads between [LibraryScopeStore.resolution] and
 * [LibraryScopeStore.currentSelectionEpoch].
 */
data class LibraryScopeSnapshot(
    val resolution: LibraryScopeResolution,
    val selectionEpoch: Long,
) {
    fun authority(): LibraryScopeAuthority = resolution.authority()
    fun authorizedScope(): LibraryScope? = resolution.authority().authorizedScope()
}

/**
 * K48-R02 — honest, retryable outcome of restoring or saving the library scope.
 *
 * A temporary provider failure is not a user decision: it stays [ReadFailed] and
 * keeps `hydrated` false so membership-sensitive work cannot treat the `All`
 * placeholder as authority.
 */
sealed interface LibraryScopeResolution {
    data object Loading : LibraryScopeResolution
    data class Ready(val scope: LibraryScope, val persisted: Boolean) : LibraryScopeResolution
    data class ReadFailed(val reason: LibraryScopeFailure) : LibraryScopeResolution
    data class WriteFailed(val activeScope: LibraryScope, val reason: LibraryScopeFailure) : LibraryScopeResolution
}

/** Safe failure codes: no paths, identifiers or provider text. */
enum class LibraryScopeFailure {
    SETTINGS_UNAVAILABLE,
    LIBRARIES_UNAVAILABLE,
    WRITE_UNAVAILABLE,
}

/**
 * K48-R12-02 — whether a library scope carries authority right now.
 *
 * Consumers must ask for this instead of reading `activeScope` directly: while the
 * store is [Loading] that value is only a placeholder, and after a read failure it
 * is not a decision at all. There is exactly one source of truth — this is a
 * projection of [LibraryScopeResolution], never a second state machine.
 */
sealed interface LibraryScopeAuthority {
    /** No selection has been verified yet: scope-dependent content must not be built. */
    data object Loading : LibraryScopeAuthority

    /** [scope] may be used. `persisted` says whether the choice survives a restart. */
    data class Authorized(val scope: LibraryScope, val persisted: Boolean) : LibraryScopeAuthority

    /** The selection could not be read. Show the failure and offer a retry. */
    data class Unavailable(val reason: LibraryScopeFailure) : LibraryScopeAuthority
}

fun LibraryScopeResolution.authority(): LibraryScopeAuthority = when (this) {
    is LibraryScopeResolution.Loading -> LibraryScopeAuthority.Loading
    is LibraryScopeResolution.Ready -> LibraryScopeAuthority.Authorized(scope, persisted)
    is LibraryScopeResolution.ReadFailed -> LibraryScopeAuthority.Unavailable(reason)
    // The user's choice is active; only its persistence failed. It still authorizes,
    // but it must never be presented as saved.
    is LibraryScopeResolution.WriteFailed -> LibraryScopeAuthority.Authorized(activeScope, persisted = false)
}

/** The scope that may be used, or null when no verified selection exists yet. */
fun LibraryScopeAuthority.authorizedScope(): LibraryScope? =
    (this as? LibraryScopeAuthority.Authorized)?.scope
