package org.michimusic.data.repository

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.UriPermission
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.cache.TrackDao
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SafMediaRepositoryTest {

    @Test
    fun createFolderWithoutPersistedWriteGrantNeverQueriesOrMutatesProvider() = runTest {
        val context = mockk<Context>()
        val resolver = mockk<ContentResolver>()
        val trackDao = mockk<TrackDao>(relaxed = true)
        val grant = mockk<UriPermission>()
        val tree = Uri.parse(
            "content://com.android.externalstorage.documents/tree/primary%3AMusic",
        )
        every { context.contentResolver } returns resolver
        every { resolver.persistedUriPermissions } returns listOf(grant)
        every { grant.uri } returns tree
        every { grant.isReadPermission } returns true
        every { grant.isWritePermission } returns false
        val result = SafMediaRepository(context, trackDao).createRootSubfolder(tree, "Jazz")
        assertEquals(MusicFolderCreationResult.PermissionDenied, result)
        io.mockk.verify(exactly = 0) { resolver.query(any(), any(), any(), any(), any()) }
    }

    @Test
    fun invalidFolderNameFailsBeforeAccessingStorageProvider() = runTest {
        val repo = SafMediaRepository(mockk(), mockk())
        assertEquals(
            MusicFolderCreationResult.InvalidName,
            repo.createRootSubfolder(Uri.parse("content://example/tree/x"), "../escape"),
        )
    }

    @Test
    fun `takePersistablePermission catches SecurityException and returns false`() {
        val context = mockk<Context>()
        val contentResolver = mockk<ContentResolver>()
        val trackDao = mockk<TrackDao>(relaxed = true)

        every { context.contentResolver } returns contentResolver
        val uri = Uri.parse("content://nonexistent.authority/item")
        every {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } throws SecurityException("No permission")

        val repo = SafMediaRepository(context, trackDao)
        assertFalse(repo.takePersistablePermission(uri))
    }


    @Test
    fun indexTreeRecursesAndWritesOnlyProviderScopedRows() = runTest {
        val tree = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMusic")
        val treeDocumentId = DocumentsContract.getTreeDocumentId(tree)
        val rootChildren = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocumentId)
        val folderChildren = DocumentsContract.buildChildDocumentsUriUsingTree(tree, "folder")
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, treeDocumentId)
        val context = mockk<Context>()
        val resolver = mockk<ContentResolver>()
        val grant = mockk<UriPermission>()
        val trackDao = mockk<TrackDao>(relaxed = true)
        every { grant.uri } returns tree
        every { grant.isReadPermission } returns true
        every { context.contentResolver } returns resolver
        every { resolver.persistedUriPermissions } returns listOf(grant)
        every { resolver.query(any(), any(), any(), any(), any()) } answers {
            when (firstArg<Uri>()) {
                document -> MatrixCursor(
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                ).apply { addRow(arrayOf("Mi música")) }
                rootChildren -> MatrixCursor(
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE,
                    ),
                ).apply {
                    addRow(arrayOf<Any?>("folder", "Rock", DocumentsContract.Document.MIME_TYPE_DIR, null))
                    addRow(arrayOf<Any?>("a", "Song.mp3", "audio/mpeg", 123L))
                }
                folderChildren -> MatrixCursor(
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE,
                    ),
                ).apply {
                    addRow(arrayOf<Any?>("b", "Other.flac", "audio/flac", 456L))
                }
                else -> null
            }
        }
        val rows = slot<List<org.michimusic.data.cache.CachedTrack>>()
        coEvery { trackDao.replaceForSourceWithEvidence(any(), capture(rows), any()) } returns Unit

        val result = SafMediaRepository(context, trackDao).indexTree(tree)

        assertTrue(result is TreeIndexResult.Success)
        result as TreeIndexResult.Success
        assertEquals(2, result.trackCount)
        assertEquals(customRootSourceId(tree), result.sourceId)
        assertEquals(listOf("Song", "Other"), rows.captured.map { it.title })
        assertTrue(rows.captured.all { it.sourceId == result.sourceId })
        assertTrue(rows.captured.map { it.id }.toSet().size == 2)
    }

    @Test
    fun indexTreeReportsRevokedGrantInsteadOfEmptySuccess() = runTest {
        val context = mockk<Context>()
        val contentResolver = mockk<ContentResolver>()
        val trackDao = mockk<TrackDao>(relaxed = true)
        val uri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMusic")
        every { context.contentResolver } returns contentResolver
        every { contentResolver.persistedUriPermissions } returns emptyList()
        every {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } throws SecurityException("revoked")

        val result = SafMediaRepository(context, trackDao).indexTree(uri)

        assertEquals(TreeIndexResult.PermissionDenied, result)
    }

    @Test
    fun `R22_AUD_12_clearSourceWithAuthority cleans only removed SAF memberships and preserves LOCAL and disconnected`() = runTest {
        val ctx: Context = androidx.test.core.app.ApplicationProvider.getApplicationContext()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(ctx, org.michimusic.data.cache.MichiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val musicRepo = DefaultMusicLibraryRepository(
                libraryDao = db.libraryDao(),
                identityDao = db.trackIdentityDao(),
                locationDao = db.trackLocationDao(),
                membershipDao = db.libraryMembershipDao(),
            )
            val safRepo = SafMediaRepository(ctx, db.trackDao(), musicLibraryRepository = musicRepo)
            val libId = org.michimusic.data.cache.MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID
            val removedSource = "safroot_removed123"
            val activeSource = "safroot_active456"

            val localTrack = org.michimusic.core.models.Track(
                id = "local_1", title = "Local Song", artist = "Art",
                source = org.michimusic.core.models.TrackSource.LOCAL, sourceId = "ms",
                filepath = "content://media/1",
            )
            val safRemovedTrack = org.michimusic.core.models.Track(
                id = "safroot_track_old", title = "Removed SAF", artist = "Art",
                source = org.michimusic.core.models.TrackSource.LOCAL, sourceId = removedSource,
                filepath = "content://saf/old/1",
            )
            val safSharedActiveTrack = org.michimusic.core.models.Track(
                id = "safroot_track_shared", title = "Active SAF", artist = "Art",
                source = org.michimusic.core.models.TrackSource.LOCAL, sourceId = activeSource,
                filepath = "content://saf/active/1",
            )
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(localTrack), libId, origin = "LOCAL").isSuccess)
            assertTrue(musicRepo.reconcileLocalLibraryTracks(listOf(safRemovedTrack, safSharedActiveTrack), libId, origin = "SAF").isSuccess)
            db.trackDao().insertAll(
                listOf(
                    org.michimusic.data.cache.CachedTrack(id = safRemovedTrack.id, title = "Removed SAF", artist = "Art", album = "", duration = 1000L, filepath = safRemovedTrack.filepath, sourceId = removedSource),
                    org.michimusic.data.cache.CachedTrack(id = safSharedActiveTrack.id, title = "Active SAF", artist = "Art", album = "", duration = 1000L, filepath = safSharedActiveTrack.filepath, sourceId = removedSource),
                    org.michimusic.data.cache.CachedTrack(id = safSharedActiveTrack.id, title = "Active SAF", artist = "Art", album = "", duration = 1000L, filepath = safSharedActiveTrack.filepath, sourceId = activeSource),
                ),
            )

            // Disconnected (also default fail-closed) and temporarily inaccessible sources MUST NEVER delete anything.
            val defaultAuth = SafSourceRemovalAuthority(
                sourceId = removedSource,
                reason = SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
                expectedActiveSourceId = activeSource,
            )
            assertFalse(defaultAuth.allowsMembershipCleanup())
            assertTrue(safRepo.clearSourceWithAuthority(defaultAuth) { true }.isFailure)
            val disconnectedAuth = defaultAuth.copy(accessStatus = SafSourceAccessStatus.DISCONNECTED)
            assertTrue(safRepo.clearSourceWithAuthority(disconnectedAuth) { true }.isFailure)
            val inaccessibleAuth = disconnectedAuth.copy(accessStatus = SafSourceAccessStatus.TEMPORARILY_INACCESSIBLE)
            assertTrue(safRepo.clearSourceWithAuthority(inaccessibleAuth) { true }.isFailure)
            // Cannot remove the currently active source.
            val activeAuth = disconnectedAuth.copy(accessStatus = SafSourceAccessStatus.REMOVED_AUTHORIZED, expectedActiveSourceId = removedSource)
            assertTrue(safRepo.clearSourceWithAuthority(activeAuth) { true }.isFailure)

            // Cross-library safety: if another library also holds a membership for safRemovedTrack,
            // removing it from lib_device_local must NOT delete the global SAF track_location row.
            db.libraryDao().insertLibraryIfAbsent(
                org.michimusic.data.cache.LibraryEntity("lib_custom_other", "Other", "USER_CUSTOM", null, true),
            )
            db.libraryMembershipDao().addMembership(
                org.michimusic.data.cache.LibraryTrackCrossRef("lib_custom_other", safRemovedTrack.id, 1L, "SAF"),
            )

            // Authorized removal removes ONLY origin='SAF' membership in lib_device_local not in activeSource.
            val validAuth = SafSourceRemovalAuthority(
                sourceId = removedSource,
                reason = SafSourceRemovalReason.EXPLICIT_ROOT_REPLACED,
                accessStatus = SafSourceAccessStatus.REMOVED_AUTHORIZED,
                expectedActiveSourceId = activeSource,
            )
            val outcome = safRepo.clearSourceWithAuthority(validAuth) { true }
            assertTrue(outcome.isSuccess)
            assertEquals(1, outcome.getOrThrow())
            assertEquals(listOf("local_1"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "LOCAL"))
            assertEquals(listOf("safroot_track_shared"), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin(libId, "SAF"))
            // Cross-library membership & its global SAF location remain intact!
            assertEquals(listOf(safRemovedTrack.id), db.libraryMembershipDao().getTrackIdsForLibraryAndOrigin("lib_custom_other", "SAF"))
            assertEquals(1, db.trackLocationDao().getLocationsForTrack("safroot_track_old").size)
            // TrackIdentity row is preserved (never deleted).
            assertTrue(musicRepo.getTrackIdentity("safroot_track_old") != null)
            assertEquals(1, db.trackLocationDao().getLocationsForTrack("safroot_track_shared").size)
        } finally {
            db.close()
        }
    }
}
