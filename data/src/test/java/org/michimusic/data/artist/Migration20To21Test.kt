package org.michimusic.data.artist

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Validates ArtistEnrichmentCacheDatabase MIGRATION_20_21 and new homonym/veto/session DAOs. */
@RunWith(RobolectricTestRunner::class)
class Migration20To21Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ArtistEnrichmentCacheDatabase::class.java,
    )

    @Test
    fun v20ToV21PreservesPriorIdentityAndEnrichmentDataAndValidatesSchema() = runBlocking {
        val name = "artist-migration-20-21-${System.nanoTime()}.db"
        val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        helper.createDatabase(name, 20).apply {
            execSQL(
                """
                INSERT INTO `artist_enrichment`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`confirmedMbid`,`profileJson`,
                     `savedAtMs`,`staleAfterMs`,`source`,`albumIdsJson`)
                VALUES('lib-a','artist-ext','grp-1','$mbid','{"mbid":"$mbid","name":"Artist Ext","biography":"Bio"}',100,200,'manual','["alb-1"]')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO `artist_identity_group`
                    (`libraryId`,`identityId`,`preferredName`,`externalMbid`,`origin`,
                     `provenance`,`evidenceLevel`,`userLocked`,`revision`,`updatedAtMs`)
                VALUES('lib-a','id-local','Local Band',NULL,'LOCAL_USER_MERGED','user_manual_local','LOCAL_ONLY',1,1,100)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO `artist_identity_alias`
                    (`libraryId`,`creditKey`,`literalCredit`,`identityId`,`occurrenceCount`,`revision`)
                VALUES('lib-a','Local Band','Local Band','id-local',3,1)
                """.trimIndent(),
            )
            // Catalog D (E48): shared asset, manual locked portrait, and applied merge journal.
            execSQL(
                """
                INSERT INTO `artist_artwork_asset`
                    (`assetId`,`confirmedMbid`,`verifiedQid`,`source`,`sourcePageUrl`,`imageUrl`,
                     `localRelativePath`,`sha256`,`mimeType`,`width`,`height`,`licenseId`,
                     `licenseUrl`,`attribution`,`evidence`,`downloadedAtMs`)
                VALUES('asset-shared','$mbid','Q123','COMMONS_P18','https://commons.wikimedia.org/wiki/File:T.jpg',
                       'https://upload.wikimedia.org/T.jpg','artist-artwork/shared.jpg','0000','image/jpeg',
                       800,800,'CC BY 4.0','https://creativecommons.org/licenses/by/4.0/','Attr','VERIFIED_QID_REFERENCE',100)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO `artist_artwork_selection`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`slot`,`assetId`,`confirmedMbid`,
                     `focusX`,`focusY`,`manuallyChosen`,`revision`,`updatedAtMs`)
                VALUES('lib-a','artist-ext','grp-1','ARTIST_THUMB','asset-shared','$mbid',0.5,0.5,1,5,100)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO `artist_artwork_selection`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`slot`,`assetId`,`confirmedMbid`,
                     `focusX`,`focusY`,`manuallyChosen`,`revision`,`updatedAtMs`)
                VALUES('lib-a','artist-ext-2','grp-2','ARTIST_THUMB','asset-shared','$mbid',0.5,0.5,0,2,100)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO `artist_identity_merge_journal`
                    (`journalId`,`libraryId`,`targetIdentityId`,`beforeBindingsJson`,`afterBindingsJson`,
                     `affectedManualSlotsJson`,`catalogueEpoch`,`status`,`createdAtMs`,`undoneAtMs`)
                VALUES('j-1','lib-a','id-local','[]','[]','[]',1,'APPLIED',100,NULL)
                """.trimIndent(),
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            name,
            21,
            true,
            ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
        )
        migrated.close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, name)
            .addMigrations(
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
            )
            .build()
        try {
            // Existing v20 rows survive untouched (including Catalog D manual slot, shared asset & journal).
            assertEquals(mbid, db.artistEnrichmentDao().get("lib-a", "artist-ext", "grp-1")?.confirmedMbid)
            assertEquals("Local Band", db.artistIdentityDao().getGroup("lib-a", "id-local")?.preferredName)
            assertEquals(3, db.artistIdentityDao().getAliases("lib-a").single().occurrenceCount)
            assertEquals(1, db.artistEnrichmentDao().getArtworkSelections("lib-a", "artist-ext", "grp-1", mbid).count { it.manuallyChosen })
            assertEquals("asset-shared", db.artistEnrichmentDao().getArtworkSelections("lib-a", "artist-ext-2", "grp-2", mbid).single().assetId)
            assertEquals("APPLIED", db.artistIdentityDao().getJournalForLibrary("lib-a").single().status)

            // Homonyms with identical literal credit in the same library persist via album bindings.
            val g1 = ArtistIdentityGroupRecord(
                "lib-a", "id-hom-1", "Echo", "11111111-1111-4111-8111-111111111111",
                "EXTERNAL_VERIFIED", "MUSICBRAINZ_ARTIST_PROFILE", "ARTIST_PROFILE_RESOLVED",
                userLocked = true, revision = 1, updatedAtMs = 200,
            )
            val g2 = ArtistIdentityGroupRecord(
                "lib-a", "id-hom-2", "Echo", "22222222-2222-4222-8222-222222222222",
                "EXTERNAL_VERIFIED", "MUSICBRAINZ_ARTIST_PROFILE", "ARTIST_PROFILE_RESOLVED",
                userLocked = true, revision = 1, updatedAtMs = 201,
            )
            db.artistIdentityDao().insertGroupIfAbsent(g1)
            db.artistIdentityDao().insertGroupIfAbsent(g2)
            db.artistIdentityDao().upsertAlbumBindings(
                listOf(
                    ArtistIdentityAlbumBindingRecord("lib-a", "alb-echo-1", "Echo", "Echo", "id-hom-1", "ARTIST_PROFILE_RESOLVED", 1, 200),
                    ArtistIdentityAlbumBindingRecord("lib-a", "alb-echo-2", "Echo", "Echo", "id-hom-2", "ARTIST_PROFILE_RESOLVED", 1, 201),
                ),
            )
            val bindings = db.artistIdentityDao().getAlbumBindingsForCredit("lib-a", "Echo")
            assertEquals(2, bindings.size)
            assertEquals("id-hom-1", bindings.first { it.albumKey == "alb-echo-1" }.identityId)
            assertEquals("id-hom-2", bindings.first { it.albumKey == "alb-echo-2" }.identityId)

            // Veto persistence.
            val veto = ArtistIdentityVetoRecord(
                "lib-a", "a\u0000b", "Echo", "echo", "alb-echo-1", "alb-echo-2", "USER_KEEP_SEPARATE", 300, true,
            )
            db.artistIdentityDao().upsertVeto(veto)
            assertEquals(1, db.artistIdentityDao().getActiveVetoes("lib-a").size)
            assertEquals(1, db.artistIdentityDao().deactivateVeto("lib-a", "a\u0000b"))
            assertTrue(db.artistIdentityDao().getActiveVetoes("lib-a").isEmpty())

            // Durable enrichment session + generation fencing + user field exclusion.
            val sessionDao = db.artistEnrichmentSessionDao()
            val session = ArtistEnrichmentSessionRecord(
                sessionId = "sess-1",
                libraryScopeKey = "one:lib-a",
                mode = "INTELLIGENT",
                allowIdentifyPending = true,
                allowSendTitlesForDisambiguation = true,
                allowBiography = true,
                allowPortrait = true,
                allowHero = true,
                rootSourceId = "saf:root1",
                rootEpoch = 1,
                catalogRevision = 2,
                selectionEpoch = 3,
                status = "RUNNING",
                approvalCount = 0,
                consentIssuedAtMs = 1000,
                consentExpiresAtMs = 61000,
                quotaRetryAtMs = 0,
                workerGeneration = 2,
                createdAtMs = 1000,
                updatedAtMs = 1000,
            )
            val unit = ArtistEnrichmentUnitRecord(
                sessionId = "sess-1",
                unitId = "u-1",
                libraryId = "lib-a",
                unitKind = "GROUP_PROPOSAL",
                displayName = "Test",
                creditsJson = "[\"Test\"]",
                albumIdsJson = "[\"alb-1\"]",
                trackIdsJson = "[\"t-1\"]",
                classification = "ALTA_CONFIANZA",
                evidenceLevel = "ARTIST_PROFILE_RESOLVED",
                proposedMbid = mbid,
                proposedPreferredName = "Test",
                approvalState = "PENDING",
                bioStatus = "PENDING",
                portraitStatus = "PENDING",
                heroStatus = "PENDING",
                workerGeneration = 2,
                updatedAtMs = 1000,
            )
            sessionDao.replaceSessionAndUnits(session, listOf(unit))
            // Stale worker generation 1 cannot overwrite generation 2.
            assertEquals(0, sessionDao.updateHeroStatusGuarded("sess-1", "u-1", "READY", null, 1, 1005))
            assertEquals("PENDING", sessionDao.getUnit("sess-1", "u-1")?.heroStatus)
            // Current generation 2 succeeds.
            assertEquals(1, sessionDao.updateHeroStatusGuarded("sess-1", "u-1", "READY", null, 2, 1010))
            assertEquals("READY", sessionDao.getUnit("sess-1", "u-1")?.heroStatus)
            // Excluded hero blocks even current generation 2 from re-populating it (E65).
            assertEquals(1, sessionDao.setHeroExcluded("sess-1", "u-1", true, 1020))
            assertEquals(0, sessionDao.updateHeroStatusGuarded("sess-1", "u-1", "READY", null, 2, 1030))
            assertEquals("EXCLUDED", sessionDao.getUnit("sess-1", "u-1")?.heroStatus)
            // Verify non-existent lookup.
            assertNull(sessionDao.getUnit("sess-1", "missing"))
            assertNotNull(sessionDao.latestSessionForScope("one:lib-a"))
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
