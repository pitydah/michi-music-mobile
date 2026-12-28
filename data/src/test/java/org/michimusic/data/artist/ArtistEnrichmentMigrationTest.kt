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
import java.security.MessageDigest

/** v1 -> v2 preserves previously selected artists; no destructive migration is permitted. */
@RunWith(RobolectricTestRunner::class)
class ArtistEnrichmentMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ArtistEnrichmentCacheDatabase::class.java,
    )
    @Test fun v11ToV19MigrationValidatesTheExportedSchemaAndPreservesTheArtist() {
        val name = "artist-migration-11-19-${System.nanoTime()}.db"
        val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        helper.createDatabase(name, 11).apply {
            execSQL("""
                INSERT INTO `artist_enrichment`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`confirmedMbid`,`profileJson`,
                     `savedAtMs`,`staleAfterMs`,`source`,`albumIdsJson`)
                VALUES('lib-local','artist','group','$mbid','{}',1,2,'manual','["album-a"]')
            """.trimIndent())
            close()
        }
        val migrated = helper.runMigrationsAndValidate(
            name, 20, true,
            ArtistEnrichmentCacheDatabase.MIGRATION_11_12,
            ArtistEnrichmentCacheDatabase.MIGRATION_12_13,
            ArtistEnrichmentCacheDatabase.MIGRATION_13_14,
            ArtistEnrichmentCacheDatabase.MIGRATION_14_15,
            ArtistEnrichmentCacheDatabase.MIGRATION_15_16,
            ArtistEnrichmentCacheDatabase.MIGRATION_16_17,
            ArtistEnrichmentCacheDatabase.MIGRATION_17_18,
            ArtistEnrichmentCacheDatabase.MIGRATION_18_19,
            ArtistEnrichmentCacheDatabase.MIGRATION_19_20,
        )
        try {
            migrated.query(
                "SELECT confirmedMbid, albumIdsJson FROM artist_enrichment " +
                    "WHERE libraryId='lib-local' AND creditKey='artist' AND albumGroupKey='group'",
            ).use { row ->
                assertTrue(row.moveToFirst())
                assertEquals(mbid, row.getString(0))
                assertEquals("[\"album-a\"]", row.getString(1))
            }
            migrated.query("PRAGMA table_info('artist_explicit_track_identity')").use { cursor ->
                val columns = mutableSetOf<String>()
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) columns += cursor.getString(nameIndex)
                assertTrue(columns.containsAll(
                    setOf("sourceContentSha256", "sourceContentBytes"),
                ))
            }
        } finally {
            migrated.close()
        }
    }

    @Test fun oldSelectedArtistSurvivesAddingPerTrackEvidenceTable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "artist-migration-${System.nanoTime()}.db"
        val legacy = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
        try {
            legacy.execSQL("""
                CREATE TABLE IF NOT EXISTS `artist_enrichment` (
                    `libraryId` TEXT NOT NULL, `creditKey` TEXT NOT NULL,
                    `albumGroupKey` TEXT NOT NULL, `confirmedMbid` TEXT NOT NULL,
                    `profileJson` TEXT NOT NULL, `savedAtMs` INTEGER NOT NULL,
                    `staleAfterMs` INTEGER NOT NULL, `source` TEXT NOT NULL,
                    `biographySourceUrl` TEXT, `portraitSourceUrl` TEXT,
                    `portraitLicense` TEXT, `portraitLicenseUrl` TEXT,
                    `portraitAttribution` TEXT,
                    PRIMARY KEY(`libraryId`, `creditKey`, `albumGroupKey`)
                )
            """.trimIndent())
            legacy.execSQL("""
                INSERT INTO `artist_enrichment`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`confirmedMbid`,`profileJson`,
                     `savedAtMs`,`staleAfterMs`,`source`)
                VALUES('lib-local','artist','group','bd6d4f63-5cd0-4d78-a292-167997794c21','{}',1,2,'manual')
            """.trimIndent())
            legacy.version = 1
        } finally { legacy.close() }
        val upgraded = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, name)
            .addMigrations(ArtistEnrichmentCacheDatabase.MIGRATION_1_2,
                ArtistEnrichmentCacheDatabase.MIGRATION_2_3,
                ArtistEnrichmentCacheDatabase.MIGRATION_3_4,
                ArtistEnrichmentCacheDatabase.MIGRATION_4_5,
                ArtistEnrichmentCacheDatabase.MIGRATION_5_6,
                ArtistEnrichmentCacheDatabase.MIGRATION_6_7,
                ArtistEnrichmentCacheDatabase.MIGRATION_7_8,
                ArtistEnrichmentCacheDatabase.MIGRATION_8_9,
                ArtistEnrichmentCacheDatabase.MIGRATION_9_10,
                ArtistEnrichmentCacheDatabase.MIGRATION_10_11,
                ArtistEnrichmentCacheDatabase.MIGRATION_11_12,
                ArtistEnrichmentCacheDatabase.MIGRATION_12_13,
                ArtistEnrichmentCacheDatabase.MIGRATION_13_14,
                ArtistEnrichmentCacheDatabase.MIGRATION_14_15,
                ArtistEnrichmentCacheDatabase.MIGRATION_15_16,
                ArtistEnrichmentCacheDatabase.MIGRATION_16_17,
                ArtistEnrichmentCacheDatabase.MIGRATION_17_18,
                ArtistEnrichmentCacheDatabase.MIGRATION_18_19,
                ArtistEnrichmentCacheDatabase.MIGRATION_19_20,
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22)
            .build()
        try {
            assertEquals("bd6d4f63-5cd0-4d78-a292-167997794c21",
                upgraded.artistEnrichmentDao().get("lib-local", "artist", "group")?.confirmedMbid)
            assertTrue(upgraded.artistEnrichmentDao().getTrackEvidence("lib-local", "local_1").isEmpty())
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun addingArtworkTablesPreservesExistingArtistSelection() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "artist-migration-2-3-${System.nanoTime()}.db"
        val legacy = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
        try {
            legacy.execSQL("""
                CREATE TABLE IF NOT EXISTS `artist_enrichment` (
                    `libraryId` TEXT NOT NULL, `creditKey` TEXT NOT NULL,
                    `albumGroupKey` TEXT NOT NULL, `confirmedMbid` TEXT NOT NULL,
                    `profileJson` TEXT NOT NULL, `savedAtMs` INTEGER NOT NULL,
                    `staleAfterMs` INTEGER NOT NULL, `source` TEXT NOT NULL,
                    `biographySourceUrl` TEXT, `portraitSourceUrl` TEXT,
                    `portraitLicense` TEXT, `portraitLicenseUrl` TEXT,
                    `portraitAttribution` TEXT,
                    PRIMARY KEY(`libraryId`, `creditKey`, `albumGroupKey`)
                )
            """.trimIndent())
            legacy.execSQL("""
                CREATE TABLE IF NOT EXISTS `artist_track_evidence` (
                    `libraryId` TEXT NOT NULL, `trackId` TEXT NOT NULL,
                    `field` TEXT NOT NULL, `ordinal` INTEGER NOT NULL,
                    `value` TEXT NOT NULL, `observedAtMs` INTEGER NOT NULL,
                    `source` TEXT NOT NULL,
                    PRIMARY KEY(`libraryId`, `trackId`, `field`, `ordinal`)
                )
            """.trimIndent())
            legacy.execSQL("CREATE INDEX IF NOT EXISTS `index_artist_track_evidence_libraryId_trackId` ON `artist_track_evidence` (`libraryId`, `trackId`)")
            legacy.execSQL("""
                INSERT INTO `artist_enrichment`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`confirmedMbid`,`profileJson`,
                     `savedAtMs`,`staleAfterMs`,`source`)
                VALUES('lib-local','artist','group','bd6d4f63-5cd0-4d78-a292-167997794c21','{}',1,2,'manual')
            """.trimIndent())
            legacy.version = 2
        } finally { legacy.close() }
        val upgraded = Room.databaseBuilder(context, ArtistEnrichmentCacheDatabase::class.java, name)
            .addMigrations(ArtistEnrichmentCacheDatabase.MIGRATION_1_2,
                ArtistEnrichmentCacheDatabase.MIGRATION_2_3,
                ArtistEnrichmentCacheDatabase.MIGRATION_3_4,
                ArtistEnrichmentCacheDatabase.MIGRATION_4_5,
                ArtistEnrichmentCacheDatabase.MIGRATION_5_6,
                ArtistEnrichmentCacheDatabase.MIGRATION_6_7,
                ArtistEnrichmentCacheDatabase.MIGRATION_7_8,
                ArtistEnrichmentCacheDatabase.MIGRATION_8_9,
                ArtistEnrichmentCacheDatabase.MIGRATION_9_10,
                ArtistEnrichmentCacheDatabase.MIGRATION_10_11,
                ArtistEnrichmentCacheDatabase.MIGRATION_11_12,
                ArtistEnrichmentCacheDatabase.MIGRATION_12_13,
                ArtistEnrichmentCacheDatabase.MIGRATION_13_14,
                ArtistEnrichmentCacheDatabase.MIGRATION_14_15,
                ArtistEnrichmentCacheDatabase.MIGRATION_15_16,
                ArtistEnrichmentCacheDatabase.MIGRATION_16_17,
                ArtistEnrichmentCacheDatabase.MIGRATION_17_18,
                ArtistEnrichmentCacheDatabase.MIGRATION_18_19,
                ArtistEnrichmentCacheDatabase.MIGRATION_19_20,
                ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                ArtistEnrichmentCacheDatabase.MIGRATION_21_22)
            .build()
        try {
            assertEquals("bd6d4f63-5cd0-4d78-a292-167997794c21",
                upgraded.artistEnrichmentDao().get("lib-local", "artist", "group")?.confirmedMbid)
            assertEquals(0, upgraded.artistEnrichmentDao().countArtworkSelections())
            assertEquals(0, upgraded.artistEnrichmentDao().countArtworkAssets())
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun v4SelectionsGainMonotonicRevisionWithoutLosingArtwork() = runBlocking {
        val mbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
        val name = "artist-migration-4-5-${System.nanoTime()}.db"
        helper.createDatabase(name, 4).apply {
            execSQL("""
                INSERT INTO `artist_artwork_asset`
                    (`assetId`,`confirmedMbid`,`verifiedQid`,`source`,`sourcePageUrl`,
                     `imageUrl`,`localRelativePath`,`sha256`,`mimeType`,`width`,`height`,
                     `licenseId`,`licenseUrl`,`attribution`,`evidence`,`downloadedAtMs`)
                VALUES('sha256:abc','$mbid','Q48284','COMMONS_P18',
                       'https://commons.wikimedia.org/wiki/File:Midnight_Oil.jpg',
                       'https://thumb.wikimedia.org/Midnight_Oil.jpg',
                       'artist-artwork/abc.jpg','abc','image/jpeg',1920,1280,
                       'CC BY-SA 2.0','https://creativecommons.org/licenses/by-sa/2.0/',
                       'Fab_Photo_29','VERIFIED_QID_REFERENCE',1)
            """.trimIndent())
            execSQL("""
                INSERT INTO `artist_artwork_link`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`slot`,`confirmedMbid`,
                     `assetId`,`verifiedQid`,`source`,`sourcePageUrl`,`imageUrl`,
                     `licenseId`,`licenseUrl`,`attribution`,`evidence`,`linkedAtMs`)
                VALUES('lib-a','artist','group','ARTIST_HERO','$mbid','sha256:abc',
                       'Q48284','COMMONS_P18',
                       'https://commons.wikimedia.org/wiki/File:Midnight_Oil.jpg',
                       'https://thumb.wikimedia.org/Midnight_Oil.jpg',
                       'CC BY-SA 2.0','https://creativecommons.org/licenses/by-sa/2.0/',
                       'Fab_Photo_29','VERIFIED_QID_REFERENCE',9)
            """.trimIndent())
            execSQL("""
                INSERT INTO `artist_artwork_selection`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`slot`,`assetId`,
                     `confirmedMbid`,`focusX`,`focusY`,`manuallyChosen`,`revision`,`updatedAtMs`)
                VALUES('lib-a','artist','group','ARTIST_HERO','sha256:abc',
                       '$mbid',0.5,0.45,1,7,9)
            """.trimIndent())
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 5, true, ArtistEnrichmentCacheDatabase.MIGRATION_4_5,
        )
        try {
            upgraded.query(
                "SELECT revision, updatedAtMs FROM artist_artwork_revision WHERE libraryId=?",
                arrayOf("lib-a"),
            ).use { revision ->
                assertTrue(revision.moveToFirst())
                assertEquals(1L, revision.getLong(0))
                assertEquals(9L, revision.getLong(1))
            }
            upgraded.query(
                "SELECT slot, manuallyChosen, focusY FROM artist_artwork_selection " +
                    "WHERE libraryId=? AND confirmedMbid=?",
                arrayOf("lib-a", mbid),
            ).use { selection ->
                assertTrue(selection.moveToFirst())
                assertEquals("ARTIST_HERO", selection.getString(0))
                assertEquals(1, selection.getInt(1))
                assertEquals(0.45f, selection.getFloat(2), 0.0001f)
            }
            upgraded.query(
                "SELECT attribution, licenseId FROM artist_artwork_link " +
                    "WHERE libraryId=? AND confirmedMbid=? AND slot=?",
                arrayOf("lib-a", mbid, "ARTIST_HERO"),
            ).use { link ->
                assertTrue(link.moveToFirst())
                assertEquals("Fab_Photo_29", link.getString(0))
                assertEquals("CC BY-SA 2.0", link.getString(1))
            }
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun v5RowsGainAlbumEvidenceColumnWithoutLosingTheProfile() = runBlocking {
        val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        val name = "artist-migration-5-6-${System.nanoTime()}.db"
        helper.createDatabase(name, 5).apply {
            execSQL("""
                INSERT INTO `artist_enrichment`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`confirmedMbid`,`profileJson`,
                     `savedAtMs`,`staleAfterMs`,`source`)
                VALUES('lib-a','artist','group','$mbid','{}',1,2,'manual')
            """.trimIndent())
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 6, true, ArtistEnrichmentCacheDatabase.MIGRATION_5_6,
        )
        try {
            upgraded.query(
                "SELECT confirmedMbid, albumIdsJson FROM artist_enrichment " +
                    "WHERE libraryId=? AND creditKey=? AND albumGroupKey=?",
                arrayOf("lib-a", "artist", "group"),
            ).use { row ->
                assertTrue(row.moveToFirst())
                assertEquals(mbid, row.getString(0))
                assertTrue(row.isNull(1))
            }
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun v6RowsGainMembershipFingerprintAndNormalizedRevisions() = runBlocking {
        val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        val name = "artist-migration-6-7-${System.nanoTime()}.db"
        helper.createDatabase(name, 6).apply {
            execSQL("""
                INSERT INTO `artist_enrichment`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`confirmedMbid`,`profileJson`,
                     `savedAtMs`,`staleAfterMs`,`source`,`albumIdsJson`)
                VALUES('lib-a','artist','group','$mbid','{}',1,2,'manual','["album-1"]')
            """.trimIndent())
            execSQL("""
                INSERT INTO `artist_artwork_selection`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`slot`,`assetId`,
                     `confirmedMbid`,`focusX`,`focusY`,`manuallyChosen`,`revision`,`updatedAtMs`)
                VALUES('lib-a','artist','group','ARTIST_THUMB','sha256:a',
                       '$mbid',0.4,0.6,1,9999999999999,9)
            """.trimIndent())
            execSQL("""
                INSERT INTO `artist_artwork_selection`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`slot`,`assetId`,
                     `confirmedMbid`,`focusX`,`focusY`,`manuallyChosen`,`revision`,`updatedAtMs`)
                VALUES('lib-a','artist','group','ARTIST_HERO','sha256:b',
                       '$mbid',0.5,0.45,0,2,9)
            """.trimIndent())
            execSQL("INSERT INTO `artist_artwork_revision` VALUES('lib-a',9999999999999,9)")
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 7, true, ArtistEnrichmentCacheDatabase.MIGRATION_6_7,
        )
        try {
            upgraded.query(
                "SELECT membershipFingerprint FROM artist_enrichment " +
                    "WHERE libraryId=? AND creditKey=? AND albumGroupKey=?",
                arrayOf("lib-a", "artist", "group"),
            ).use { row ->
                assertTrue(row.moveToFirst())
                assertEquals("group", row.getString(0))
            }
            upgraded.query(
                "SELECT revision, focusX, focusY, manuallyChosen FROM artist_artwork_selection " +
                    "WHERE libraryId=? ORDER BY rowid",
                arrayOf("lib-a"),
            ).use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(1L, rows.getLong(0))
                assertEquals(0.4f, rows.getFloat(1), 0.0001f)
                assertEquals(0.6f, rows.getFloat(2), 0.0001f)
                assertEquals(1, rows.getInt(3))
                assertTrue(rows.moveToNext())
                assertEquals(2L, rows.getLong(0))
            }
            upgraded.query(
                "SELECT revision FROM artist_artwork_revision WHERE libraryId=?",
                arrayOf("lib-a"),
            ).use { revision ->
                assertTrue(revision.moveToFirst())
                assertEquals(2L, revision.getLong(0))
            }
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun v7RowsAndArtworkSurviveAddingExplicitAssociationResolutions() = runBlocking {
        val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        val name = "artist-migration-7-8-${System.nanoTime()}.db"
        helper.createDatabase(name, 7).apply {
            execSQL(
                """
                INSERT INTO `artist_enrichment`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`confirmedMbid`,`profileJson`,
                     `savedAtMs`,`staleAfterMs`,`source`,`albumIdsJson`,`membershipFingerprint`)
                VALUES('lib-a','artist','historical-a','$mbid','{}',1,2,'manual',
                       '["album-a"]','current-membership')
                """.trimIndent(),
            )
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 8, true, ArtistEnrichmentCacheDatabase.MIGRATION_7_8,
        )
        try {
            upgraded.query(
                "SELECT confirmedMbid, albumGroupKey FROM artist_enrichment WHERE libraryId=?",
                arrayOf("lib-a"),
            ).use { row ->
                assertTrue(row.moveToFirst())
                assertEquals(mbid, row.getString(0))
                assertEquals("historical-a", row.getString(1))
            }
            upgraded.query("SELECT COUNT(*) FROM artist_association_resolution").use { count ->
                assertTrue(count.moveToFirst())
                assertEquals(0, count.getInt(0))
            }
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun v8FactsSurviveAndOnlyReproducibleExplicitMembershipBecomesAuthoritative() = runBlocking {
        val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        val otherMbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
        val trustedAssociation = membershipFingerprint("album-a")
        val uncertainAssociation = "legacy-uncertain-b"
        val combinedContext = membershipFingerprint("album-a", "album-b")
        val name = "artist-migration-8-9-${System.nanoTime()}.db"
        helper.createDatabase(name, 8).apply {
            execSQL(
                """
                INSERT INTO artist_enrichment
                    (libraryId,creditKey,albumGroupKey,confirmedMbid,profileJson,
                     savedAtMs,staleAfterMs,source,albumIdsJson,membershipFingerprint)
                VALUES('lib-a','artist','$trustedAssociation','$mbid','{}',11,22,
                       'musicbrainz-manual-selection','["album-a"]','$trustedAssociation')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO artist_enrichment
                    (libraryId,creditKey,albumGroupKey,confirmedMbid,profileJson,
                     savedAtMs,staleAfterMs,source,albumIdsJson,membershipFingerprint)
                VALUES('lib-a','artist','$uncertainAssociation','$otherMbid','{}',12,23,
                       'musicbrainz-manual-selection','["album-b"]','$combinedContext')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO artist_association_resolution
                    (libraryId,creditKey,membershipFingerprint,chosenAlbumGroupKey,
                     chosenMbid,evidence,confirmedAtMs)
                VALUES('lib-a','artist','$combinedContext','$trustedAssociation',
                       '$mbid','USER_EXPLICIT_CHOICE',13)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO artist_artwork_asset
                    (assetId,confirmedMbid,verifiedQid,source,sourcePageUrl,imageUrl,
                     localRelativePath,sha256,mimeType,width,height,licenseId,licenseUrl,
                     attribution,evidence,downloadedAtMs)
                VALUES('sha256:abc','$mbid','Q1','COMMONS_P18','https://commons/a',
                       'https://images/a','artist-artwork/a.png','abc','image/png',2,2,
                       'CC0','https://creativecommons.org/publicdomain/zero/1.0/',
                       'Artist','VERIFIED_QID_REFERENCE',10)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO artist_artwork_link
                    (libraryId,creditKey,albumGroupKey,slot,confirmedMbid,assetId,
                     verifiedQid,source,sourcePageUrl,imageUrl,licenseId,licenseUrl,
                     attribution,evidence,linkedAtMs)
                VALUES('lib-a','artist','$trustedAssociation','ARTIST_THUMB','$mbid',
                       'sha256:abc','Q1','COMMONS_P18','https://commons/a','https://images/a',
                       'CC0','https://creativecommons.org/publicdomain/zero/1.0/',
                       'Artist','VERIFIED_QID_REFERENCE',10)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO artist_artwork_selection
                    (libraryId,creditKey,albumGroupKey,slot,assetId,confirmedMbid,
                     focusX,focusY,manuallyChosen,revision,updatedAtMs)
                VALUES('lib-a','artist','$trustedAssociation','ARTIST_THUMB','sha256:abc',
                       '$mbid',0.25,0.75,1,4,10)
                """.trimIndent(),
            )
            close()
        }

        val upgraded = helper.runMigrationsAndValidate(
            name, 9, true, ArtistEnrichmentCacheDatabase.MIGRATION_8_9,
        )
        try {
            fun count(sql: String, args: Array<Any?> = emptyArray()): Int =
                upgraded.query(sql, args).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    cursor.getInt(0)
                }

            assertEquals(2, count("SELECT COUNT(*) FROM artist_enrichment"))
            assertEquals(2, count("SELECT COUNT(*) FROM durable_artist_association"))
            assertEquals(1, count("SELECT COUNT(*) FROM artist_album_credit_binding"))
            assertEquals(
                1,
                count(
                    "SELECT COUNT(*) FROM artist_album_credit_binding WHERE albumKey=? AND associationId=?",
                    arrayOf("album-a", trustedAssociation),
                ),
            )
            assertEquals(
                1,
                count(
                    "SELECT COUNT(*) FROM artist_membership_evidence WHERE albumKey=? AND status='INSUFFICIENT'",
                    arrayOf("album-b"),
                ),
            )
            assertEquals(1, count("SELECT COUNT(*) FROM artist_association_resolution"))
            assertEquals(1, count("SELECT COUNT(*) FROM artist_artwork_asset"))
            assertEquals(1, count("SELECT COUNT(*) FROM artist_artwork_link"))
            assertEquals(1, count("SELECT COUNT(*) FROM artist_artwork_selection"))
            assertEquals(0, count("SELECT COUNT(*) FROM pragma_foreign_key_check"))
            upgraded.query("PRAGMA integrity_check").use { integrity ->
                assertTrue(integrity.moveToFirst())
                assertEquals("ok", integrity.getString(0))
            }
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun migratingOverlappingTrustedAssociationsMustNotAssignSharedAlbumArbitrarily() = runBlocking {
        val x = membershipFingerprint("album-a", "album-b")
        val y = membershipFingerprint("album-b", "album-c")
        val mbidX = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        val mbidY = "05072650-4b05-4e8b-83d0-dba2576e306a"
        val name = "artist-migration-overlap-${System.nanoTime()}.db"
        helper.createDatabase(name, 8).apply {
            // Both rows individually pass the old fingerprint/source test.
            // Neither may win ownership of shared album B by cursor ordering.
            execSQL(
                """
                INSERT INTO artist_enrichment
                    (libraryId,creditKey,albumGroupKey,confirmedMbid,profileJson,
                     savedAtMs,staleAfterMs,source,albumIdsJson,membershipFingerprint)
                VALUES('lib-a','artist','$x','$mbidX','{}',11,22,
                       'musicbrainz-manual-selection','["album-a","album-b"]','$x')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO artist_enrichment
                    (libraryId,creditKey,albumGroupKey,confirmedMbid,profileJson,
                     savedAtMs,staleAfterMs,source,albumIdsJson,membershipFingerprint)
                VALUES('lib-a','artist','$y','$mbidY','{}',12,23,
                       'musicbrainz-manual-selection','["album-b","album-c"]','$y')
                """.trimIndent(),
            )
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 10, true,
            ArtistEnrichmentCacheDatabase.MIGRATION_8_9,
            ArtistEnrichmentCacheDatabase.MIGRATION_9_10,
        )
        try {
            fun count(sql: String): Int = upgraded.query(sql).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getInt(0)
            }
            assertEquals(2, count("SELECT COUNT(*) FROM artist_enrichment"))
            assertEquals(2, count("SELECT COUNT(*) FROM durable_artist_association"))
            assertEquals(0, count(
                "SELECT COUNT(*) FROM artist_album_credit_binding WHERE albumKey='album-b'",
            ))
            assertEquals(2, count(
                "SELECT COUNT(*) FROM artist_membership_evidence " +
                    "WHERE albumKey='album-b' AND status='INSUFFICIENT'",
            ))
            assertEquals(0, count(
                "SELECT COUNT(*) FROM artist_membership_evidence " +
                    "WHERE albumKey='album-b' AND status='CONFIRMED'",
            ))
            assertEquals(1, count(
                "SELECT COUNT(*) FROM artist_album_credit_binding " +
                    "WHERE albumKey='album-a' AND associationId='$x'",
            ))
            assertEquals(1, count(
                "SELECT COUNT(*) FROM artist_album_credit_binding " +
                    "WHERE albumKey='album-c' AND associationId='$y'",
            ))
            assertEquals(0, count("SELECT COUNT(*) FROM pragma_foreign_key_check"))
            upgraded.query("PRAGMA integrity_check").use { integrity ->
                assertTrue(integrity.moveToFirst())
                assertEquals("ok", integrity.getString(0))
            }
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun confirmedLegacyClaimCompetingWithInsufficientClaimMustNotCreateOwnership() = runBlocking {
        val trusted = membershipFingerprint("album-a", "album-b")
        val uncertain = membershipFingerprint("album-z")
        val name = "artist-migration-mixed-confidence-${System.nanoTime()}.db"
        helper.createDatabase(name, 8).apply {
            execSQL(
                """
                INSERT INTO artist_enrichment
                    (libraryId,creditKey,albumGroupKey,confirmedMbid,profileJson,
                     savedAtMs,staleAfterMs,source,albumIdsJson,membershipFingerprint)
                VALUES('lib-a','artist','$trusted','bd6d4f63-5cd0-4d78-a292-167997794c21','{}',11,22,
                       'musicbrainz-manual-selection','["album-a","album-b"]','$trusted')
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO artist_enrichment
                    (libraryId,creditKey,albumGroupKey,confirmedMbid,profileJson,
                     savedAtMs,staleAfterMs,source,albumIdsJson,membershipFingerprint)
                VALUES('lib-a','artist','$uncertain','05072650-4b05-4e8b-83d0-dba2576e306a','{}',12,23,
                       'musicbrainz-manual-selection','["album-b","album-c"]','$uncertain')
                """.trimIndent(),
            )
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 10, true,
            ArtistEnrichmentCacheDatabase.MIGRATION_8_9,
            ArtistEnrichmentCacheDatabase.MIGRATION_9_10,
        )
        try {
            fun count(sql: String): Int = upgraded.query(sql).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getInt(0)
            }
            assertEquals(0, count(
                "SELECT COUNT(*) FROM artist_album_credit_binding WHERE albumKey='album-b'",
            ))
            assertEquals(2, count(
                "SELECT COUNT(*) FROM artist_membership_evidence " +
                    "WHERE albumKey='album-b' AND status='INSUFFICIENT'",
            ))
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun sameMbidDistinctLegacyAssociationsMustNotCollapseIntoOneOwner() = runBlocking {
        val first = membershipFingerprint("album-a", "album-b")
        val second = membershipFingerprint("album-b", "album-c")
        val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        val name = "artist-migration-same-mbid-conflict-${System.nanoTime()}.db"
        helper.createDatabase(name, 8).apply {
            for ((association, albums) in listOf(
                first to "[\"album-a\",\"album-b\"]",
                second to "[\"album-b\",\"album-c\"]",
            )) {
                execSQL(
                    "INSERT INTO artist_enrichment " +
                        "(libraryId,creditKey,albumGroupKey,confirmedMbid,profileJson,savedAtMs," +
                        "staleAfterMs,source,albumIdsJson,membershipFingerprint) " +
                        "VALUES(?,?,?,?,?,?,?,?,?,?)",
                    arrayOf<Any>("lib-a", "artist", association, mbid, "{}", 10L, 100L,
                        "musicbrainz-manual-selection", albums, association),
                )
            }
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 10, true,
            ArtistEnrichmentCacheDatabase.MIGRATION_8_9,
            ArtistEnrichmentCacheDatabase.MIGRATION_9_10,
        )
        try {
            val bindings = upgraded.query(
                "SELECT COUNT(*) FROM artist_album_credit_binding WHERE albumKey='album-b'",
            ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) }
            assertEquals(0, bindings)
        } finally {
            upgraded.close()
        }
    }


    @Test
    fun v9AlreadyInstalledConflictingLegacyBindingIsRepairedOnUpgradeToV10() = runBlocking {
        val x = membershipFingerprint("album-a", "album-b")
        val y = membershipFingerprint("album-b", "album-c")
        val mbidX = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        val mbidY = "05072650-4b05-4e8b-83d0-dba2576e306a"
        val name = "artist-migration-9-10-${System.nanoTime()}.db"
        helper.createDatabase(name, 9).apply {
            for ((id, mbid, albums) in listOf(
                Triple(x, mbidX, "[\"album-a\",\"album-b\"]"),
                Triple(y, mbidY, "[\"album-b\",\"album-c\"]"),
            )) {
                execSQL(
                    "INSERT INTO artist_enrichment " +
                        "(libraryId,creditKey,albumGroupKey,confirmedMbid,profileJson,savedAtMs," +
                        "staleAfterMs,source,albumIdsJson,membershipFingerprint) " +
                        "VALUES(?,?,?,?,?,?,?,?,?,?)",
                    arrayOf<Any>("lib-a", "artist", id, mbid, "{}", 10L, 100L,
                        "musicbrainz-manual-selection", albums, id),
                )
                execSQL(
                    "INSERT INTO durable_artist_association " +
                        "(libraryId,creditKey,associationId,identityAssociationId,createdAtMs,updatedAtMs) " +
                        "VALUES(?,?,?,?,?,?)",
                    arrayOf<Any>("lib-a", "artist", id, id, 10L, 10L),
                )
            }
            for ((album, association) in listOf(
                "album-a" to x, "album-b" to x, "album-c" to y,
            )) {
                execSQL(
                    "INSERT INTO artist_album_credit_binding " +
                        "(libraryId,albumKey,creditKey,associationId,evidenceType,confirmedAtMs) " +
                        "VALUES(?,?,?,?,?,?)",
                    arrayOf<Any>("lib-a", album, "artist", association, "LEGACY_EXPLICIT_CONTEXT", 10L),
                )
            }
            for ((album, association) in listOf(
                "album-a" to x, "album-b" to x, "album-b" to y, "album-c" to y,
            )) {
                execSQL(
                    "INSERT INTO artist_membership_evidence " +
                        "(libraryId,albumKey,creditKey,associationId,evidenceType,evidenceKey," +
                        "status,source,observedAtMs,confirmedAtMs) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    arrayOf<Any>("lib-a", album, "artist", association, "LEGACY_EXPLICIT_CONTEXT",
                        album, "CONFIRMED", "MIGRATION_V8", 10L, 10L),
                )
            }
            // A legitimate v9 user decision must not be undone by v10 repair.
            execSQL(
                "INSERT INTO artist_album_credit_binding " +
                    "(libraryId,albumKey,creditKey,associationId,evidenceType,confirmedAtMs) " +
                    "VALUES(?,?,?,?,?,?)",
                arrayOf<Any>("lib-a", "album-manual", "artist", x, "USER_EXPLICIT_BINDING", 20L),
            )
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 10, true, ArtistEnrichmentCacheDatabase.MIGRATION_9_10,
        )
        try {
            fun count(sql: String): Int = upgraded.query(sql).use { c ->
                assertTrue(c.moveToFirst())
                c.getInt(0)
            }
            assertEquals(2, count("SELECT COUNT(*) FROM artist_enrichment"))
            assertEquals(2, count("SELECT COUNT(*) FROM durable_artist_association"))
            assertEquals(0, count("SELECT COUNT(*) FROM artist_album_credit_binding WHERE albumKey='album-b'"))
            assertEquals(2, count("SELECT COUNT(*) FROM artist_membership_evidence " +
                "WHERE albumKey='album-b' AND status='INSUFFICIENT'"))
            assertEquals(0, count("SELECT COUNT(*) FROM artist_membership_evidence " +
                "WHERE albumKey='album-b' AND status='CONFIRMED'"))
            assertEquals(1, count("SELECT COUNT(*) FROM artist_album_credit_binding WHERE albumKey='album-a'"))
            assertEquals(1, count("SELECT COUNT(*) FROM artist_album_credit_binding WHERE albumKey='album-c'"))
            assertEquals(1, count("SELECT COUNT(*) FROM artist_album_credit_binding " +
                "WHERE albumKey='album-manual' AND evidenceType='USER_EXPLICIT_BINDING'"))
            assertEquals(0, count("SELECT COUNT(*) FROM pragma_foreign_key_check"))
            upgraded.query("PRAGMA integrity_check").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("ok", c.getString(0))
            }
        } finally {
            upgraded.close()
        }
    }

    @Test
    fun v9ManualReplacementOfTheContestedAlbumSurvivesLegacyRepair() = runBlocking {
        val x = membershipFingerprint("album-a", "album-b")
        val y = membershipFingerprint("album-b", "album-c")
        val name = "artist-migration-manual-conflict-${System.nanoTime()}.db"
        helper.createDatabase(name, 9).apply {
            for ((association, mbid) in listOf(
                x to "bd6d4f63-5cd0-4d78-a292-167997794c21",
                y to "05072650-4b05-4e8b-83d0-dba2576e306a",
            )) {
                execSQL(
                    "INSERT INTO artist_enrichment " +
                        "(libraryId,creditKey,albumGroupKey,confirmedMbid,profileJson,savedAtMs," +
                        "staleAfterMs,source,albumIdsJson,membershipFingerprint) " +
                        "VALUES(?,?,?,?,?,?,?,?,?,?)",
                    arrayOf<Any>("lib-a", "artist", association, mbid, "{}", 10L,
                        100L, "musicbrainz-manual-selection", "[]", association),
                )
                execSQL(
                    "INSERT INTO durable_artist_association " +
                        "(libraryId,creditKey,associationId,identityAssociationId,createdAtMs,updatedAtMs) " +
                        "VALUES(?,?,?,?,?,?)",
                    arrayOf<Any>("lib-a", "artist", association, association, 10L, 10L),
                )
                execSQL(
                    "INSERT INTO artist_membership_evidence " +
                        "(libraryId,albumKey,creditKey,associationId,evidenceType,evidenceKey," +
                        "status,source,observedAtMs,confirmedAtMs) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    arrayOf<Any>("lib-a", "album-b", "artist", association,
                        "LEGACY_EXPLICIT_CONTEXT", "album-b", "CONFIRMED", "MIGRATION_V8", 10L, 10L),
                )
            }
            execSQL(
                "INSERT INTO artist_album_credit_binding " +
                    "(libraryId,albumKey,creditKey,associationId,evidenceType,confirmedAtMs) " +
                    "VALUES(?,?,?,?,?,?)",
                arrayOf<Any>("lib-a", "album-b", "artist", y, "USER_EXPLICIT_REPLACEMENT", 20L),
            )
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 10, true, ArtistEnrichmentCacheDatabase.MIGRATION_9_10,
        )
        try {
            upgraded.query(
                "SELECT associationId, evidenceType FROM artist_album_credit_binding " +
                    "WHERE libraryId='lib-a' AND albumKey='album-b' AND creditKey='artist'",
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(y, c.getString(0))
                assertEquals("USER_EXPLICIT_REPLACEMENT", c.getString(1))
            }
            upgraded.query(
                "SELECT COUNT(*) FROM artist_membership_evidence " +
                    "WHERE albumKey='album-b' AND status='INSUFFICIENT'",
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(2, c.getInt(0))
            }
            assertEquals(0, upgraded.query("SELECT COUNT(*) FROM pragma_foreign_key_check").use {
                it.moveToFirst(); it.getInt(0)
            })
        } finally {
            upgraded.close()
        }
    }

    private fun membershipFingerprint(vararg albumKeys: String): String {
        val group = albumKeys.toSortedSet().joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256")
            .digest(group.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    @Test
    fun v3SelectionsGainMbidScopedLinksWithoutLosingProvenance() = runBlocking {
        val mbid = "bd6d4f63-5cd0-4d78-a292-167997794c21"
        val otherMbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
        val name = "artist-migration-3-4-${System.nanoTime()}.db"
        helper.createDatabase(name, 3).apply {
            execSQL("""
                INSERT INTO `artist_artwork_asset`
                    (`assetId`,`confirmedMbid`,`verifiedQid`,`source`,`sourcePageUrl`,
                     `imageUrl`,`localRelativePath`,`sha256`,`mimeType`,`width`,`height`,
                     `licenseId`,`licenseUrl`,`attribution`,`evidence`,`downloadedAtMs`)
                VALUES('sha256:abc','$mbid','Q48284','COMMONS_P18',
                       'https://commons.wikimedia.org/wiki/File:Midnight_Oil.jpg',
                       'https://thumb.wikimedia.org/Midnight_Oil.jpg',
                       'artist-artwork/abc.jpg','abc','image/jpeg',1920,1280,
                       'CC BY-SA 2.0','https://creativecommons.org/licenses/by-sa/2.0/',
                       'Fab_Photo_29','VERIFIED_QID_REFERENCE',1)
            """.trimIndent())
            execSQL("""
                INSERT INTO `artist_artwork_selection`
                    (`libraryId`,`creditKey`,`albumGroupKey`,`slot`,`assetId`,
                     `confirmedMbid`,`focusX`,`focusY`,`manuallyChosen`,`revision`,`updatedAtMs`)
                VALUES('lib-a','artist','group','ARTIST_THUMB','sha256:abc',
                       '$mbid',0.5,0.5,0,7,9)
            """.trimIndent())
            close()
        }
        val upgraded = helper.runMigrationsAndValidate(
            name, 4, true, ArtistEnrichmentCacheDatabase.MIGRATION_3_4,
        )
        try {
            upgraded.query(
                "SELECT assetId, licenseId, attribution FROM artist_artwork_link " +
                    "WHERE libraryId=? AND creditKey=? AND albumGroupKey=? AND slot=? AND confirmedMbid=?",
                arrayOf("lib-a", "artist", "group", "ARTIST_THUMB", mbid),
            ).use { link ->
                assertTrue(link.moveToFirst())
                assertEquals("sha256:abc", link.getString(0))
                assertEquals("CC BY-SA 2.0", link.getString(1))
                assertEquals("Fab_Photo_29", link.getString(2))
            }
            fun selectionCount(selectedMbid: String): Int = upgraded.query(
                "SELECT COUNT(*) FROM artist_artwork_selection " +
                    "WHERE libraryId=? AND creditKey=? AND albumGroupKey=? AND confirmedMbid=?",
                arrayOf("lib-a", "artist", "group", selectedMbid),
            ).use { count ->
                assertTrue(count.moveToFirst())
                count.getInt(0)
            }
            assertEquals(1, selectionCount(mbid))
            assertEquals(0, selectionCount(otherMbid))
        } finally {
            upgraded.close()
        }
    }
}
