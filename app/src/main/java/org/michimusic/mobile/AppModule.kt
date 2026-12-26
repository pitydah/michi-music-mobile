package org.michimusic.mobile

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import org.michimusic.data.dataModule
import org.michimusic.link.linkModule
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.mobile.remote.RemoteViewModel
import org.michimusic.mobile.screens.AlbumsViewModel
import org.michimusic.mobile.screens.GenreLibraryViewModel
import org.michimusic.mobile.screens.PlaylistsViewModel
import org.michimusic.mobile.screens.SearchViewModel
import org.michimusic.mobile.screens.SyncedTracksViewModel
import org.michimusic.mobile.sync.SyncViewModel

val appModule = module {
    includes(syncModule, remoteModule, dataModule, playerModule, linkModule)

    single<CoroutineDispatcher> { Dispatchers.IO }
    single { org.michimusic.core.models.TrackAvailabilityManager(get()) }
    single { org.michimusic.mobile.library.LibraryScopeStore(get(), get()) }
    single { org.michimusic.mobile.ui.theme.VisualPreferencesRepository(get()) }
    single { org.michimusic.mobile.sync.AutoSyncScheduler(get(), get(), get()) }
    single<org.michimusic.data.repository.TrackCommitListener> {
        val scheduler = org.michimusic.mobile.artist.artwork.ArtistArtworkAutoScheduler(get())
        org.michimusic.data.repository.TrackCommitListener { libraryId, credit ->
            scheduler.onTrackCommitted(libraryId, credit)
        }
    }
    single<org.michimusic.data.repository.LocalCatalogListener> {
        org.michimusic.mobile.artist.artwork.ArtistArtworkCatalogProcessor(get())
    }
    // The single authority shared by the Wizard, Settings and library observers.
    single { MusicRootAuthority(get(), get(), get(), get()) }

    viewModel {
        SyncViewModel(
            context = get(),
            linkDiscovery = get(),
            registry =  get(),
            connectionManager = get(),
            identityAuthority = get(),
            trackRepository = get(),
            airCatClient = getOrNull(),
            checkpointRepository = getOrNull(),
            approvedPlanRepository = getOrNull(),
            autoSyncScheduler = get(),
            airCatHomeTrust = getOrNull(),
            homeSessionAuthority = getOrNull(),
            nsdDiscovery = getOrNull(),
        )
    }
    viewModelOf(::AlbumsViewModel)
    viewModelOf(::GenreLibraryViewModel)
    viewModelOf(::SyncedTracksViewModel)
    // Visibility changes refresh an already-open playlist without touching audio files.
    viewModel {
        PlaylistsViewModel(repo = get(), localMediaRepository = get(),
            ioDispatcher = get(), rootAuthority = get())
    }
    viewModel {
        SearchViewModel(
            localRepo = get(),
            syncedRepo = get(),
            rootAuthority = getOrNull(),
            artistIdentityDao = runCatching {
                org.michimusic.mobile.artist.ArtistEnrichmentPersistence.database(get()).artistIdentityDao()
            }.getOrNull(),
            scopeStore = getOrNull(),
            musicLibraryRepository = getOrNull(),
        )
    }
}
