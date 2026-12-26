package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.MusicLibrary
import org.michimusic.core.models.TrackSource
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.artist.ArtistContextDestination
import org.michimusic.mobile.artist.ArtistContextDeleteRelease
import org.michimusic.mobile.artist.ArtistContextDeleteCommitStore
import org.michimusic.mobile.artist.ArtistContextDeleteMutator
import org.michimusic.mobile.artist.ArtistContextualSelectionStore
import org.michimusic.mobile.artist.ArtistContextSessionGuard
import org.michimusic.mobile.artist.ArtistContextProfileCommitStore
import org.michimusic.mobile.artist.ArtistContextProfileRefresh
import org.michimusic.mobile.artist.ArtistContextProfileRelease
import org.michimusic.mobile.artist.ArtistContextAssociationRelease
import org.michimusic.mobile.artist.ArtistContextAssociationCommitStore
import org.michimusic.mobile.artist.ArtistContextAssociationMutator
import org.michimusic.mobile.artist.ArtistContextMembershipRelease
import org.michimusic.mobile.artist.ArtistContextMembershipCommitStore
import org.michimusic.mobile.artist.ArtistContextMembershipMutator
import org.michimusic.mobile.library.ArtistRoomBatchCommitLeaseFactory
import org.michimusic.data.cache.MichiDatabase
import org.koin.compose.koinInject
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.michimusic.mobile.artist.ArtistDestinationBlock
import org.michimusic.mobile.artist.ArtistDestinationPlan
import org.michimusic.mobile.artist.ArtistDestinationReceipt
import org.michimusic.mobile.artist.ArtistEnrichmentGateway
import org.michimusic.mobile.artist.ArtistEnrichmentPanel
import org.michimusic.mobile.artist.ArtistEnrichmentPersistence
import org.michimusic.mobile.artist.ArtistEnrichmentService
import org.michimusic.mobile.library.ArtistContextEpoch
import org.michimusic.mobile.library.ArtistContextAlbumShape
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.library.ArtistScopedCollection
import org.michimusic.mobile.library.LibraryScopeStore
import org.michimusic.mobile.library.MusicRootAuthority
import org.michimusic.mobile.library.artistContextAlbumShape
import org.michimusic.mobile.library.artistContextDestinationAlbums
import org.michimusic.mobile.library.artistContextEpoch
import org.michimusic.mobile.library.authority
import org.michimusic.mobile.library.authorizedScope
import org.michimusic.mobile.library.planArtistContextDestinations
import org.michimusic.mobile.library.rememberArtistScopedCollection
import org.michimusic.mobile.library.resolveArtistIdentityMemberships
import org.michimusic.mobile.library.resolveArtistScopedCollection
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextSecondary
import java.util.concurrent.atomic.AtomicLong

/** A06, independent of global navigation. The only One read here is a local repository
 * projection, not a call to LibraryScopeStore.setScope. Opening this surface is local-only. */
@Composable
internal fun ArtistContextManagementPanel(
    credit: String,
    entryKey: String,
    aggregate: ArtistScopedCollection,
    visibleAlbums: List<LocalAlbum>,
    sourceAlbums: List<LocalAlbum>,
    memberships: ArtistIdentityMemberships,
    libraries: List<MusicLibrary>,
    repository: MusicLibraryRepository,
    rootAuthority: MusicRootAuthority,
    scopeStore: LibraryScopeStore,
    epoch: ArtistContextEpoch,
    readContextCurrent: () -> Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    gateway: ArtistEnrichmentGateway = ArtistEnrichmentService.repository,
) {
    val panelScope = aggregate.scope
    val plan = remember(credit, entryKey, aggregate, visibleAlbums, memberships, epoch) {
        planArtistContextDestinations(credit, entryKey, aggregate, visibleAlbums, memberships, epoch)
    }
    var accepted by remember(entryKey) { mutableStateOf<ArtistDestinationPlan.Ready?>(null) }
    var explicit by remember(entryKey) { mutableStateOf<ArtistContextDestination?>(null) }
    var retry by remember(entryKey) { mutableStateOf(0) }
    val generation = remember(entryKey) { AtomicLong(0L) }
    val visibleShape = remember(visibleAlbums) { artistContextAlbumShape(visibleAlbums) }
    var acceptedShape by remember(entryKey) { mutableStateOf<List<ArtistContextAlbumShape>?>(null) }
    var invalidated by remember(entryKey) { mutableStateOf(false) }
    fun invalidate() {
        if (!invalidated) { generation.incrementAndGet(); invalidated = true }
    }
    LaunchedEffect(plan, retry, visibleShape) {
        if (!invalidated && accepted == null && plan is ArtistDestinationPlan.Ready) {
            accepted = plan
            acceptedShape = visibleShape
        }
    }
    val changed = accepted != null && (accepted != plan || acceptedShape != visibleShape)
    SideEffect { if (changed) invalidate() }
    fun retryContext() {
        generation.incrementAndGet()
        explicit = null
        accepted = null
        acceptedShape = null
        invalidated = false
        retry++
        onRetry()
    }
    val confirmed = accepted
    val currentPlan = plan as? ArtistDestinationPlan.Ready
    val destination = if (confirmed == currentPlan) confirmed?.select(explicit) else null
    val currentChoice by rememberUpdatedState(explicit)
    val currentPlanState by rememberUpdatedState(plan)
    val currentSourceAlbums by rememberUpdatedState(sourceAlbums)
    val currentVisibleShape by rememberUpdatedState(visibleShape)
    val routeCurrent by rememberUpdatedState(readContextCurrent)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val database = if (ArtistContextProfileRelease.certified || ArtistContextMembershipRelease.certified || ArtistContextAssociationRelease.certified || ArtistContextDeleteRelease.certified) koinInject<MichiDatabase>() else null

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("artist_context_management"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Información del artista", fontFamily = InterFontFamily, fontSize = 20.sp,
            lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, color = PureWhite)
        Text(credit, fontFamily = InterFontFamily, fontSize = 24.sp, lineHeight = 32.sp,
            fontWeight = FontWeight.Bold, color = PureWhite)
        when {
            invalidated || changed -> {
                Text("Cambió la pertenencia del artista. Verifica nuevamente antes de continuar.", color = TextSecondary,
                    modifier = Modifier.testTag("artist_context_changed"))
                TextButton(onClick = ::retryContext, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Volver a verificar", color = TertiaryCyan)
                }
            }
            plan is ArtistDestinationPlan.Blocked -> {
                val message = when (plan.reason) {
                    ArtistDestinationBlock.LOADING -> "Verificando las pertenencias de este artista…"
                    ArtistDestinationBlock.READ_FAILED -> "No se pudieron leer todas las bibliotecas. Tu música sigue disponible."
                    ArtistDestinationBlock.STALE -> "El contexto cambió. Vuelve a verificarlo."
                    ArtistDestinationBlock.NO_MEMBERSHIP -> "No hay una pertenencia completa registrada para este artista."
                    ArtistDestinationBlock.PARTIAL_CREDIT -> "Estos créditos no forman un grupo completo de álbumes. Puedes consultar la música; la revisión exacta de créditos requiere otro flujo."
                    ArtistDestinationBlock.PARTIAL_ALBUM -> "Un álbum está repartido entre bibliotecas. No se guardará una identidad de álbum a partir de pistas parciales."
                }
                Text(message, color = TextSecondary, modifier = Modifier.testTag("artist_context_blocked"))
                if (plan.reason == ArtistDestinationBlock.LOADING) CircularProgressIndicator(color = TertiaryCyan)
                else TextButton(onClick = ::retryContext, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Reintentar pertenencias", color = TertiaryCyan)
                }
            }
            destination == null -> {
                if (confirmed == null) {
                    CircularProgressIndicator(color = TertiaryCyan)
                } else ArtistContextDestinationSelector(
                    destinations = confirmed.destinations,
                    libraryNames = libraries.groupBy { it.id }.mapNotNull { (id, rows) ->
                        rows.singleOrNull()?.let { id to it.name }
                    }.toMap(),
                    onSelect = { option ->
                        val liveSnap = scopeStore.currentSnapshot()
                        val liveRoot = rootAuthority.currentReviewStamp()
                        val liveEpoch = org.michimusic.mobile.library.ArtistContextEpoch(
                            liveRoot.sourceId, liveRoot.epoch, rootAuthority.revision.value, liveSnap.selectionEpoch,
                        )
                        if (liveEpoch == epoch && liveSnap.authorizedScope() == panelScope && routeCurrent()) {
                            generation.incrementAndGet()
                            explicit = option
                        }
                    },
                )
            }
            confirmed != null -> {
                val receipt = remember(confirmed, destination, credit) { ArtistDestinationReceipt(confirmed, destination, credit) }
                val projection = key(receipt, retry) {
                    rememberArtistScopedCollection(sourceAlbums, LibraryScope.One(destination.libraryId), libraries, repository, retry)
                }
                val selected = remember(receipt, projection) { artistContextDestinationAlbums(receipt, projection) }
                val name = libraries.singleOrNull { it.id == destination.libraryId }?.name
                val selectedShape = remember(selected) { selected?.let(::artistContextAlbumShape) }
                var baseline by remember(receipt, retry) { mutableStateOf<List<ArtistContextAlbumShape>?>(null) }
                val projectionChanged = baseline != null && (baseline != selectedShape || name == null)
                SideEffect {
                    if (projectionChanged) invalidate()
                    else if (baseline == null && selectedShape != null) baseline = selectedShape
                }
                if (projectionChanged || name == null || projection.errorMessage != null || (projection.ready && selected == null)) {
                    Text("No se pudo corroborar el destino. No se habilitarán cambios.", color = TextSecondary)
                    TextButton(onClick = ::retryContext, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Volver a verificar", color = TertiaryCyan)
                    }
                } else if (selected == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = TertiaryCyan) }
                } else key(receipt, retry) {
                    val expectedShape = remember { artistContextAlbumShape(selected) }
                    val currentSelectedShape by rememberUpdatedState(selectedShape)
                    val expectedVisibleShape = remember { visibleShape }
                    val admittedGeneration = remember { generation.get() }
                    val session = remember(receipt, expectedShape, expectedVisibleShape, repository, rootAuthority, scopeStore, panelScope) {
                        ArtistContextSessionGuard(
                            current = {
                                val liveSnap = scopeStore.currentSnapshot()
                                val liveRoot = rootAuthority.currentReviewStamp()
                                val liveEpoch = org.michimusic.mobile.library.ArtistContextEpoch(
                                    liveRoot.sourceId, liveRoot.epoch, rootAuthority.revision.value, liveSnap.selectionEpoch,
                                )
                                generation.get() == admittedGeneration && routeCurrent() &&
                                    currentVisibleShape == expectedVisibleShape && currentSelectedShape == expectedShape &&
                                    liveEpoch == epoch &&
                                    liveSnap.authorizedScope() == panelScope &&
                                    receipt.isCurrent(currentPlanState, currentChoice)
                            },
                            fresh = {
                                val local = currentSourceAlbums
                                // Re-read the active scope; All also requires all registered owners. No file scan,
                                // no provider lookup, and no UI-thread catalogue computation.
                                val valid = withContext(Dispatchers.IO) {
                                    val currentLibraries = repository.observeLibraries().first()
                                    if (currentLibraries.map { it.id }.distinct().size != currentLibraries.size ||
                                        currentLibraries.count { it.id == destination.libraryId } != 1) return@withContext false
                                    val records = repository.observeTracks(panelScope).first()
                                    if (records.map { it.identity.id }.distinct().size != records.size) return@withContext false
                                    val perOwner = if (panelScope is LibraryScope.All) currentLibraries.associate { lib ->
                                        lib.id to repository.observeTracks(LibraryScope.One(lib.id)).first()
                                    } else emptyMap()
                                    val freshAggregate = resolveArtistScopedCollection(local, panelScope, currentLibraries, records)
                                    val freshMemberships = if (panelScope is LibraryScope.All)
                                        resolveArtistIdentityMemberships(freshAggregate, local, currentLibraries, perOwner).copy(observedEpoch = epoch)
                                    else memberships
                                    val freshVisible = freshAggregate.albums.filter { it.album.artist == credit }
                                    val freshPlan = planArtistContextDestinations(credit, entryKey, freshAggregate, freshVisible, freshMemberships, epoch)
                                    val one = if (panelScope is LibraryScope.One) freshAggregate else
                                        resolveArtistScopedCollection(local, LibraryScope.One(destination.libraryId), currentLibraries,
                                            perOwner[destination.libraryId].orEmpty())
                                    val freshSelected = artistContextDestinationAlbums(receipt, one)
                                    artistContextAlbumShape(freshVisible) == expectedVisibleShape && freshPlan == receipt.plan &&
                                        freshSelected != null && artistContextAlbumShape(freshSelected) == expectedShape
                                }
                                valid && currentSourceAlbums == local
                            },
                        )
                    }
                    DisposableEffect(session) { onDispose { session.revoke() } }
                    val revoked by session.revoked.collectAsStateWithLifecycle()
                    val validateContext: suspend () -> Unit = remember(session) { { session.validate() } }
                    if (revoked) {
                        Text("El contexto dejó de ser verificable. Revisa nuevamente antes de continuar.", color = TextSecondary)
                        TextButton(onClick = ::retryContext, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Volver a verificar", color = TertiaryCyan)
                        }
                    } else {
                        // Each contextual action has an independent release gate and a
                        // validated two-DB flow; a valid UI receipt alone never writes.
                        if (ArtistContextProfileRelease.certified || ArtistContextMembershipRelease.certified || ArtistContextAssociationRelease.certified || ArtistContextDeleteRelease.certified) DisposableEffect(session, lifecycle) {
                            val observer = LifecycleEventObserver { _, event ->
                                if (event == Lifecycle.Event.ON_PAUSE) session.revoke()
                            }
                            lifecycle.addObserver(observer)
                            onDispose { lifecycle.removeObserver(observer) }
                        }
                        val scopedStore = remember(context, receipt, validateContext, database, lifecycle) {
                            val store = ArtistEnrichmentPersistence.from(context)
                            val refresh = if (ArtistContextProfileRelease.certified) {
                                val commit = store as? ArtistContextProfileCommitStore
                                    ?: error("Almacenamiento contextual no disponible")
                                val db = requireNotNull(database)
                                val current = {
                                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                        try { session.checkCurrent(); true } catch (_: IllegalStateException) { false }
                                }
                                ArtistContextProfileRefresh(receipt, commit,
                                    ArtistRoomBatchCommitLeaseFactory(db, selected) { it == receipt && current() },
                                    current, validateContext)
                            } else null
                            val membership = if (ArtistContextMembershipRelease.certified) {
                                val commit = store as? ArtistContextMembershipCommitStore
                                    ?: error("Almacenamiento de vinculación no disponible")
                                val db = requireNotNull(database)
                                val current = {
                                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                        try { session.checkCurrent(); true } catch (_: IllegalStateException) { false }
                                }
                                ArtistContextMembershipMutator(receipt, commit,
                                    ArtistRoomBatchCommitLeaseFactory(db, selected) { it == receipt && current() },
                                    current, validateContext)
                            } else null
                            val associations = if (ArtistContextAssociationRelease.certified) {
                                val commit = store as? ArtistContextAssociationCommitStore
                                    ?: error("Almacenamiento de asociaciones no disponible")
                                val db = requireNotNull(database)
                                val current = {
                                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                        try { session.checkCurrent(); true } catch (_: IllegalStateException) { false }
                                }
                                ArtistContextAssociationMutator(receipt, commit,
                                    ArtistRoomBatchCommitLeaseFactory(db, selected) { it == receipt && current() },
                                    current, validateContext)
                            } else null
                            val deletion = if (ArtistContextDeleteRelease.certified) {
                                val commit = store as? ArtistContextDeleteCommitStore
                                    ?: error("Almacenamiento de borrado no disponible")
                                val db = requireNotNull(database)
                                val current = {
                                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                        try { session.checkCurrent(); true } catch (_: IllegalStateException) { false }
                                }
                                ArtistContextDeleteMutator(receipt, commit,
                                    ArtistRoomBatchCommitLeaseFactory(db, selected) { it == receipt && current() },
                                    current, validateContext)
                            } else null
                            ArtistContextualSelectionStore(store, receipt, refresh, membership, associations, deletion, validateContext)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("Destino: $name", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TertiaryCyan)
                                Text(artistContextDestinationCount(destination), fontSize = 12.sp, color = TextSecondary)
                            }
                            if (confirmed.destinations.size > 1) TextButton(onClick = { generation.incrementAndGet(); session.revoke(); explicit = null },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_context_change_destination")) { Text("Cambiar", color = TertiaryCyan) }
                        }
                        val localTracks = remember(selected) { selected.flatMap { it.tracks }.filter { it.source == TrackSource.LOCAL && it.filepath.isNotBlank() } }
                        ArtistEnrichmentPanel(
                            artistCredit = credit, libraryId = destination.libraryId, albumIds = destination.albumIds,
                            selectionStore = scopedStore, gateway = gateway,
                            localTrackIds = localTracks.map { it.id }, localAudioUris = localTracks.map { it.filepath },
                            albumLabels = selected.associate { it.album.id to it.album.title },
                            validateContext = validateContext,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** Presentation only: an explicit tap returns a destination candidate, never grants write authority. */
@Composable
internal fun ArtistContextDestinationSelector(
    destinations: List<ArtistContextDestination>,
    libraryNames: Map<String, String>,
    onSelect: (ArtistContextDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("artist_context_destination"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("¿Dónde quieres guardar la información?", color = PureWhite, fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold)
        Text("Tu biblioteca seguirá en Todas. Solo se gestionarán los álbumes del destino que elijas.",
            color = TextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
        destinations.forEach { option ->
            val name = libraryNames[option.libraryId]
            if (name != null) OutlinedButton(
                onClick = { onSelect(option) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
                    .testTag("artist_context_destination_${option.libraryId}"),
            ) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, fontSize = 16.sp, lineHeight = 24.sp, color = PureWhite)
                    Text(artistContextDestinationCount(option), fontSize = 14.sp, color = TextSecondary)
                }
            }
        }
    }
}

internal fun artistContextDestinationCount(destination: ArtistContextDestination): String {
    val albums = destination.albumIds.size
    val tracks = destination.trackIds.size
    return "${if (albums == 1) "1 álbum" else "$albums álbumes"} · ${if (tracks == 1) "1 pista" else "$tracks pistas"}"
}
