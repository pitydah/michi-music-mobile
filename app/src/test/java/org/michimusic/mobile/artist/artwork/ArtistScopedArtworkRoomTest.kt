package org.michimusic.mobile.artist.artwork

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkLinkRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Room/observer tests. Requires Gradle and the generated Android database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArtistScopedArtworkRoomTest {
    private lateinit var db: ArtistEnrichmentCacheDatabase
    private lateinit var store: RoomArtistArtworkStore
    private val dao get() = db.artistEnrichmentDao()
    private val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val otherMbid = "0b8f1d56-75d5-4b34-a216-004f4c4b5720"
    private val anchor = ArtistIdentityAnchor("lib", "artist", "group", mbid, "Q48284", "Artist")
    private val unrelated = ArtistIdentityAnchor("lib", "other", "other-group", otherMbid, "Q1", "Other")
    private val thumb = ArtworkSlot.ARTIST_THUMB
    @Before fun setup() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java).build()
        store = RoomArtistArtworkStore(db, context)
    }
    @After fun cleanup() = db.close()
    private suspend fun seed(owner: ArtistIdentityAnchor = anchor, slot: ArtworkSlot = thumb,
        letter: String = "a", attribution: String = "Author"): ArtistArtworkLinkRecord {
        val hash = letter.repeat(64)
        val assetId = "sha256:$hash"
        val asset = ArtistArtworkAssetRecord(assetId, owner.confirmedMbid, owner.verifiedQid, "COMMONS_P18",
            "https://commons.wikimedia.org/wiki/File:Artist.jpg", "https://upload.wikimedia.org/wikipedia/commons/a/a0/Artist.jpg",
            "artist-artwork/$hash.jpg", hash, "image/jpeg", 800, 800, "CC BY-SA 2.0",
            "https://creativecommons.org/licenses/by-sa/2.0/", attribution, "VERIFIED_QID_REFERENCE", 1)
        val link = ArtistArtworkLinkRecord(owner.libraryId, owner.creditKey, owner.albumGroupKey, slot.name,
            owner.confirmedMbid, assetId, owner.verifiedQid, asset.source, asset.sourcePageUrl, asset.imageUrl,
            asset.licenseId, asset.licenseUrl, attribution, asset.evidence, 1)
        dao.putArtworkAsset(asset)
        dao.putArtworkLink(link)
        dao.putArtworkSelection(ArtistArtworkSelectionRecord(owner.libraryId, owner.creditKey, owner.albumGroupKey,
            slot.name, assetId, owner.confirmedMbid, .5f, .5f, false, 1, 1))
        return link
    }
    private suspend fun snapshot(slot: ArtworkSlot = thumb) =
        requireNotNull(store.readPresentationArtworkStamps(listOf(anchor), slot)).single()

    @Test fun unrelatedArtistAndHeroDoNotChangeThumbSnapshot() = runBlocking {
        seed(); val before = snapshot()
        seed(unrelated, letter = "b"); seed(slot = ArtworkSlot.ARTIST_HERO, letter = "c")
        assertEquals(before, snapshot())
    }
    @Test fun provenanceChangeIsVisibleWithoutRevisionBump() = runBlocking {
        val link = seed(); val before = snapshot()
        dao.putArtworkLink(link.copy(attribution = "Updated"))
        val after = snapshot()
        assertEquals(before.row, after.row); assertNotEquals(before, after)
    }
    @Test fun foreignReplacementIsNotAnAbsentSlot() = runBlocking {
        seed()
        val before = snapshot()
        dao.putArtworkSelection(before.row!!.copy(confirmedMbid = otherMbid))
        val after = snapshot()
        assertEquals(otherMbid, after.row?.confirmedMbid)
        assertFalse(after.matchesIdentity()); assertNull(after.presentation)
    }
    @Test fun assetAndLinkObservationDoesNotDependOnRevisionCounter() = runBlocking {
        val link = seed(); val ready = CompletableDeferred<Unit>()
        withTimeout(5_000) {
            val signals = async {
                store.observePresentationArtworkInvalidations(listOf(anchor.libraryId))
                    .onEach { ready.complete(Unit) }.take(2).toList()
            }
            ready.await()
            dao.putArtworkLink(link.copy(attribution = "Changed directly"))
            assertEquals(2, signals.await().size)
        }
    }
    @Test fun batchSnapshotReadsBothSlotsAndKeepsExplicitAbsence() = runBlocking {
        seed()
        val before = store.readBatchArtworkStamps(anchor)!!
        assertEquals(ArtworkSlot.entries.toList(), before.map { it.slot })
        assertEquals(snapshot(), before.first())
        assertNull(before.last().row)
        seed(slot = ArtworkSlot.ARTIST_HERO, letter = "c")
        val after = store.readBatchArtworkStamps(anchor)!!
        assertEquals(before.first(), after.first()); assertNotNull(after.last().row)
    }
    @Test fun batchSnapshotDetectsForeignHeroWithoutConvertingItToMissing() = runBlocking {
        seed(); seed(slot = ArtworkSlot.ARTIST_HERO, letter = "c")
        val hero = store.readBatchArtworkStamps(anchor)!!.last()
        dao.putArtworkSelection(hero.row!!.copy(confirmedMbid = otherMbid))
        val foreign = store.readBatchArtworkStamps(anchor)!!.last()
        assertEquals(otherMbid, foreign.row?.confirmedMbid)
        assertFalse(foreign.matchesIdentity()); assertNull(foreign.presentation)
    }

}
