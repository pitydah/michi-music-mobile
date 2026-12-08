package org.michimusic.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UI9DeferredSelectionTest {
    private data class File(val id: String, val source: String, val uri: String)
    private val a = File("same", "root-a", "content://a")
    private val b = File("same", "root-b", "content://b")

    @Test fun resolvesExactSourceAndUriNotFirstId() = runBlocking {
        val result = ui9ResolveDeferredSelection(a, { true }, { listOf(b, a) }, { it })
        assertEquals(1, result?.index)
        assertEquals(a, result?.tracks?.get(1))
    }
    @Test fun refusesMissingOrChangedFile() = runBlocking {
        assertNull(ui9ResolveDeferredSelection(a, { true }, { listOf(b, a.copy(uri = "content://changed")) }, { it }))
    }
    @Test fun refusesIndistinguishableOccurrence() = runBlocking {
        assertNull(ui9ResolveDeferredSelection(a, { true }, { listOf(a, b, a) }, { it }))
    }
    @Test fun rejectsBeforeLoadingIfAlreadyObsolete() = runBlocking {
        var loads = 0
        assertNull(ui9ResolveDeferredSelection(a, { false }, { loads++; listOf(a) }, { it }))
        assertEquals(0, loads)
    }
    @Test fun newestSelectionWinsWhenOlderQueryCompletesLast() = runBlocking {
        val epoch = UI9QueueRequestEpoch()
        val first = epoch.beginReplacement()
        val release = CompletableDeferred<Unit>()
        val older = async(start = CoroutineStart.UNDISPATCHED) {
            ui9ResolveDeferredSelection(a, { epoch.isCurrent(first) }, { release.await(); listOf(a, b) }, { it })
        }
        val second = epoch.beginReplacement()
        val newer = ui9ResolveDeferredSelection(b, { epoch.isCurrent(second) }, { listOf(a, b) }, { it })
        assertEquals(1, newer?.index)
        release.complete(Unit)
        assertNull(older.await())
    }
    @Test fun sameFileAgainDoesNotReviveAnOlderRequest() = runBlocking {
        val epoch = UI9QueueRequestEpoch()
        val first = epoch.beginReplacement()
        val result = ui9ResolveDeferredSelection(a, { epoch.isCurrent(first) }, {
            epoch.beginReplacement(); epoch.beginReplacement(); listOf(a)
        }, { it })
        assertNull(result)
    }
    @Test fun rejectsServiceOrOutputChangeDuringQuery() = runBlocking {
        val originalService = Any()
        var service = originalService
        val result = ui9ResolveDeferredSelection(a, { service === originalService }, { service = Any(); listOf(a) }, { it })
        assertNull(result)
    }
    @Test fun cancellationCannotBecomeSuccessfulEmptyOrLateResult() = runBlocking {
        val wait = CompletableDeferred<Unit>()
        var published = false
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            val result = ui9ResolveDeferredSelection(a, { true }, {
                try { wait.await() } catch (_: kotlinx.coroutines.CancellationException) { /* simulate legacy loader */ }
                listOf(a)
            }, { it })
            published = result != null
        }
        task.cancelAndJoin()
        assertTrue(task.isCancelled)
        assertFalse(published)
    }
    @Test fun snapshotDoesNotAliasMutableLoaderList() = runBlocking {
        val source = mutableListOf(a, b)
        val result = ui9ResolveDeferredSelection(a, { true }, { source }, { it })
        source.clear()
        assertEquals(listOf(a, b), result?.tracks)
    }
}
