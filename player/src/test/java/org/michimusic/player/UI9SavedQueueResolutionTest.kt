package org.michimusic.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalMediaRepository
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9SavedQueueResolutionTest {
    private val a = Track(id = "ui9-restore-same", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
    private val b = a.copy(title = "B", sourceId = "root-b", filepath = "content://ui9/b")
    private fun provider(vararg tracks: Track) = LibraryProvider(
        ApplicationProvider.getApplicationContext<Context>(),
        object : LocalMediaRepository() {
            override suspend fun loadTracks(): List<Track> = tracks.toList()
        },
    )
    private val previousProcess = UI9CatalogRevision(ByteArray(32) { 37 })
    private fun saved(tracks: List<Track>, index: Int) = PlaybackStateStore.SavedState(
        mediaIds = tracks.map { LibraryProvider.buildSongId(it.id) }, startIndex = index, positionMs = 42,
        identities = tracks.map { PlaybackStateStore.SavedTrackIdentity(it.id, it.sourceId, it.source.name, it.filepath) },
        catalogRevisionKey = previousProcess.privateStateKey(),
        catalogRevisions = tracks.map { previousProcess.token(it.size, it.contentHash) },
        indexRevisions = tracks.map { ui9IndexRevisionValue(it.playbackCatalogRevision) },
    )

    @Test fun restorePreservesSecondOccurrenceAndOrigin() = runTest {
        val state = saved(listOf(b, a, b), 2)
        val resolved = provider(a, b).resolveSavedQueue(state)!!
        assertEquals(state.identities, resolved.map(::savedTrackIdentity))
        assertEquals(b.filepath, resolved[state.startIndex].localConfiguration?.uri.toString())
    }

    @Test fun missingPredecessorOrSelectedTrackRejectsEntireRestore() = runTest {
        assertNull(provider(b).resolveSavedQueue(saved(listOf(a, b), 1)))
        assertNull(provider(b).resolveSavedQueue(saved(listOf(a, b), 0)))
    }

    @Test fun changedUriIsNotSilentlySubstituted() = runTest {
        assertNull(provider(a.copy(filepath = "content://ui9/replacement")).resolveSavedQueue(saved(listOf(a), 0)))
    }

    @Test fun invalidIndexAndLegacyOrTruncatedIdentityReject() = runTest {
        val state = saved(listOf(a, b), 1)
        val catalog = provider(a, b)
        assertNull(catalog.resolveSavedQueue(state.copy(startIndex = -1)))
        assertNull(catalog.resolveSavedQueue(state.copy(startIndex = 2)))
        assertNull(catalog.resolveSavedQueue(state.copy(identities = emptyList())))
        assertNull(catalog.resolveSavedQueue(state.copy(identities = state.identities.take(1))))
    }

    @Test fun privateStateRoundTripPreservesOccurrenceIdentity() {
        val store = PlaybackStateStore(ApplicationProvider.getApplicationContext<Context>())
        val state = saved(listOf(b, a, b), 2)
        try {
            store.save(state)
            assertEquals(state, store.restore())
        } finally { store.clear() }
    }
    @Test fun sameUriReplacementAcrossProcessRejectsWholeRestore() = runTest {
        val old = a.copy(size = 100L, contentHash = "old")
        val saved = saved(listOf(old, b, old), 2)
        assertNull(provider(old.copy(contentHash = "new"), b).resolveSavedQueue(saved))
        assertNull(provider(old.copy(size = 101L), b).resolveSavedQueue(saved))
    }
    @Test fun oldIdentityWithoutCatalogEvidenceOrWrongKeyRejectsRestore() = runTest {
        val state = saved(listOf(a), 0)
        val catalog = provider(a)
        assertNull(catalog.resolveSavedQueue(state.copy(catalogRevisionKey = null)))
        assertNull(catalog.resolveSavedQueue(state.copy(catalogRevisions = emptyList())))
        assertNull(catalog.resolveSavedQueue(state.copy(catalogRevisionKey = "00".repeat(32))))
    }
    @Test fun restoredMediaItemReceivesCurrentProcessTokenNotPersistedToken() = runTest {
        val old = a.copy(size = 100L, contentHash = "old")
        val state = saved(listOf(old), 0)
        val item = provider(old).resolveSavedQueue(state)!!.single()
        assertEquals(UI9CatalogRevision.process.token(old.size, old.contentHash), ui9ItemCatalogRevision(item))
        assertEquals(state.identities.single(), savedTrackIdentity(item))
    }
    @Test fun sameFileWithChangedDurableClockCannotRestore() = runTest {
        val old = a.copy(playbackCatalogRevision = 7L)
        val state = saved(listOf(old), 0)
        assertNull(provider(old.copy(playbackCatalogRevision = 8L)).resolveSavedQueue(state))
        assertNull(provider(old.copy(playbackCatalogRevision = null)).resolveSavedQueue(state))
        assertNull(provider(old).resolveSavedQueue(state.copy(indexRevisions = emptyList())))
        assertEquals(7L, ui9ItemIndexRevision(provider(old).resolveSavedQueue(state)!!.single()))
    }
    @Test fun invalidRepeatModeCannotInstallRestoredQueue() = runTest {
        assertNull(provider(a).resolveSavedQueue(saved(listOf(a), 0).copy(repeatMode = 99)))
    }
    @Test fun savedStateDebugStringRedactsKeyAndFileIdentity() {
        val state = saved(listOf(a), 0)
        org.junit.Assert.assertFalse(state.toString().contains(requireNotNull(state.catalogRevisionKey)))
        org.junit.Assert.assertFalse(state.toString().contains(a.filepath))
        org.junit.Assert.assertFalse(state.toString().contains(a.id))
    }
}
