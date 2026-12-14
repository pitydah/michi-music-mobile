package org.michimusic.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * FB-01: recreation of [PlayerController] must not let an old recovery
 * transaction be confused with a new one. The identity counter is a single
 * process-wide object and the terminal registry is owned by one controller, so
 * neither a recreated controller nor a replaced service can accredit the other.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SensitiveRecoveryRecreationTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    @Test
    fun recreationSharesOneProcessCounterAndNeverReissuesAnIdentity() {
        val first = PlayerController(context)
        val assignedWhileFirstLives = (1..3).map { first.nextSensitiveRecoveryTransaction() }
        first.release()

        val recreated = PlayerController(context)
        try {
            val assignedAfterRecreation = (1..3).map { recreated.nextSensitiveRecoveryTransaction() }
            // A per-instance counter would restart at 1 here; the production
            // allocator must keep one process-wide, strictly increasing identity.
            assertTrue("identities assigned after recreation must keep growing",
                assignedAfterRecreation.first() > assignedWhileFirstLives.last())
            assertEquals("identities are unique across the recreation boundary",
                6, (assignedWhileFirstLives + assignedAfterRecreation).toSet().size)
        } finally {
            recreated.release()
        }
    }

    @Test
    fun aRecreatedControllerCannotSeeOrResolveAnOldTransaction() {
        val old = PlayerController(context)
        val recreated = PlayerController(context)
        try {
            old.sensitiveRecoveryTransactions.open(OLD_TRANSACTION)
            assertNull("a pending transaction has no terminal yet",
                old.sensitiveRecoveryTerminal(OLD_TRANSACTION))
            assertNull("a recreated controller must not know the old transaction",
                recreated.sensitiveRecoveryTerminal(OLD_TRANSACTION))
            assertNull("a recreated controller must not offer a waiter for the old transaction",
                recreated.awaitSensitiveRecoveryTerminal(OLD_TRANSACTION))
            assertFalse("a recreated controller must not complete the old transaction",
                recreated.sensitiveRecoveryTransactions.resolve(OLD_TRANSACTION,
                    SensitiveRecoveryTerminal.Dispatched(OLD_TRANSACTION)))

            old.release()
            assertEquals("release resolves the old transaction as revoked",
                SensitiveRecoveryTerminal.Revoked(OLD_TRANSACTION),
                old.sensitiveRecoveryTerminal(OLD_TRANSACTION))
            assertNull("the revocation stays inside the owning controller",
                recreated.sensitiveRecoveryTerminal(OLD_TRANSACTION))
        } finally {
            old.release()
            recreated.release()
        }
    }

    @Test
    fun detachingTheOwningServiceClosesItsRecoveryAwaitSource() {
        val service = Any()
        val commit: UI9LocalQueueCommit = mockk(relaxed = true)
        UI9LocalQueueTransport.attach(service, commit)
        UI9LocalQueueTransport.attachRecoverySource(service) { id ->
            kotlinx.coroutines.CompletableDeferred<SensitiveRecoveryTerminal>()
                .also { it.complete(SensitiveRecoveryTerminal.Dispatched(id)) }
        }
        try {
            assertNotNull("the live service owns the await source",
                UI9LocalQueueTransport.awaitRecoveryTerminal(1L))
            UI9LocalQueueTransport.detach(service)
            assertNull("a released service must not serve a terminal",
                UI9LocalQueueTransport.awaitRecoveryTerminal(1L))
        } finally {
            UI9LocalQueueTransport.detach(service)
        }
    }

    @Test
    fun aSupersededServiceCannotReplaceTheLiveRecoverySource() {
        val replaced = Any()
        val live = Any()
        UI9LocalQueueTransport.attach(replaced, mockk(relaxed = true))
        UI9LocalQueueTransport.attachRecoverySource(replaced) { null }
        UI9LocalQueueTransport.attach(live, mockk(relaxed = true))
        UI9LocalQueueTransport.attachRecoverySource(live) { id ->
            kotlinx.coroutines.CompletableDeferred<SensitiveRecoveryTerminal>()
                .also { it.complete(SensitiveRecoveryTerminal.Revoked(id)) }
        }
        try {
            // A late attach from the replaced owner must not hijack the source.
            UI9LocalQueueTransport.attachRecoverySource(replaced) { null }
            assertNotNull("the current service owner still serves its terminal",
                UI9LocalQueueTransport.awaitRecoveryTerminal(2L))
            UI9LocalQueueTransport.detach(replaced)
            assertNotNull("a stale detach must not clear the live source",
                UI9LocalQueueTransport.awaitRecoveryTerminal(2L))
        } finally {
            UI9LocalQueueTransport.detach(live)
            UI9LocalQueueTransport.detach(replaced)
        }
    }

    private companion object {
        const val OLD_TRANSACTION = 9001L
    }
}
