package org.michimusic.player

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class UI9DeferredPlaylistQueueTest {
    @Test fun keepsOrderedImmutableSnapshotAndFirstOccurrence() = runBlocking {
        val source = mutableListOf("a", "b", "a")
        val result = ui9ResolveDeferredQueue({ true }) { source }
        source.clear()
        assertEquals(listOf("a", "b", "a"), result?.tracks)
        assertEquals(0, result?.index)
    }
    @Test fun emptyRejected() = runBlocking {
        assertNull(ui9ResolveDeferredQueue<String>({ true }) { emptyList() })
    }
    @Test fun staleBeforeLoadNeverReads() = runBlocking {
        var reads = 0
        assertNull(ui9ResolveDeferredQueue({ false }) { reads++; listOf("a") })
        assertEquals(0, reads)
    }
    @Test fun oldSlowPlaylistCannotBeatNewSelection() = runBlocking {
        val epoch = UI9QueueRequestEpoch()
        val first = epoch.advance()
        val wait = CompletableDeferred<Unit>()
        val slow = async(start = CoroutineStart.UNDISPATCHED) {
            ui9ResolveDeferredQueue({ epoch.isCurrent(first) }) { wait.await(); listOf("a") }
        }
        val newer = epoch.advance()
        assertEquals(listOf("b"), ui9ResolveDeferredQueue({ epoch.isCurrent(newer) }) { listOf("b") }?.tracks)
        wait.complete(Unit)
        assertNull(slow.await())
    }
    @Test fun sameDestinationNewGenerationRejectsAba() = runBlocking {
        val epoch = UI9QueueRequestEpoch()
        val first = epoch.advance()
        assertNull(ui9ResolveDeferredQueue({ epoch.isCurrent(first) }) {
            epoch.advance(); epoch.advance(); listOf("a")
        })
    }
    @Test fun cancelledEvenIfLoaderSwallowsCancellation() = runBlocking {
        var published = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            val result = ui9ResolveDeferredQueue({ true }) {
                try { awaitCancellation() } catch (_: CancellationException) { listOf("a") }
            }
            published = result != null
        }
        job.cancelAndJoin()
        assertFalse(published)
    }
}
