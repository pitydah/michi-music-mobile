package org.michimusic.mobile.library

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.LibraryType
import org.michimusic.core.models.MusicLibrary
import org.michimusic.data.cache.AppDao
import org.michimusic.data.cache.SettingsEntity
import org.michimusic.data.repository.MusicLibraryRepository

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryScopeStoreTest {

    private lateinit var appDao: AppDao
    private lateinit var libraryRepo: MusicLibraryRepository
    private val settingsMap = mutableMapOf<String, String>()

    @Before
    fun setup() {
        appDao = mockk(relaxed = true)
        libraryRepo = mockk(relaxed = true)
        settingsMap.clear()

        coEvery { appDao.getSetting(LibraryScopeStore.KEY_ACTIVE_SCOPE) } answers {
            settingsMap[LibraryScopeStore.KEY_ACTIVE_SCOPE]
        }
        val slot = slot<SettingsEntity>()
        coEvery { appDao.setSetting(capture(slot)) } answers {
            settingsMap[slot.captured.key] = slot.captured.value
        }

        coEvery { libraryRepo.observeLibraries() } returns flowOf(
            listOf(
                MusicLibrary(id = "lib_device_local", name = "Este teléfono", type = LibraryType.DEVICE_LOCAL),
                MusicLibrary(id = "lib_custom_1", name = "Jazz", type = LibraryType.USER_CUSTOM),
            )
        )
    }

    // The store collects for the lifetime of the scope it receives. Handing it a
    // detached TestScope let a coroutine from one test surface as
    // `UncaughtExceptionsBeforeTest` in the next one under the full F-Droid suite, so
    // every case now owns the store inside its own `runTest` scope: a failure is
    // attributed to the test that caused it and `runTest` cancels whatever is left.
    @Test
    fun `a failing settings read never authorizes All`() =
        runTest(StandardTestDispatcher()) {
            coEvery { appDao.getSetting(LibraryScopeStore.KEY_ACTIVE_SCOPE) } throws
                IllegalStateException("settings provider unavailable")
            val store = LibraryScopeStore(appDao, libraryRepo, this)
            testScheduler.advanceUntilIdle()

            // K48-R02: a provider failure must stay a failure. Publishing All here
            // would silently widen the library the user selected.
            assertEquals(false, store.hydrated.value)
            assertEquals(
                LibraryScopeResolution.ReadFailed(LibraryScopeFailure.SETTINGS_UNAVAILABLE),
                store.resolution.value,
            )
        }

    @Test
    fun `retrying after a read failure publishes the persisted scope`() =
        runTest(StandardTestDispatcher()) {
            var failRead = true
            coEvery { appDao.getSetting(LibraryScopeStore.KEY_ACTIVE_SCOPE) } coAnswers {
                if (failRead) throw IllegalStateException("settings provider unavailable")
                "lib_custom_1"
            }
            val store = LibraryScopeStore(appDao, libraryRepo, this)
            testScheduler.advanceUntilIdle()
            assertEquals(false, store.hydrated.value)

            failRead = false
            store.retryLoading()
            testScheduler.advanceUntilIdle()

            assertEquals(true, store.hydrated.value)
            assertEquals(LibraryScope.One("lib_custom_1"), store.activeScope.value)
            assertEquals(
                LibraryScopeResolution.Ready(LibraryScope.One("lib_custom_1"), persisted = true),
                store.resolution.value,
            )
        }

    @Test
    fun `a failing persisted write reports it without losing the selection`() =
        runTest(StandardTestDispatcher()) {
            coEvery { appDao.setSetting(any()) } throws IllegalStateException("disk busy")
            val store = LibraryScopeStore(appDao, libraryRepo, this)
            testScheduler.advanceUntilIdle()

            store.setScope(LibraryScope.One("lib_custom_1"))
            testScheduler.advanceUntilIdle()

            assertEquals(LibraryScope.One("lib_custom_1"), store.activeScope.value)
            assertEquals(
                LibraryScopeResolution.WriteFailed(
                    LibraryScope.One("lib_custom_1"),
                    LibraryScopeFailure.WRITE_UNAVAILABLE,
                ),
                store.resolution.value,
            )
        }

    @Test
    fun `a failing persisted write keeps the published selection and reports nothing`() =
        runTest(StandardTestDispatcher()) {
            coEvery { appDao.setSetting(any()) } throws
                IllegalStateException("settings provider unavailable")
            val store = LibraryScopeStore(appDao, libraryRepo, this)
            testScheduler.advanceUntilIdle()

            store.setScope(LibraryScope.One("lib_custom_1"))
            testScheduler.advanceUntilIdle()

            assertEquals(LibraryScope.One("lib_custom_1"), store.activeScope.value)
        }

    @Test
    fun `scope defaults to All when no setting stored`() = runTest(StandardTestDispatcher()) {
        val store = LibraryScopeStore(appDao, libraryRepo, this)
        testScheduler.advanceUntilIdle()

        assertEquals(LibraryScope.All, store.activeScope.value)
    }

    @Test
    fun `scope loads persisted valid library`() = runTest(StandardTestDispatcher()) {
        settingsMap[LibraryScopeStore.KEY_ACTIVE_SCOPE] = "lib_custom_1"

        val store = LibraryScopeStore(appDao, libraryRepo, this)
        testScheduler.advanceUntilIdle()

        assertEquals(LibraryScope.One("lib_custom_1"), store.activeScope.value)
    }

    @Test
    fun `scope falls back to All if persisted library no longer exists`() =
        runTest(StandardTestDispatcher()) {
            settingsMap[LibraryScopeStore.KEY_ACTIVE_SCOPE] = "lib_deleted_999"

            val store = LibraryScopeStore(appDao, libraryRepo, this)
            testScheduler.advanceUntilIdle()

            assertEquals(LibraryScope.All, store.activeScope.value)
            assertEquals(LibraryScopeStore.VALUE_ALL, settingsMap[LibraryScopeStore.KEY_ACTIVE_SCOPE])
        }

    @Test
    fun `setScope updates state and persists setting`() = runTest(StandardTestDispatcher()) {
        val store = LibraryScopeStore(appDao, libraryRepo, this)
        testScheduler.advanceUntilIdle()

        store.setScope(LibraryScope.One("lib_device_local"))
        testScheduler.advanceUntilIdle()

        assertEquals(LibraryScope.One("lib_device_local"), store.activeScope.value)
        assertEquals("lib_device_local", settingsMap[LibraryScopeStore.KEY_ACTIVE_SCOPE])
        coVerify { appDao.setSetting(match { it.value == "lib_device_local" }) }
    }

    // K48-R12-02: a hydrated store used to ignore every later retry, which made a read
    // failure after a successful selection unrecoverable. The retry must run again.
    @Test
    fun `retry after a read failure re-reads even when a scope is already published`() =
        runTest(StandardTestDispatcher()) {
            settingsMap[LibraryScopeStore.KEY_ACTIVE_SCOPE] = "lib_custom_1"
            val store = LibraryScopeStore(appDao, libraryRepo, this)
            testScheduler.advanceUntilIdle()
            assertEquals(LibraryScope.One("lib_custom_1"), store.activeScope.value)
            assertTrue(store.hydrated.value)

            // The provider starts failing, and the failure is reported.
            coEvery { appDao.getSetting(LibraryScopeStore.KEY_ACTIVE_SCOPE) } throws
                IllegalStateException("settings provider unavailable")
            store.loadPersistedScope(force = true)
            testScheduler.advanceUntilIdle()
            assertEquals(
                LibraryScopeResolution.ReadFailed(LibraryScopeFailure.SETTINGS_UNAVAILABLE),
                store.resolution.value,
            )

            // Recovery must be possible without recreating the store.
            coEvery { appDao.getSetting(LibraryScopeStore.KEY_ACTIVE_SCOPE) } answers {
                settingsMap[LibraryScopeStore.KEY_ACTIVE_SCOPE]
            }
            store.retryLoading()
            testScheduler.advanceUntilIdle()

            assertEquals(
                LibraryScopeResolution.Ready(LibraryScope.One("lib_custom_1"), persisted = true),
                store.resolution.value,
            )
            assertEquals(LibraryScope.One("lib_custom_1"), store.activeScope.value)
        }

    @Test
    fun `R22_AUD_12 snapshot pairs resolution and monotonic epoch atomically across A to B to A`() =
        runTest(StandardTestDispatcher()) {
            val store = LibraryScopeStore(appDao, libraryRepo, this)
            testScheduler.advanceUntilIdle()
            val epoch0 = store.currentSnapshot().selectionEpoch

            store.setScope(LibraryScope.One("lib_device_local"))
            val snapA1 = store.currentSnapshot()
            store.setScope(LibraryScope.One("lib_custom_1"))
            val snapB = store.currentSnapshot()
            store.setScope(LibraryScope.One("lib_device_local"))
            val snapA2 = store.currentSnapshot()

            assertTrue(snapA1.selectionEpoch > epoch0)
            assertTrue(snapB.selectionEpoch > snapA1.selectionEpoch)
            assertTrue(snapA2.selectionEpoch > snapB.selectionEpoch)
            assertEquals(LibraryScope.One("lib_device_local"), snapA1.authorizedScope())
            assertEquals(LibraryScope.One("lib_custom_1"), snapB.authorizedScope())
            assertEquals(LibraryScope.One("lib_device_local"), snapA2.authorizedScope())

            // Persist drains cleanly and only the latest epoch (A2) becomes persisted=true.
            testScheduler.advanceUntilIdle()
            val finalSnap = store.currentSnapshot()
            assertEquals(snapA2.selectionEpoch, finalSnap.selectionEpoch)
            assertEquals(LibraryScopeResolution.Ready(LibraryScope.One("lib_device_local"), persisted = true), finalSnap.resolution)
            assertEquals("lib_device_local", settingsMap[LibraryScopeStore.KEY_ACTIVE_SCOPE])
        }
}
