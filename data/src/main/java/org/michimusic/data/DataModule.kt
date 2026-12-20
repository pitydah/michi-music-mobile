package org.michimusic.data

import androidx.room.Room
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.repository.ExtendedTrackMetadataRepository
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.repository.MusicRootPreferences
import org.michimusic.data.repository.PlaylistRepository
import org.michimusic.data.repository.SyncedTrackRepository

val dataModule = module {
    single {
        Room.databaseBuilder(
            androidContext(),
            MichiDatabase::class.java,
            "michi-sync.db",
        ).addMigrations(
            MichiDatabase.MIGRATION_1_2,
            MichiDatabase.MIGRATION_2_3,
            MichiDatabase.MIGRATION_3_4,
            MichiDatabase.MIGRATION_4_5,
            MichiDatabase.MIGRATION_5_6,
            MichiDatabase.MIGRATION_6_7,
            MichiDatabase.MIGRATION_7_8,
            MichiDatabase.MIGRATION_8_9,
            MichiDatabase.MIGRATION_9_10,
            MichiDatabase.MIGRATION_10_11,
            MichiDatabase.MIGRATION_11_12,
            MichiDatabase.MIGRATION_12_13,
            MichiDatabase.MIGRATION_13_14,
            MichiDatabase.MIGRATION_14_15,
        ).addCallback(MichiDatabase.METADATA_REVISION_CALLBACK).build()
    }
    single { get<MichiDatabase>().trackDao() }
    single { get<MichiDatabase>().metadataPersonEvidenceDao() }
    single { get<MichiDatabase>().libraryExclusionDao() }
    single { get<MichiDatabase>().playlistDao() }
    single { get<MichiDatabase>().replayGainDao() }
    single { get<MichiDatabase>().appDao() }
    single { get<MichiDatabase>().libraryDao() }
    single { get<MichiDatabase>().trackIdentityDao() }
    single { get<MichiDatabase>().trackLocationDao() }
    single { get<MichiDatabase>().libraryMembershipDao() }
    single { get<MichiDatabase>().normalizedPlaylistDao() }
    single { get<MichiDatabase>().syncProfileDao() }
    single { get<MichiDatabase>().syncManifestDao() }
    single { get<MichiDatabase>().transferCheckpointDao() }
    single { get<MichiDatabase>().approvedSyncPlanDao() }
    single<org.michimusic.core.models.ApprovedSyncPlanRepository> {
        org.michimusic.data.repository.RoomApprovedSyncPlanRepository(get())
    }
    single<org.michimusic.core.models.TransferCheckpointRepository> {
        org.michimusic.data.repository.RoomTransferCheckpointRepository(get())
    }
    single<org.michimusic.data.repository.MusicLibraryRepository> {
        org.michimusic.data.repository.DefaultMusicLibraryRepository(
            get(), get(), get(), get(),
            trackCommitListener = getOrNull<org.michimusic.data.repository.TrackCommitListener>(),
        )
    }
    single { SyncedTrackRepository(get(), get()) }
    single { MusicRootPreferences(androidContext()) }
    // The local library is scoped to one root: Music/ by default or one SAF tree.
    // Exclusion DAO is metadata-only. It must be shared by all LocalMediaRepository callers.
    single {
        LocalMediaRepository(
            androidContext(), get(), get(), get(), get(),
            getOrNull<org.michimusic.data.repository.LocalCatalogListener>(),
            getOrNull<org.michimusic.data.repository.MusicLibraryRepository>(),
        )
    }
    // Cold Room accessor; it performs no query unless the user opens song details.
    single { ExtendedTrackMetadataRepository(get(), androidContext()) }
    single<org.michimusic.data.repository.FavoritesRepository> {
        org.michimusic.data.repository.DefaultFavoritesRepository(get())
    }
    single { PlaylistRepository(get(), get(), get()) }
    single {
        org.michimusic.data.repository.SafMediaRepository(
            androidContext(), get(), get(),
            catalogListener = getOrNull<org.michimusic.data.repository.LocalCatalogListener>(),
            musicLibraryRepository = getOrNull<org.michimusic.data.repository.MusicLibraryRepository>(),
        )
    }
}
