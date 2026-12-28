package org.michimusic.data.artist

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Validates ArtistEnrichmentCacheDatabase MIGRATION_21_22 (AE-AUD07 / E65):
 * preserves all v21 sessions, units, vetoes, bindings, and enrichment data while
 * creating the durable cross-session `artist_enrichment_field_exclusion` table.
 */
@RunWith(RobolectricTestRunner::class)
class Migration21To22Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ArtistEnrichmentCacheDatabase::class.java,
    )

    @Test
    fun v21ToV22PreservesSessionsUnitsVetoesAndSupportsDurableFieldExclusions() = runBlocking {
        val name = "artist-migration-21-22-${System.nanoTime()}.db"
        helper.createDatabase(name, 21).apply {
            execSQL(
                """
                INSERT INTO `artist_enrichment_session`
                    (`sessionId`,`libraryScopeKey`,`mode`,`allowIdentifyPending`,
                     `allowSendTitlesForDisambiguation`,`allowBiography`,`allowPortrait`,`allowHero`,
                     `rootSourceId`,`rootEpoch`,`catalogRevision`,`selectionEpoch`,`status`,
                     `approvalCount`,`consentIssuedAtMs`,`consentExpiresAtMs`,`quotaRetryAtMs`,
                     `workerGeneration`,`createdAtMs`,`updatedAtMs`)
                VALUES('s-1','one:lib-a','INTELLIGENT',1,1,1,1,1,'local',1,2,3,'COMPLETED',
                       1,1000,2000,0,4,1000,1500)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO `artist_enrichment_unit`
                    (`sessionId`,`unitId`,`libraryId`,`unitKind`,`displayName`,`creditsJson`,
                     `albumIdsJson`,`trackIdsJson`,`classification`,`evidenceLevel`,`proposedMbid`,
                     `proposedPreferredName`,`candidatesJson`,`approvalState`,`identityId`,
                     `associationId`,`bioStatus`,`portraitStatus`,`heroStatus`,
                     `bioExcludedByUser`,`portraitExcludedByUser`,`heroExcludedByUser`,
                     `explanationEs`,`localEvidenceJson`,`workerGeneration`,`updatedAtMs`)
                VALUES('s-1','u-1','lib-a','CONFIRMED_IDENTITY','a-ha','["a-ha"]','["alb-1"]',
                       '["t-1"]','RESUELTA','ARTIST_PROFILE_RESOLVED',
                       '000003e9-0000-4000-8000-0000000003e9','a-ha','[]','APPLIED',
                       'aid-1','assoc-1','READY','READY','EXCLUDED',0,0,1,'ok','{}',4,1500)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO `artist_identity_veto`
                    (`libraryId`,`vetoPairKey`,`leftCreditKey`,`rightCreditKey`,
                     `leftAlbumScope`,`rightAlbumScope`,`reason`,`createdAtMs`,`active`)
                VALUES('lib-a','a\u0000b','a','b','','','USER_KEEP_SEPARATE',1200,1)
                """.trimIndent(),
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            name,
            22,
            true,
            ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
        )
        migrated.close()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, name)
            .addMigrations(ArtistEnrichmentCacheDatabase.MIGRATION_21_22)
            .build()
        try {
            val sessionDao = db.artistEnrichmentSessionDao()
            assertEquals("COMPLETED", sessionDao.getSession("s-1")?.status)
            assertEquals(true, sessionDao.getUnit("s-1", "u-1")?.heroExcludedByUser)
            assertEquals(1, db.artistIdentityDao().getActiveVetoes("lib-a").size)

            sessionDao.upsertFieldExclusions(
                listOf(
                    ArtistEnrichmentFieldExclusionRecord(
                        libraryId = "lib-a",
                        targetKey = "credit:a-ha",
                        field = "HERO",
                        excluded = true,
                        updatedAtMs = 2000L,
                        active = true,
                    ),
                ),
            )
            val active = sessionDao.getActiveFieldExclusions("lib-a")
            assertEquals(1, active.size)
            assertEquals("HERO", active.single().field)

            // Guarded updates must reject stale workerGeneration.
            val staleCount = sessionDao.updateUnitApprovalGuarded(
                sessionId = "s-1",
                unitId = "u-1",
                approvalState = "EXCLUDED",
                preferredName = null,
                expectedGeneration = 3L,
                updatedAtMs = 2100L,
            )
            assertEquals(0, staleCount)
            assertEquals("APPLIED", sessionDao.getUnit("s-1", "u-1")?.approvalState)

            val freshOk = sessionDao.replaceUnitIfGenerationMatches(
                sessionId = "s-1",
                expectedGeneration = 4L,
                unit = sessionDao.getUnit("s-1", "u-1")!!.copy(explanationEs = "updated"),
            )
            assertTrue(freshOk)
            assertEquals("updated", sessionDao.getUnit("s-1", "u-1")?.explanationEs)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
