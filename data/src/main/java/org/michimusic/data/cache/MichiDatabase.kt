package org.michimusic.data.cache

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CachedTrack::class,
        MetadataRevisionClock::class,
        MetadataAppliedTransaction::class,
        EmbeddedTagEvidence::class,
        MetadataPersonEvidence::class,
        CachedAlbum::class,
        CachedArtist::class,
        CachedPlaylist::class,
        ReplayGainEntity::class,
        HistoryEntity::class,
        PlayCountEntity::class,
        QueueEntity::class,
        SettingsEntity::class,
        LibraryEntity::class,
        TrackIdentityEntity::class,
        TrackLocationEntity::class,
        LibraryTrackCrossRef::class,
        PlaylistHeaderEntity::class,
        PlaylistEntryEntity::class,
        SyncProfileEntity::class,
        SyncManifestEntity::class,
        TransferCheckpointEntity::class,
        ApprovedSyncPlanEntity::class,
        LibraryExclusionEntity::class,
    ],
    version = 15,
    exportSchema = true,
)
abstract class MichiDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun metadataPersonEvidenceDao(): MetadataPersonEvidenceDao
    abstract fun libraryExclusionDao(): LibraryExclusionDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun replayGainDao(): ReplayGainDao
    abstract fun appDao(): AppDao
    abstract fun libraryDao(): LibraryDao
    abstract fun trackIdentityDao(): TrackIdentityDao
    abstract fun trackLocationDao(): TrackLocationDao
    abstract fun libraryMembershipDao(): LibraryMembershipDao
    abstract fun normalizedPlaylistDao(): NormalizedPlaylistDao
    abstract fun syncProfileDao(): SyncProfileDao
    abstract fun syncManifestDao(): SyncManifestDao
    abstract fun transferCheckpointDao(): TransferCheckpointDao
    abstract fun approvedSyncPlanDao(): ApprovedSyncPlanDao


    companion object {
        const val DEFAULT_DEVICE_LIBRARY_ID = "lib_device_local"

        val MIGRATION_14_15 = Migration(14, 15) { db ->
            ui9HistoryMigrationSql.forEach { db.execSQL(it) }
        }

        /**
         * Installs, or re-installs, the durable metadata revision infrastructure.
         *
         * Invariant: for one `(sourceId, trackId)` the clock is never behind the cached row, and the
         * next ordinary write always commits a revision strictly greater than both the row value and
         * the clock. An explicit advance (CAS commit, recovery restore) raises the clock to the
         * written revision instead of leaving it below the row, so a later ordinary write can never
         * collide with, or regress behind, the revision already published to the row.
         *
         * Trigger definitions are code rather than data: they are dropped and recreated on open so
         * already-shipped installations pick up the corrected bodies without migrating or rewriting
         * a single cached row. The drift repair afterwards only ever raises a lagging clock; it is a
         * no-op on a healthy database.
         */
        private fun createMetadataRevisionInfrastructure(db: SupportSQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `metadata_revision_clock` (
                    `sourceId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `revision` INTEGER NOT NULL,
                    PRIMARY KEY(`sourceId`, `trackId`)
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `metadata_applied_transaction` (
                    `transactionId` TEXT NOT NULL,
                    `sourceId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `uri` TEXT NOT NULL,
                    `originalRevision` INTEGER NOT NULL,
                    `committedRevision` INTEGER NOT NULL,
                    `candidateSha256` TEXT NOT NULL,
                    `candidateBytes` INTEGER NOT NULL,
                    `appliedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`transactionId`)
                )
            """.trimIndent())
            // Trigger bodies changed, so existing installations must not keep the old definitions.
            db.execSQL("DROP TRIGGER IF EXISTS `cached_tracks_revision_after_insert`")
            db.execSQL("DROP TRIGGER IF EXISTS `cached_tracks_revision_after_update`")
            db.execSQL("DROP TRIGGER IF EXISTS `cached_tracks_revision_after_explicit_advance`")
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS `cached_tracks_revision_after_insert`
                AFTER INSERT ON `cached_tracks`
                BEGIN
                    INSERT INTO `metadata_revision_clock`(`sourceId`,`trackId`,`revision`)
                    VALUES(
                        NEW.`sourceId`,
                        NEW.`id`,
                        CASE WHEN NEW.`metadataRevision` > 0 THEN NEW.`metadataRevision` ELSE 1 END
                    )
                    ON CONFLICT(`sourceId`,`trackId`) DO UPDATE
                    SET `revision`=CASE
                        WHEN `revision` < excluded.`revision` THEN excluded.`revision`+1
                        ELSE `revision`+1
                    END;
                    UPDATE `cached_tracks`
                    SET `metadataRevision`=(
                        SELECT `revision` FROM `metadata_revision_clock`
                        WHERE `sourceId`=NEW.`sourceId` AND `trackId`=NEW.`id`
                    )
                    WHERE `sourceId`=NEW.`sourceId` AND `id`=NEW.`id`;
                END
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS `cached_tracks_revision_before_update`
                BEFORE UPDATE ON `cached_tracks`
                WHEN NEW.`metadataRevision` < OLD.`metadataRevision`
                BEGIN
                    SELECT RAISE(ABORT, 'METADATA_REVISION_REGRESSION');
                END
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS `cached_tracks_revision_after_update`
                AFTER UPDATE ON `cached_tracks`
                WHEN NEW.`metadataRevision` <= OLD.`metadataRevision`
                BEGIN
                    INSERT OR IGNORE INTO `metadata_revision_clock`(`sourceId`,`trackId`,`revision`)
                    VALUES(NEW.`sourceId`,NEW.`id`,0);
                    UPDATE `metadata_revision_clock`
                    SET `revision`=CASE
                        WHEN `revision` < OLD.`metadataRevision` THEN OLD.`metadataRevision`+1
                        ELSE `revision`+1
                    END
                    WHERE `sourceId`=NEW.`sourceId` AND `trackId`=NEW.`id`;
                    UPDATE `cached_tracks`
                    SET `metadataRevision`=(
                        SELECT `revision` FROM `metadata_revision_clock`
                        WHERE `sourceId`=NEW.`sourceId` AND `trackId`=NEW.`id`
                    )
                    WHERE `sourceId`=NEW.`sourceId` AND `id`=NEW.`id`;
                END
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS `cached_tracks_revision_after_explicit_advance`
                AFTER UPDATE ON `cached_tracks`
                WHEN NEW.`metadataRevision` > OLD.`metadataRevision`
                BEGIN
                    INSERT OR IGNORE INTO `metadata_revision_clock`(`sourceId`,`trackId`,`revision`)
                    VALUES(NEW.`sourceId`,NEW.`id`,0);
                    UPDATE `metadata_revision_clock`
                    SET `revision`=CASE
                        WHEN `revision` < NEW.`metadataRevision` THEN NEW.`metadataRevision`
                        ELSE `revision`
                    END
                    WHERE `sourceId`=NEW.`sourceId` AND `trackId`=NEW.`id`;
                END
            """.trimIndent())
            db.execSQL("""
                CREATE TRIGGER IF NOT EXISTS `cached_tracks_revision_after_delete`
                AFTER DELETE ON `cached_tracks`
                BEGIN
                    INSERT INTO `metadata_revision_clock`(`sourceId`,`trackId`,`revision`)
                    VALUES(OLD.`sourceId`,OLD.`id`,1)
                    ON CONFLICT(`sourceId`,`trackId`) DO UPDATE
                    SET `revision`=`revision`+1;
                END
            """.trimIndent())
            // Heal a clock that a previous trigger definition left behind the published row.
            db.execSQL("""
                UPDATE `metadata_revision_clock`
                SET `revision`=(
                    SELECT `t`.`metadataRevision` FROM `cached_tracks` AS `t`
                    WHERE `t`.`sourceId`=`metadata_revision_clock`.`sourceId`
                        AND `t`.`id`=`metadata_revision_clock`.`trackId`
                )
                WHERE `revision` < (
                    SELECT `t`.`metadataRevision` FROM `cached_tracks` AS `t`
                    WHERE `t`.`sourceId`=`metadata_revision_clock`.`sourceId`
                        AND `t`.`id`=`metadata_revision_clock`.`trackId`
                )
            """.trimIndent())
        }

        val METADATA_REVISION_CALLBACK = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                createMetadataRevisionInfrastructure(db)
                seedDefaultDeviceLibrary(db)
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                createMetadataRevisionInfrastructure(db)
                seedDefaultDeviceLibrary(db)
            }
        }

        /** Ensures DEFAULT_DEVICE_LIBRARY_ID exists on fresh v15 installs as well as upgraded DBs (F01). */
        private fun seedDefaultDeviceLibrary(db: SupportSQLiteDatabase) {
            val now = System.currentTimeMillis()
            db.execSQL("""
                INSERT OR IGNORE INTO `libraries`(`libraryId`, `name`, `type`, `ownerId`, `isWritable`, `createdAt`, `updatedAt`)
                VALUES ('$DEFAULT_DEVICE_LIBRARY_ID', 'Este teléfono', 'DEVICE_LOCAL', NULL, 0, $now, $now)
            """.trimIndent())
        }

        val MIGRATION_13_14 = Migration(13, 14) { db ->
            db.execSQL(
                "ALTER TABLE `cached_tracks` ADD COLUMN " +
                    "`metadataRevision` INTEGER NOT NULL DEFAULT 0",
            )
            createMetadataRevisionInfrastructure(db)
            db.execSQL("""
                INSERT OR IGNORE INTO `metadata_revision_clock`(`sourceId`,`trackId`,`revision`)
                SELECT `sourceId`,`id`,1 FROM `cached_tracks`
            """.trimIndent())
            db.execSQL("""
                UPDATE `cached_tracks` SET `metadataRevision`=1
                WHERE `metadataRevision`=0
            """.trimIndent())
        }

        /** Additive metadata sidecar; never split historical scalar names. */
        val MIGRATION_12_13 = Migration(12, 13) { db ->
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `metadata_people_evidence` (
                    `sourceId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `sizeBytes` INTEGER NOT NULL,
                    `modifiedAt` INTEGER NOT NULL,
                    `sourceSha256` TEXT NOT NULL,
                    `artistCount` INTEGER NOT NULL,
                    `artistValues` TEXT NOT NULL,
                    `albumArtistCount` INTEGER NOT NULL,
                    `albumArtistValues` TEXT NOT NULL,
                    `receiptVersion` INTEGER NOT NULL,
                    PRIMARY KEY(`sourceId`, `trackId`),
                    FOREIGN KEY(`sourceId`, `trackId`) REFERENCES `cached_tracks`(`sourceId`, `id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE
                )
            """.trimIndent())
        }

        val MIGRATION_11_12 = Migration(11, 12) { db ->
            // Metadata-only sidecar. Cached track and playlist identities are untouched.
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `embedded_tag_evidence` (
                    `sourceId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `sizeBytes` INTEGER NOT NULL,
                    `modifiedAt` INTEGER NOT NULL,
                    `parserVersion` INTEGER NOT NULL,
                    `genre` TEXT NOT NULL,
                    `genreValues` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `artist` TEXT NOT NULL,
                    `album` TEXT NOT NULL,
                    `albumArtist` TEXT NOT NULL,
                    `composer` TEXT NOT NULL,
                    `trackNumber` INTEGER NOT NULL,
                    `trackTotal` INTEGER NOT NULL,
                    `discNumber` INTEGER NOT NULL,
                    `discTotal` INTEGER NOT NULL,
                    `date` TEXT NOT NULL,
                    PRIMARY KEY(`sourceId`, `trackId`)
                )
            """.trimIndent())
        }

        val MIGRATION_1_2 = Migration(1, 2) { db ->
            db.execSQL("ALTER TABLE cached_tracks ADD COLUMN format TEXT NOT NULL DEFAULT ''")
            db.execSQL("CREATE TABLE IF NOT EXISTS `replaygain_cache` (`trackId` TEXT NOT NULL, `trackGain` REAL NOT NULL DEFAULT 'NaN', `albumGain` REAL NOT NULL DEFAULT 'NaN', PRIMARY KEY(`trackId`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `cached_playlists` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `trackIds` TEXT NOT NULL DEFAULT '', `trackCount` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `play_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `trackId` TEXT NOT NULL, `playedAt` INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `play_counts` (`trackId` TEXT NOT NULL, `playCount` INTEGER NOT NULL DEFAULT 0, `lastPlayed` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`trackId`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `saved_queue` (`id` INTEGER NOT NULL, `trackIds` TEXT NOT NULL DEFAULT '', `startIndex` INTEGER NOT NULL DEFAULT 0, `positionMs` INTEGER NOT NULL DEFAULT 0, `repeatMode` INTEGER NOT NULL DEFAULT 0, `shuffleMode` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `app_settings` (`key` TEXT NOT NULL, `value` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`key`))")
        }

        val MIGRATION_2_3 = Migration(2, 3) { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS `cached_albums` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL DEFAULT '', `year` INTEGER NOT NULL DEFAULT 0, `trackCount` INTEGER NOT NULL DEFAULT 0, `coverId` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `cached_artists` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `albumCount` INTEGER NOT NULL DEFAULT 0, `trackCount` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))")
        }

        val MIGRATION_3_4 = Migration(3, 4) { db ->
            // 1. Create libraries table and indices
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `libraries` (
                    `libraryId` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `type` TEXT NOT NULL,
                    `ownerId` TEXT,
                    `isWritable` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`libraryId`)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_libraries_type` ON `libraries` (`type`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_libraries_ownerId` ON `libraries` (`ownerId`)")

            // 2. Create track_identities table and indices
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `track_identities` (
                    `trackId` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `artist` TEXT NOT NULL,
                    `album` TEXT NOT NULL,
                    `durationMs` INTEGER NOT NULL,
                    `albumTrackNumber` INTEGER,
                    `contentHash` TEXT,
                    `identityScheme` TEXT NOT NULL,
                    PRIMARY KEY(`trackId`)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_identities_contentHash` ON `track_identities` (`contentHash`)")

            // 3. Create track_locations table and indices
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `track_locations` (
                    `locationId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `kind` TEXT NOT NULL,
                    `uri` TEXT,
                    `sourceDeviceId` TEXT,
                    `remoteTrackId` TEXT,
                    `availability` TEXT NOT NULL,
                    PRIMARY KEY(`locationId`),
                    FOREIGN KEY(`trackId`) REFERENCES `track_identities`(`trackId`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_locations_trackId` ON `track_locations` (`trackId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_locations_uri` ON `track_locations` (`uri`)")

            // 4. Create library_tracks table and indices
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `library_tracks` (
                    `libraryId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `addedAt` INTEGER NOT NULL,
                    `origin` TEXT NOT NULL,
                    PRIMARY KEY(`libraryId`, `trackId`),
                    FOREIGN KEY(`libraryId`) REFERENCES `libraries`(`libraryId`) ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`trackId`) REFERENCES `track_identities`(`trackId`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_library_tracks_trackId` ON `library_tracks` (`trackId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_library_tracks_libraryId` ON `library_tracks` (`libraryId`)")

            // 5. Create playlist_headers table and indices
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `playlist_headers` (
                    `playlistId` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `libraryId` TEXT,
                    `scope` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`playlistId`)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_headers_libraryId` ON `playlist_headers` (`libraryId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_headers_scope` ON `playlist_headers` (`scope`)")

            // 6. Create playlist_entries table and indices
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `playlist_entries` (
                    `entryId` TEXT NOT NULL,
                    `playlistId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `position` INTEGER NOT NULL,
                    `addedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`entryId`),
                    FOREIGN KEY(`playlistId`) REFERENCES `playlist_headers`(`playlistId`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_entries_playlistId_position` ON `playlist_entries` (`playlistId`, `position`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_entries_trackId` ON `playlist_entries` (`trackId`)")

            // 7. Create sync_profiles table and indices
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `sync_profiles` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `sourceLibraryId` TEXT NOT NULL,
                    `destinationLibraryId` TEXT NOT NULL,
                    `mode` TEXT NOT NULL,
                    `policy` TEXT NOT NULL,
                    `provenance` TEXT,
                    `createdAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_profiles_sourceLibraryId_destinationLibraryId` ON `sync_profiles` (`sourceLibraryId`, `destinationLibraryId`)")

            // 8. Create sync_manifests table and indices
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `sync_manifests` (
                    `jobId` TEXT NOT NULL,
                    `profileId` TEXT NOT NULL,
                    `sourceMetadata` TEXT NOT NULL,
                    `expectedHashes` TEXT NOT NULL,
                    `version` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    PRIMARY KEY(`jobId`)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_manifests_profileId` ON `sync_manifests` (`profileId`)")

            // 9. Insert default device-local library
            val now = System.currentTimeMillis()
            db.execSQL("""
                INSERT OR IGNORE INTO `libraries` (`libraryId`, `name`, `type`, `ownerId`, `isWritable`, `createdAt`, `updatedAt`)
                VALUES ('$DEFAULT_DEVICE_LIBRARY_ID', 'Este teléfono', 'DEVICE_LOCAL', NULL, 0, $now, $now)
            """.trimIndent())

            // 10. Migrate existing playlists from cached_playlists CSV to playlist_headers and playlist_entries
            try {
                val cursor = db.query("SELECT id, name, trackIds FROM cached_playlists")
                val playlistsToMigrate = mutableListOf<Triple<String, String, String>>()
                while (cursor.moveToNext()) {
                    val pId = cursor.getString(0)
                    val pName = cursor.getString(1)
                    val pTrackIds = cursor.getString(2) ?: ""
                    playlistsToMigrate.add(Triple(pId, pName, pTrackIds))
                }
                cursor.close()

                for ((pId, pName, pTrackIds) in playlistsToMigrate) {
                    val escapedName = pName.replace("'", "''")
                    val escapedId = pId.replace("'", "''")
                    db.execSQL("""
                        INSERT OR IGNORE INTO `playlist_headers` (`playlistId`, `name`, `libraryId`, `scope`, `createdAt`, `updatedAt`)
                        VALUES ('$escapedId', '$escapedName', NULL, 'GLOBAL', $now, $now)
                    """.trimIndent())

                    val trackIdList = pTrackIds.split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }

                    trackIdList.forEachIndexed { index, trackId ->
                        val entryId = "${escapedId}_migrated_$index"
                        val escapedTrackId = trackId.replace("'", "''")
                        db.execSQL("""
                            INSERT OR IGNORE INTO `playlist_entries` (`entryId`, `playlistId`, `trackId`, `position`, `addedAt`)
                            VALUES ('$entryId', '$escapedId', '$escapedTrackId', $index, $now)
                        """.trimIndent())
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("MichiDatabase", "Error migrando cached_playlists a playlist_entries", e)
            }
        }

        val MIGRATION_4_5 = Migration(4, 5) { db ->
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `transfer_checkpoints` (
                    `transferKey` TEXT NOT NULL,
                    `transferId` TEXT NOT NULL,
                    `remoteDeviceId` TEXT NOT NULL,
                    `sourceLibraryId` TEXT NOT NULL,
                    `destinationLibraryId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `remoteTrackId` TEXT NOT NULL,
                    `tempFilePath` TEXT NOT NULL,
                    `finalFilePath` TEXT NOT NULL,
                    `expectedSize` INTEGER NOT NULL,
                    `receivedBytes` INTEGER NOT NULL,
                    `verifiedBytes` INTEGER NOT NULL,
                    `expectedSha256` TEXT NOT NULL,
                    `etag` TEXT NOT NULL,
                    `transferState` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`transferKey`)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transfer_checkpoints_remoteDeviceId` ON `transfer_checkpoints` (`remoteDeviceId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transfer_checkpoints_remoteDeviceId_destinationLibraryId` ON `transfer_checkpoints` (`remoteDeviceId`, `destinationLibraryId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_transfer_checkpoints_trackId` ON `transfer_checkpoints` (`trackId`)")
        }

        val MIGRATION_5_6 = Migration(5, 6) { db ->
            db.execSQL("ALTER TABLE `saved_queue` ADD COLUMN `entryIds` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `saved_queue` ADD COLUMN `locationIds` TEXT NOT NULL DEFAULT ''")
        }

        val MIGRATION_6_7 = Migration(6, 7) { db ->
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `approved_sync_plans` (
                    `planId` TEXT NOT NULL,
                    `endpointId` TEXT NOT NULL,
                    `endpointName` TEXT NOT NULL,
                    `scope` TEXT NOT NULL,
                    `selectionJson` TEXT NOT NULL,
                    `deliveryChoiceJson` TEXT NOT NULL,
                    `itemsJson` TEXT NOT NULL,
                    `manifestVersion` INTEGER NOT NULL,
                    `manifestChecksum` TEXT NOT NULL,
                    `totalSelectedTracks` INTEGER NOT NULL,
                    `tracksToDownloadCount` INTEGER NOT NULL,
                    `totalDownloadBytes` INTEGER NOT NULL,
                    `status` TEXT NOT NULL,
                    `executionState` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `executedAt` INTEGER,
                    `completedAt` INTEGER,
                    `errorMessage` TEXT,
                    PRIMARY KEY(`planId`)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_approved_sync_plans_endpointId` ON `approved_sync_plans` (`endpointId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_approved_sync_plans_executionState` ON `approved_sync_plans` (`executionState`)")
        }

        /** Only new metadata. Do not migrate or delete cached tracks, playlists or files. */
        val MIGRATION_8_9 = Migration(8, 9) { db ->
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `library_exclusions` (
                    `sourceId` TEXT NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `guardFingerprint` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `artist` TEXT NOT NULL,
                    `album` TEXT NOT NULL,
                    `reason` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `schemaVersion` INTEGER NOT NULL,
                    PRIMARY KEY(`sourceId`, `trackId`)
                )
            """.trimIndent())
        }

        /**
         * CLOSURE 03: persistent managed-copy verification. Adding nullable
         * metadata columns never moves or deletes a cached row or a music file.
         * Rows keep `0`/empty until this app verifies the physical file again.
         */
        val MIGRATION_9_10 = Migration(9, 10) { db ->
            db.execSQL("ALTER TABLE cached_tracks ADD COLUMN verifiedSize INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE cached_tracks ADD COLUMN verifiedSha256 TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE cached_tracks ADD COLUMN verifiedAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE cached_tracks ADD COLUMN verifiedAlgorithm TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE cached_tracks ADD COLUMN albumArtist TEXT NOT NULL DEFAULT ''")
        }

        /** UI7: genre is optional metadata; no row, owner or file is rewritten. */
        val MIGRATION_10_11 = Migration(10, 11) { db ->
            db.execSQL("ALTER TABLE cached_tracks ADD COLUMN genre TEXT NOT NULL DEFAULT ''")
        }

        /**
         * K16-01 / K16-02: the track and playlist cache used to key on `id` alone,
         * so two paired libraries that both own a track or playlist with the same
         * ID overwrote each other. SQLite cannot change a primary key in place, so
         * both tables are rebuilt. Every pre-existing row belonged to no declared
         * source, which is exactly the local/legacy owner (`sourceId = ''`).
         */
        val MIGRATION_7_8 = Migration(7, 8) { db ->
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `cached_tracks_new` (
                    `id` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `artist` TEXT NOT NULL,
                    `album` TEXT NOT NULL,
                    `duration` INTEGER NOT NULL,
                    `size` INTEGER NOT NULL,
                    `format` TEXT NOT NULL,
                    `bitrate` INTEGER NOT NULL,
                    `sampleRate` INTEGER NOT NULL,
                    `channels` INTEGER NOT NULL,
                    `coverId` TEXT NOT NULL,
                    `trackNumber` INTEGER NOT NULL,
                    `year` INTEGER NOT NULL,
                    `filepath` TEXT NOT NULL,
                    `downloaded` INTEGER NOT NULL,
                    `sourceId` TEXT NOT NULL,
                    PRIMARY KEY(`sourceId`, `id`)
                )
            """.trimIndent())
            db.execSQL("""
                INSERT INTO `cached_tracks_new`
                    (`id`, `title`, `artist`, `album`, `duration`, `size`, `format`, `bitrate`,
                     `sampleRate`, `channels`, `coverId`, `trackNumber`, `year`, `filepath`,
                     `downloaded`, `sourceId`)
                SELECT `id`, `title`, `artist`, `album`, `duration`, `size`, `format`, `bitrate`,
                       `sampleRate`, `channels`, `coverId`, `trackNumber`, `year`, `filepath`,
                       `downloaded`, ''
                FROM `cached_tracks`
            """.trimIndent())
            db.execSQL("DROP TABLE `cached_tracks`")
            db.execSQL("ALTER TABLE `cached_tracks_new` RENAME TO `cached_tracks`")

            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `cached_playlists_new` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `trackIds` TEXT NOT NULL,
                    `trackCount` INTEGER NOT NULL,
                    `sourceId` TEXT NOT NULL,
                    PRIMARY KEY(`sourceId`, `id`)
                )
            """.trimIndent())
            db.execSQL("""
                INSERT INTO `cached_playlists_new` (`id`, `name`, `trackIds`, `trackCount`, `sourceId`)
                SELECT `id`, `name`, `trackIds`, `trackCount`, ''
                FROM `cached_playlists`
            """.trimIndent())
            db.execSQL("DROP TABLE `cached_playlists`")
            db.execSQL("ALTER TABLE `cached_playlists_new` RENAME TO `cached_playlists`")
        }
    }
}
