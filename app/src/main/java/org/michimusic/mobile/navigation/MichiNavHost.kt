package org.michimusic.mobile.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import org.michimusic.mobile.ui.components.BottomNavBar
import org.michimusic.mobile.ui.components.MiniPlayerContent
import org.michimusic.mobile.ui.motion.LocalAeroAlbumShareEnabled
import org.michimusic.mobile.ui.motion.LocalAeroAnimatedVisibilityScope
import org.michimusic.mobile.ui.motion.LocalAeroSharedTransitionScope
import org.michimusic.mobile.ui.motion.aeroAlbumRouteTransitionAllowed
import org.michimusic.mobile.ui.screens.AlbumsScreen
import org.michimusic.mobile.ui.screens.AlbumDetailScreen
import org.michimusic.mobile.ui.screens.ArtistDetailScreen
import org.michimusic.mobile.ui.screens.AudioRouteScreen
import org.michimusic.mobile.ui.screens.DevicesScreen
import org.michimusic.mobile.ui.screens.DiagnosticsScreen
import org.michimusic.mobile.ui.screens.HomeScreen
import org.michimusic.mobile.ui.screens.NowPlayingScreen
import org.michimusic.mobile.ui.screens.MetadataEditorScreen
import org.michimusic.mobile.ui.metadata.LocalMetadataEditorLauncher
import org.michimusic.mobile.ui.metadata.METADATA_EDITOR_ROUTE
import org.michimusic.mobile.ui.metadata.MetadataEditorLaunchHolder
import org.michimusic.mobile.ui.metadata.MetadataEditorLaunchRequest
import org.michimusic.mobile.ui.screens.PlaylistDetailScreen
import org.michimusic.mobile.ui.screens.PlaylistScreen
import org.michimusic.mobile.ui.screens.QueueScreen
import org.michimusic.mobile.ui.screens.RemoteScreen
import org.michimusic.mobile.ui.screens.SearchScreen
import org.michimusic.mobile.ui.screens.SettingsScreen
import org.michimusic.mobile.ui.screens.SyncScreen
import org.michimusic.mobile.ui.screens.SyncedTracksScreen
import org.michimusic.mobile.onboarding.OnboardingSnapshot
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.MichiMotion
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.resolvePlaybackPresentation
import org.michimusic.player.AudioController
import org.koin.compose.koinInject
import org.michimusic.mobile.library.MusicRootAuthority

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MichiNavHost(
    onReopenOnboarding: () -> Unit = {},
    onboardingDestination: String? = null,
    completionRequestId: Int = 0,
    onboardingSnapshot: OnboardingSnapshot? = null,
) {
    val navController = rememberNavController()
    // These are real destinations from the current navigation graph, never
    // arbitrary strings or invented pairing/audio actions.
    LaunchedEffect(onboardingDestination, completionRequestId) {
        val destination = onboardingDestination?.takeIf {
            it in setOf("home", "devices", "settings/privacy", "audio-route")
        }
        if (destination != null) {
            navController.navigate(destination) {
                if (destination == "home") {
                    popUpTo(navController.graph.findStartDestination().id) { inclusive = false }
                }
                launchSingleTop = true
            }
        }
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val currentRoute = currentDest?.route
    val chrome = navigationPresentationFor(
        if (currentRoute == "settings/privacy") "settings" else currentRoute,
    )
    val immersive = chrome.level == MichiScreenLevel.IMMERSIVE
    val miniPlayerVisible = chrome.showMiniPlayer
    val sessionManager: PlaybackSessionManager = koinInject()
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()
    val pendingConfirmation by sessionManager.pendingQueueConfirmation.collectAsStateWithLifecycle()
    val audioController: AudioController = koinInject()
    val localState by audioController.state.collectAsStateWithLifecycle()
    org.michimusic.mobile.ui.components.UI9RemoteOutcomeFeedback(sessionManager, backStackEntry)
    val selectionPending by audioController.selectionPending.collectAsStateWithLifecycle()
    val presentation = resolvePlaybackPresentation(sessionState, localState, selectionPending)
    val transportTarget = org.michimusic.mobile.playback.ui9TransportTarget(sessionManager.currentSessionEpoch, presentation)
    val reducedMotion = LocalVisualPreferences.current.reducedMotion || LocalVisualPreferences.current.highContrast
    val rootAuthority: MusicRootAuthority = koinInject()
    val rootStamp by rootAuthority.reviewStamp.collectAsStateWithLifecycle()
    val catalogRevision by rootAuthority.revision.collectAsStateWithLifecycle()
    val reviewRootGuard = ArtistReviewRootGuard(rootStamp, catalogRevision)
    UI9MetadataHandoffLifecycle(navController)

    Scaffold(
        containerColor = SurfaceObsidian,
        // Each destination owns its top status-bar inset. Consuming it here too
        // pushed every screen's own background below the system bar and created
        // the opaque roof this ticket removes. Bottom/horizontal insets stay here.
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(
            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
        ),
        bottomBar = {
            if (chrome.showDock) {
                BottomNavBar(
                    currentRoute = currentRoute,
                    selectedRoute = chrome.selectedPrimaryTab,
                    onTabSelected = { route ->
                        // No saveState/restoreState: this NavHost is a single flat graph, not
                        // one nested graph per tab, so secondary screens pushed on top of a tab
                        // (e.g. "settings", "playlist/{playlistId}") would otherwise get cached
                        // and incorrectly restored the next time that tab is reselected.
                        // Always land on the tab's root instead.
                        // The dock is already the user's current composition; navigate
                        // directly so a stale NavBackStackEntry lifecycle cannot
                        // silently swallow a tab tap. The flat graph keeps one root.
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id)
                            launchSingleTop = true
                        }
                    },
                )
            }
        }
    ) { innerPadding ->
        val isFullBleed = currentRoute == "nowplaying" || currentRoute == METADATA_EDITOR_ROUTE
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (isFullBleed) androidx.compose.foundation.layout.PaddingValues(0.dp) else innerPadding),
        ) {
            // A single shared coordinate space includes the NavHost and the
            // persistent MiniPlayer chrome. Album transitions keep their existing scope.
            SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = "home",
                // M52: deterministic hand-off prevents ghost text/cards in tab transitions.
                // Do not use crossfade for two full screen destinations rendered together.
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            ) {
                composable("home") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        HomeScreen(
                            onNavigateToSearch = { lease.navigate("search") },
                            onNavigateToSettings = { lease.navigate("settings") },
                            onNavigateToDevices = { lease.navigate("devices") },
                            onNavigateToPlaylist = { id -> lease.navigate("playlist/$id") },
                        )
                    }
                }
                // Route-local transitions only; all other destinations retain the M52 hard cut.
                composable(
                    route = "library",
                    enterTransition = {
                        if (aeroAlbumRouteTransitionAllowed(initialState.destination.route, targetState.destination.route, reducedMotion))
                            fadeIn(animationSpec = tween(MichiMotion.durationEmphasized))
                        else EnterTransition.None
                    },
                    exitTransition = {
                        if (aeroAlbumRouteTransitionAllowed(initialState.destination.route, targetState.destination.route, reducedMotion))
                            fadeOut(animationSpec = tween(MichiMotion.durationEmphasized))
                        else ExitTransition.None
                    },
                    popEnterTransition = {
                        if (aeroAlbumRouteTransitionAllowed(initialState.destination.route, targetState.destination.route, reducedMotion))
                            fadeIn(animationSpec = tween(MichiMotion.durationEmphasized))
                        else EnterTransition.None
                    },
                    popExitTransition = {
                        if (aeroAlbumRouteTransitionAllowed(initialState.destination.route, targetState.destination.route, reducedMotion))
                            fadeOut(animationSpec = tween(MichiMotion.durationEmphasized))
                        else ExitTransition.None
                    },
                ) { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(
                        LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority),
                        LocalAeroSharedTransitionScope provides this@SharedTransitionLayout,
                        LocalAeroAnimatedVisibilityScope provides this@composable,
                        LocalAeroAlbumShareEnabled provides true,
                    ) {
                        AlbumsScreen(
                            onNavigateToPlaylists = { lease.navigate("playlist") },
                            onNavigateToAlbum = { id -> lease.navigate("album/${android.net.Uri.encode(id)}") },
                            onNavigateToArtist = { credit -> lease.navigate("artist/${encodeArtistCredit(credit)}?enrich=false") },
                            onNavigateToArtistEnrichment = { credit ->
                                lease.navigate("artist/${encodeArtistCredit(credit)}?enrich=true")
                            },
                            onNavigateToArtistExact = { ticket ->
                                lease.navigate("artist-membership/$ticket")
                            },
                            onNavigateToArtistReview = { choice ->
                                // A review target must never be reduced to a credit-string URL.
                                // Read the authoritative snapshot at click time.
                                ArtistReviewTickets.issue(choice, ArtistReviewRootGuard(
                                    rootAuthority.currentReviewStamp(), rootAuthority.revision.value,
                                ))?.let { ticket ->
                                    lease.navigate("artist-review/$ticket")
                                }
                            },
                            sessionManager = sessionManager,
                        )
                    }
                }
                composable(
                    route = "album/{albumId}",
                    arguments = listOf(navArgument("albumId") { type = NavType.StringType }),
                    enterTransition = {
                        if (aeroAlbumRouteTransitionAllowed(initialState.destination.route, targetState.destination.route, reducedMotion))
                            fadeIn(animationSpec = tween(MichiMotion.durationEmphasized))
                        else EnterTransition.None
                    },
                    exitTransition = {
                        if (aeroAlbumRouteTransitionAllowed(initialState.destination.route, targetState.destination.route, reducedMotion))
                            fadeOut(animationSpec = tween(MichiMotion.durationEmphasized))
                        else ExitTransition.None
                    },
                    popEnterTransition = {
                        if (aeroAlbumRouteTransitionAllowed(initialState.destination.route, targetState.destination.route, reducedMotion))
                            fadeIn(animationSpec = tween(MichiMotion.durationEmphasized))
                        else EnterTransition.None
                    },
                    popExitTransition = {
                        if (aeroAlbumRouteTransitionAllowed(initialState.destination.route, targetState.destination.route, reducedMotion))
                            fadeOut(animationSpec = tween(MichiMotion.durationEmphasized))
                        else ExitTransition.None
                    },
                ) { entry ->
                    val albumId = entry.arguments?.getString("albumId") ?: return@composable
                    // Artists can also open albums, but they have no matching mosaic tile.
                    val openedFromLibrary = navController.previousBackStackEntry?.destination?.route == "library"
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(
                        LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority),
                        LocalAeroSharedTransitionScope provides this@SharedTransitionLayout,
                        LocalAeroAnimatedVisibilityScope provides this@composable,
                        LocalAeroAlbumShareEnabled provides openedFromLibrary,
                    ) {
                        AlbumDetailScreen(
                            albumId = albumId,
                            onBack = { lease.pop() },
                            backLabel = albumDetailBackLabel(navController.previousBackStackEntry?.destination?.route),
                            sessionManager = sessionManager,
                        )
                    }
                }
                composable(
                    route = "artist/{artistKey}?enrich={enrich}",
                    arguments = listOf(
                        navArgument("artistKey") { type = NavType.StringType },
                        navArgument("enrich") { type = NavType.BoolType; defaultValue = false },
                    ),
                ) { entry ->
                    val artistCredit = decodeArtistCredit(entry.arguments?.getString("artistKey")) ?: return@composable
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        ArtistDetailScreen(
                            artistCredit = artistCredit,
                            onBack = { lease.pop() },
                            onNavigateToAlbum = { id -> lease.navigate("album/${android.net.Uri.encode(id)}") },
                            initialEnrichment = entry.arguments?.getBoolean("enrich") ?: false,
                            sessionManager = sessionManager,
                        )
                    }
                }
                composable(
                    route = "artist-membership/{ticketId}",
                    arguments = listOf(navArgument("ticketId") { type = NavType.StringType }),
                ) { entry ->
                    val id = entry.arguments?.getString("ticketId").orEmpty()
                    val lease = rememberUI9NavigationLease(navController, entry)
                    val ticket = remember(id, reviewRootGuard) {
                        ArtistExactMembershipTickets.preview(id, reviewRootGuard)
                    }
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        if (ticket == null) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                TextButton(onClick = { lease.pop() }) {
                                    Text("La ficha exacta expiró o cambió de biblioteca. Volver a Biblioteca")
                                }
                            }
                        } else {
                            ArtistDetailScreen(
                                artistCredit = ticket.displayCredit,
                                exactMembershipTicketId = id,
                                initialEnrichment = false,
                                onBack = { lease.pop() },
                                onNavigateToAlbum = { albumId ->
                                    lease.navigate("album/${android.net.Uri.encode(albumId)}")
                                },
                                sessionManager = sessionManager,
                            )
                        }
                    }
                }
                composable(
                    route = "artist-review/{ticketId}",
                    arguments = listOf(navArgument("ticketId") { type = NavType.StringType }),
                ) { entry ->
                    val id = entry.arguments?.getString("ticketId").orEmpty()
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        ArtistReviewRoute(
                            ticketId = id,
                            root = reviewRootGuard,
                            content = { review, onClose ->
                                ArtistDetailScreen(
                                    artistCredit = review.credit,
                                    reviewContext = review,
                                    initialEnrichment = true,
                                    onBack = {
                                        onClose()
                                        lease.pop()
                                    },
                                    onNavigateToAlbum = { albumId ->
                                        lease.navigate("album/${android.net.Uri.encode(albumId)}")
                                    },
                                    sessionManager = sessionManager,
                                )
                            },
                            expired = { onClose ->
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    TextButton(onClick = {
                                        onClose()
                                        lease.pop()
                                    }) {
                                        Text("La revisión expiró o cambió de sesión. Volver a Biblioteca")
                                    }
                                }
                            },
                        )
                    }
                }
                composable("search") { entry ->
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        SearchScreen(
                            sessionManager = sessionManager,
                        )
                    }
                }
                composable("devices") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        DevicesScreen(
                            onNavigateToSettings = { lease.navigate("settings") },
                            onNavigateToSynced = { lease.navigate("synced") },
                            onNavigateToSyncWizard = { deviceId -> lease.navigate("sync_wizard/$deviceId") },
                            onNavigateToRemote = { lease.navigate("remote") },
                        )
                    }
                }
                composable(
                    route = "sync_wizard/{deviceId}",
                    arguments = listOf(navArgument("deviceId") { type = NavType.StringType }),
                ) { backStackEntry ->
                    val deviceId = backStackEntry.arguments?.getString("deviceId") ?: return@composable
                    val syncVm: org.michimusic.mobile.sync.SyncViewModel = org.koin.androidx.compose.koinViewModel()
                    val wizardState by syncVm.wizardUiState.collectAsStateWithLifecycle()

                    androidx.compose.runtime.LaunchedEffect(deviceId) {
                        syncVm.loadWizardData(deviceId)
                    }

                    val syncLease = rememberUI9NavigationLease(navController, backStackEntry)
                    org.michimusic.mobile.ui.screens.sync.SyncWizardScreen(
                        endpointId = deviceId,
                        endpointName = wizardState.deviceName.ifEmpty { "Micro Server" },
                        availableStorageBytes = wizardState.availableStorageBytes,
                        totalStorageBytes = wizardState.totalStorageBytes,
                        currentLocalMusicBytes = wizardState.currentLocalMusicBytes,
                        candidateTracks = wizardState.candidateTracks,
                        manifestPlaylists = wizardState.playlists,
                        serverCapabilities = wizardState.serverCapabilities,
                        serverRepresentations = wizardState.serverRepresentations,
                        localTrackEvidence = wizardState.localTrackEvidence,
                        existingPartials = wizardState.existingPartials,
                        isLoading = wizardState.isLoading,
                        errorMessage = wizardState.error,
                        onRetry = { if (syncLease.current()) syncVm.loadWizardData(deviceId) },
                        onStartSync = { plan ->
                            if (syncLease.current()) {
                                syncVm.syncPlannedLibrary(plan)
                                syncLease.pop()
                            }
                        },
                        onBack = { syncLease.pop() },
                    )
                }
                composable("nowplaying") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        NowPlayingScreen(onBack = { lease.pop() })
                    }
                }
                composable(METADATA_EDITOR_ROUTE) { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    val presentedRequest = remember(entry) { MetadataEditorLaunchHolder.peek() }
                    MetadataEditorScreen(onClose = {
                        if (lease.pop()) ui9ClearMetadataHandoff(presentedRequest)
                    })
                }
                composable("settings") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        SettingsScreen(
                            onNavigateToDiagnostics = { lease.navigate("diagnostics") },
                            onNavigateBack = { lease.pop() },
                            onReopenOnboarding = { if (lease.current()) onReopenOnboarding() },
                            onboardingSnapshot = onboardingSnapshot,
                            onNavigateToDevices = { lease.navigate("devices") },
                            onNavigateToAudioRoute = { lease.navigate("audio-route") },
                        )
                    }
                }
                composable("settings/privacy") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        SettingsScreen(
                            initialSection = org.michimusic.mobile.ui.screens.SettingsSection.PRIVACY,
                            onNavigateToDiagnostics = { lease.navigate("diagnostics") },
                            onNavigateBack = { lease.pop() },
                            onReopenOnboarding = { if (lease.current()) onReopenOnboarding() },
                            onboardingSnapshot = onboardingSnapshot,
                            onNavigateToDevices = { lease.navigate("devices") },
                            onNavigateToAudioRoute = { lease.navigate("audio-route") },
                        )
                    }
                }
                composable("playlist") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        PlaylistScreen(
                            onNavigateToPlaylist = { playlistId -> lease.navigate("playlist/$playlistId") },
                            sessionManager = sessionManager,
                        )
                    }
                }
                composable(
                    route = "playlist/{playlistId}",
                    arguments = listOf(navArgument("playlistId") { type = NavType.StringType }),
                ) { backStackEntry ->
                    val playlistId = backStackEntry.arguments?.getString("playlistId") ?: return@composable
                    val lease = rememberUI9NavigationLease(navController, backStackEntry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, backStackEntry, rootAuthority)) {
                        PlaylistDetailScreen(
                            playlistId = playlistId,
                            onBack = { lease.pop() },
                            sessionManager = sessionManager,
                        )
                    }
                }
                composable("queue") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        QueueScreen(
                            sessionManager = sessionManager,
                            onNavigateToPlaylists = {
                                lease.navigate(queuePlaylistsDestination(), singleTop = true)
                            },
                        )
                    }
                }
                composable("synced") { entry ->
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        SyncedTracksScreen()
                    }
                }
                composable("diagnostics") { entry ->
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        DiagnosticsScreen()
                    }
                }
                composable("audio-route") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        AudioRouteScreen(
                            onBack = { lease.pop() },
                            onNavigateToDevices = {
                                lease.navigate("devices", singleTop = true)
                            },
                        )
                    }
                }
                composable("remote") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        RemoteScreen(
                            onNavigateToSync = { lease.navigate("devices") },
                            onBack = { lease.pop() },
                        )
                    }
                }
                composable("sync") { entry ->
                    val lease = rememberUI9NavigationLease(navController, entry)
                    CompositionLocalProvider(LocalMetadataEditorLauncher provides ui9MetadataLauncher(navController, entry, rootAuthority)) {
                        SyncScreen(onNavigateToSynced = { lease.navigate("synced") })
                    }
                }
            }

                    // Measure the real chrome height in the same column as the NavHost.
                    // Immersive routes remove chrome immediately, never overlay their controls.
                    if (miniPlayerVisible) {
                        val originEntry = backStackEntry
                        val chromeLease = rememberUI9NavigationLease(navController, originEntry)
                        val emptyNotice = org.michimusic.mobile.playback.ui9EmptyPlaybackNotice(
                            presentation.hasActiveTrack, presentation.isRemoteActive, selectionPending,
                            (localState.playbackStatus as? org.michimusic.player.PlaybackStatus.Error)?.message)
                        if (emptyNotice != null) {
                            androidx.compose.material3.Text(
                                text = emptyNotice,
                                color = org.michimusic.mobile.ui.theme.TextSecondary,
                                style = org.michimusic.mobile.ui.theme.MichiTypography.microLabel,
                                modifier = Modifier.then(org.michimusic.mobile.ui.components.ui9LiveStatusModifier())
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        MiniPlayerContent(
                            presentation = presentation,
                            visible = presentation.hasActiveTrack,
                            onClick = {
                                val liveEntry = navController.currentBackStackEntry
                                if (ui9MayOpenNowPlaying(originEntry, liveEntry, liveEntry?.destination?.route,
                                        sessionManager.currentTransportPresentation().hasActiveTrack)) {
                                    chromeLease.navigate("nowplaying", singleTop = true)
                                }
                            },
                            onPlayPause = {
                                if (chromeLease.current())
                                    sessionManager.dispatchTransportIfCurrent(transportTarget,
                                        org.michimusic.mobile.playback.UI9TransportAction.PLAY_PAUSE, presentation.isPlaying)
                            },
                            onNext = {
                                if (chromeLease.current())
                                    sessionManager.dispatchTransportIfCurrent(transportTarget,
                                        org.michimusic.mobile.playback.UI9TransportAction.NEXT)
                            },
                            gestureIdentity = transportTarget,
                        )
                    }
                }
            }

            pendingConfirmation?.let { conf ->
                org.michimusic.mobile.ui.components.RemoteQueueConfirmationDialog(
                    confirmation = conf,
                    onConfirmReplace = { sessionManager.resolvePendingQueueConfirmation(org.michimusic.mobile.playback.RemoteQueueAction.REPLACE, conf) },
                    onConfirmAppend = { sessionManager.resolvePendingQueueConfirmation(org.michimusic.mobile.playback.RemoteQueueAction.APPEND, conf) },
                    onDismiss = { sessionManager.resolvePendingQueueConfirmation(org.michimusic.mobile.playback.RemoteQueueAction.CANCEL, conf) },
                )
            }
        }
    }
}
