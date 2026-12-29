package org.michimusic.mobile.ui.components

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.LibraryScope
import org.michimusic.data.artist.ArtistBulkReceiptRecord
import org.michimusic.data.artist.ArtistBulkSessionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.mobile.artist.ArtistBulkDurableSessionStore
import org.michimusic.mobile.artist.ArtistEnrichmentPersistence
import org.michimusic.mobile.artist.ArtistEnrichmentSelectionStore
import org.michimusic.mobile.artist.ArtistExternalProfile
import org.michimusic.mobile.artist.artwork.ArtistArtworkCandidate
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor
import org.michimusic.mobile.artist.artwork.ArtworkFocus
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.DownloadedArtwork
import org.michimusic.mobile.library.ArtistContextEpoch
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.library.ArtistScopedCollection
import org.michimusic.mobile.ui.theme.MichiTheme

/** Real Room + real dialog host for E05 historical pagination/read-only UX. */
@RunWith(AndroidJUnit4::class)
class ArtistBatchCenterHostTest {
    @get:Rule val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val libraryId = "center-host-${System.nanoTime()}"
    private lateinit var db: ArtistEnrichmentCacheDatabase

    @org.junit.Before fun setup() {
        db = ArtistEnrichmentPersistence.database(context)
    }

    @After fun cleanup() {
        if (::db.isInitialized) {
            val sql = db.openHelper.writableDatabase
            sql.execSQL("DELETE FROM artist_bulk_receipt WHERE sessionId IN (SELECT sessionId FROM artist_bulk_session WHERE libraryId = ?)", arrayOf(libraryId))
            sql.execSQL("DELETE FROM artist_bulk_session WHERE libraryId = ?", arrayOf(libraryId))
        }
    }

    private suspend fun seedHistory() {
        val base = 1_800_000_000_000L
        val dao = db.artistBulkSessionDao()
        repeat(21) { index ->
            val id = "e05-session-${index.toString().padStart(2, '0')}"
            val created = base - index * 1_000L
            dao.createPrepared(
                ArtistBulkSessionRecord(id, libraryId, "source", 3, 5, 7, created, created, receiptCount = 1),
                listOf(
                    ArtistBulkReceiptRecord(
                        id, "%064x".format(index + 1), libraryId, "Artist $index",
                        "[\"album-$index\"]", "mbid-$index", "assoc-$index", updatedAtEpochMs = created,
                    ),
                ),
            )
        }
        // A corrupt legacy row sits at the end of the second page; it must not hide the valid row before it.
        val corruptCreated = base - 21_000L
        dao.insertSession(
            ArtistBulkSessionRecord("e05-corrupt", libraryId, "source", 3, 5, 7, corruptCreated, corruptCreated, receiptCount = 1),
        )
    }

    @Test fun hostQueriesAllPagesInOrderAndKeepsCorruptRowsVisibleWithoutMutatingRoom() {
        runBlocking { seedHistory() }
        val beforeSessions = runBlocking {
            val store = ArtistBulkDurableSessionStore(db)
            val firstPage = store.queryHistoricalPage(libraryId, pageSize = 20)
            assertEquals("e05-session-00", firstPage.entries.first().sessionId)
            val secondPage = store.queryHistoricalPage(libraryId, firstPage.nextCursor, pageSize = 20)
            assertEquals(listOf("e05-session-20", "e05-corrupt"), secondPage.entries.map { it.sessionId })
            (0..20).map { index ->
                val id = "e05-session-${index.toString().padStart(2, '0')}"
                id to (db.artistBulkSessionDao().getSession(id) to db.artistBulkSessionDao().getReceipts(id))
            }.toMap()
        }
        val scoped = ArtistScopedCollection(
            ready = false,
            albums = emptyList(),
            identityLibraryId = libraryId,
            scope = LibraryScope.One(libraryId),
        )
        val memberships = ArtistIdentityMemberships(true, emptyMap())
        val epoch = ArtistContextEpoch("root", 1, 1, 1)
        var opened = 0
        compose.setContent {
            MichiTheme {
                ArtistBatchCenterHost(
                    openRequestId = 1,
                    onOpenRequestConsumed = { opened++ },
                    scoped = scoped,
                    memberships = memberships,
                    epoch = epoch,
                    contextCurrent = { true },
                    selectionStore = EmptySelectionStore,
                    artworkStore = EmptyArtworkStore,
                    libraryNames = mapOf(libraryId to "Biblioteca de prueba"),
                    revalidateDestination = { false },
                    onOpenArtist = { false },
                )
            }
        }
        compose.onNodeWithTag("artist_batch_center").assertExists()
        compose.waitForIdle()
        assertEquals(1, opened)
        // D06: Legacy diagnostics and historical receipts moved into Opciones -> Diagnóstico y recibos históricos.
        compose.onNodeWithTag("ae_options_button").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("ae_options_list").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("ae_options_list").performScrollToNode(hasTestTag("ae_options_diagnostics_toggle"))
        compose.onNodeWithTag("ae_options_diagnostics_toggle").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("artist_batch_legacy_receipts_query").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("ae_options_list").performScrollToNode(hasTestTag("artist_batch_legacy_receipts_query"))
        compose.onNodeWithTag("artist_batch_legacy_receipts_query").performClick()

        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_batch_legacy_session_e05-session-00")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        scrollTo("artist_batch_legacy_receipts_more")
        compose.onNodeWithTag("artist_batch_legacy_receipts_more").assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("artist_batch_legacy_receipts_more")
                .fetchSemanticsNodes().isEmpty()
        }
        scrollTo("artist_batch_legacy_session_e05-session-20")
        compose.onNodeWithTag("artist_batch_legacy_session_e05-session-20").assertExists()
        scrollTo("artist_batch_legacy_unreadable_e05-corrupt")
        compose.onNodeWithTag("artist_batch_legacy_unreadable_e05-corrupt").assertExists()
        compose.onNodeWithText("Recibo histórico ilegible (sesión e05-corr", substring = true).assertExists()
        compose.onNodeWithText("Estado histórico no accionable: no restaura permisos ni inicia proveedor o descarga.",
            substring = true).assertExists()

        runBlocking {
            for ((id, expected) in beforeSessions) {
                assertEquals(expected.first, db.artistBulkSessionDao().getSession(id))
                assertEquals(expected.second, db.artistBulkSessionDao().getReceipts(id))
            }
            assertNotNull(db.artistBulkSessionDao().getSession("e05-corrupt"))
            val page = ArtistBulkDurableSessionStore(db).queryHistoricalPage(libraryId, pageSize = 20)
            assertEquals("e05-session-00", page.entries.first().sessionId)
        }
        compose.onNodeWithTag("ae_options_back").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("ae_top_back").performClick()
        compose.onNodeWithTag("artist_batch_center").assertDoesNotExist()
    }

    private fun scrollTo(tag: String) {
        compose.onNodeWithTag("ae_options_list").performScrollToNode(hasTestTag(tag))
    }

    private object EmptySelectionStore : ArtistEnrichmentSelectionStore {
        override suspend fun load(libraryId: String, credit: String, albumIds: List<String>) = null
        override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) =
            error("not used")
        override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) = error("not used")
    }

    private object EmptyArtworkStore : ArtistArtworkStore {
        override suspend fun load(anchor: ArtistIdentityAnchor): List<ArtistArtworkSelection> = emptyList()
        override suspend fun loadAsset(assetId: String): ArtistArtworkSelection? = null
        override suspend fun save(anchor: ArtistIdentityAnchor, candidate: ArtistArtworkCandidate,
            slot: ArtworkSlot, downloaded: DownloadedArtwork, focus: ArtworkFocus, manuallyChosen: Boolean): ArtistArtworkSelection =
            error("not used")
        override suspend fun updateFocus(anchor: ArtistIdentityAnchor, slot: ArtworkSlot, focus: ArtworkFocus) = false
        override suspend fun clear(anchor: ArtistIdentityAnchor) = Unit
        override suspend fun counts(): Pair<Int, Int> = 0 to 0
    }
}
