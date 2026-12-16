package org.michimusic.mobile.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import org.michimusic.mobile.artist.ArtistEnrichmentPersistence
import org.michimusic.mobile.artist.ArtistEnrichmentSelectionStore
import org.michimusic.mobile.artist.CommonsPortrait
import org.michimusic.mobile.artist.allowedCommonsPortrait
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor
import org.michimusic.mobile.artist.scopedArtistCreditKey
import org.michimusic.mobile.artist.resolveArtistProfileConsensus
import org.michimusic.mobile.artist.resolveArtistArtworkConsensus
import org.michimusic.mobile.ui.motion.aeroTilePressScale
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiMotion
import org.michimusic.mobile.ui.theme.PrimaryPink
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TextSecondary

/**
 * Aero artist gallery: responsive portrait circles, no per-artist card frames.
 * Only confirmed, licensed Artist Enrichment cache entries are eligible for a photo.
 * Scrolling does not trigger MusicBrainz/Wikimedia lookups, guesses or tag scans.
 */
@Composable
fun ArtistMosaicGrid(
    artists: List<ArtistMosaicEntry>,
    libraryId: String?,
    refreshToken: Int,
    onOpenArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectionStore: ArtistEnrichmentSelectionStore? = null,
    artworkStore: ArtistArtworkStore? = null,
    artworkRevision: Long = 0L,
    cardsMode: Boolean = false,
    selectedArtistCredit: String? = null,
    onSelectArtistCard: (String) -> Unit = {},
    libraryScopeKey: Any? = null,
    onOpenArtistEntry: ((ArtistMosaicEntry) -> Unit)? = null,
) {
    val context = LocalContext.current
    val store = remember(context, selectionStore) {
        selectionStore ?: ArtistEnrichmentPersistence.from(context)
    }
    val minimumCellSize = artistMosaicMinCellWidthDp(LocalDensity.current.fontScale).dp
    val orderedArtists = remember(artists) { orderedArtistMosaicEntries(artists) }
    var profileRevision by remember(store, libraryScopeKey, refreshToken) { mutableStateOf<Long?>(null) }
    LaunchedEffect(store, libraryScopeKey, refreshToken) {
        try {
            store.observePresentationInvalidations().collect {
                profileRevision = (profileRevision ?: 0L) + 1L
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { profileRevision = null }
    }
    val watchedLibraries = remember(artists, libraryId) {
        (if (libraryId != null) listOf(libraryId) else artists.flatMap { it.profileScopes.map { scope -> scope.libraryId } })
            .distinct().sorted()
    }
    var artworkSignal by remember(artworkStore, watchedLibraries, libraryScopeKey, refreshToken, artworkRevision) {
        mutableStateOf<Long?>(null)
    }
    LaunchedEffect(artworkStore, watchedLibraries, libraryScopeKey, refreshToken, artworkRevision) {
        if (artworkStore != null && watchedLibraries.isNotEmpty()) {
            try {
                artworkStore.observePresentationArtworkInvalidations(watchedLibraries).collect {
                    artworkSignal = (artworkSignal ?: 0L) + 1L
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { artworkSignal = null }
        }
    }
    // Reconcile artist card selection using scoped credit, never an unstable list position.
    val canonicalArtistCard = remember(orderedArtists, selectedArtistCredit) {
        michiCardReconciledKey(orderedArtists, selectedArtistCredit) { it.entryKey }
    }
    LaunchedEffect(cardsMode, canonicalArtistCard, selectedArtistCredit) {
        if (cardsMode && canonicalArtistCard != null && canonicalArtistCard != selectedArtistCredit) {
            onSelectArtistCard(canonicalArtistCard)
        }
    }
    // Single cache-aware tile renderer for both layouts: never fetch images over the network.
    val renderArtist: @Composable (ArtistMosaicEntry, Modifier, Boolean) -> Unit = { artist, tileModifier, isFront ->
            val scopes = if (libraryId != null) {
                if (artist.profileScopes.isNotEmpty()) artist.profileScopes.takeIf { list ->
                    list.size == 1 && list.single().libraryId == libraryId &&
                        list.single().albumIds.sorted() == artist.albumIds.sorted()
                }.orEmpty() else listOf(org.michimusic.mobile.artist.ArtistProfileScope(
                    libraryId, artist.credit, artist.albumIds))
            } else artist.profileScopes
            // Identity/table invalidation and scope changes remain immediately fail-closed.
            // Artwork-only changes must not restart this profile read.
            val identity = remember(artist.entryKey, artist.credit, artist.albumIds, artist.trackCount,
                artist.identityMbid, scopes, artist.suppressArtwork) {
                org.michimusic.mobile.artist.ArtistPresentationReadIdentity.create(
                    artist.entryKey, artist.credit, artist.albumIds, artist.trackCount,
                    artist.identityMbid, scopes, artist.suppressArtwork)
            }
            val requestedProfileRevision = profileRevision
            val profileKey = listOf(store, identity, libraryScopeKey, requestedProfileRevision, refreshToken)
            var consensus by remember(profileKey) {
                mutableStateOf<org.michimusic.mobile.artist.ArtistProfileConsensus?>(null)
            }
            LaunchedEffect(profileKey) {
                if (artist.suppressArtwork || identity.scopes.isEmpty() || requestedProfileRevision == null) return@LaunchedEffect
                try {
                    val result = org.michimusic.mobile.artist.artistPresentationReadGate.read {
                        resolveArtistProfileConsensus(identity.scopes, store)
                    }
                    currentCoroutineContext().ensureActive()
                    consensus = result
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    consensus = null
                }
            }
            val portrait = if (artworkStore == null) consensus?.portrait else null
            val confirmedConsensus = consensus
            val artworkSignalAtComposition = artworkSignal
            val artworkKey = listOf(profileKey, confirmedConsensus, artworkStore, artworkRevision, artworkSignalAtComposition != null)
            var artworkState by remember(artworkKey) {
                mutableStateOf(org.michimusic.mobile.artist.ArtistArtworkPresentationState())
            }
            LaunchedEffect(artworkKey, artworkSignalAtComposition) {
                val confirmed = confirmedConsensus ?: return@LaunchedEffect
                if (artworkStore == null || artworkSignalAtComposition == null) return@LaunchedEffect
                artworkState = org.michimusic.mobile.artist.refreshArtistArtworkPresentation(
                    confirmed, artworkStore, ArtworkSlot.ARTIST_THUMB, artworkState,
                    onInvalidated = { artworkState = org.michimusic.mobile.artist.ArtistArtworkPresentationState() },
                    verifySelection = { selection ->
                        if (selectionStore == null) org.michimusic.mobile.artist.artwork.verifyCachedArtwork(context, selection)
                        else selection // Explicit test store owns its fake files.
                    },
                )
            }
            val artwork = artworkState.read.selection
            ArtistMosaicTile(
                artist = artist,
                portrait = portrait,
                artwork = artwork,
                onClick = { onOpenArtistEntry?.invoke(artist) ?: onOpenArtist(artist.credit) },
                modifier = tileModifier,
                maxPortraitDiameter = if (cardsMode) 210.dp else 144.dp,
                enabled = isFront,
                showLabel = isFront,
                showSupportingMetadata = cardsMode && isFront,
                highlightPortrait = cardsMode && isFront,
            )
    }
    if (cardsMode) {
        key(libraryScopeKey) { MichiCardDeck(
            items = orderedArtists,
            itemKey = { it.entryKey },
            itemLabel = { artist -> artist.credit.ifBlank { "Artista desconocido" } },
            selectedKey = canonicalArtistCard,
            onSelect = onSelectArtistCard,
            modifier = modifier.fillMaxSize().testTag("artist_cards_deck"),
            onOpenSelected = { artist -> onOpenArtistEntry?.invoke(artist) ?: onOpenArtist(artist.credit) },
            circularArtwork = true,
            navigationButtons = false,
        ) { artist, isFront ->
            // Preserve Michi's round portrait, not a rectangular card frame.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                renderArtist(artist, Modifier.padding(16.dp), isFront)
            }
        } }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = minimumCellSize),
            modifier = modifier.fillMaxSize().testTag("artist_mosaic_grid"),
            contentPadding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(items = orderedArtists, key = { it.entryKey }) { artist ->
                renderArtist(artist, if (LocalVisualPreferences.current.reducedMotion) Modifier else Modifier.animateItem(), true)
            }
        }
    }
}

@Composable
internal fun ArtistMosaicTile(
    artist: ArtistMosaicEntry,
    portrait: CommonsPortrait?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: ArtistArtworkSelection? = null,
    maxPortraitDiameter: Dp = 144.dp,
    enabled: Boolean = true,
    showLabel: Boolean = true,
    showSupportingMetadata: Boolean = false,
    highlightPortrait: Boolean = false,
) {
    val name = artist.credit.ifBlank { "Artista desconocido" }
    val identityLabel = artist.identityMbid?.let { "MBID · ${it.take(8)}…${it.takeLast(8)}" }
    val localArtwork = artwork?.localImagePath
        ?.takeIf { artwork.status == ArtworkLoadStatus.READY && it.isNotBlank() }
    // Profile URLs remain attribution/provenance only. A production mosaic portrait
    // is rendered exclusively from the verified private artwork selection.
    val model: Any? = localArtwork?.let(::File)
    val albumDescription = if (artist.albumCount == 1) "1 álbum" else "${artist.albumCount} álbumes"
    val trackDescription = if (artist.trackCount == 1) "1 canción" else "${artist.trackCount} canciones"
    // One accessible target per artist: the whole tile opens the ficha. Cache retries and
    // identity review belong to the enrichment surface, never to a second CTA under a face.
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reducedMotion = LocalVisualPreferences.current.reducedMotion
    val scale by animateFloatAsState(
        targetValue = aeroTilePressScale(pressed, reducedMotion),
        animationSpec = if (reducedMotion) snap() else tween(
            durationMillis = MichiMotion.durationFast,
            easing = MichiMotion.easingDecelerate,
        ),
        label = "aero_artist_tile_press",
    )
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                role = Role.Button,
                interactionSource = source,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "Abrir artista $name${artist.identityMbid?.let { ", MBID completo $it" }.orEmpty()}. $albumDescription y $trackDescription"
            }
            .testTag("artist_mosaic_tile_${artist.entryKey}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val diameter = maxWidth.coerceAtMost(maxPortraitDiameter)
            Box(
                modifier = Modifier
                    .size(diameter)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF515068), Color(0xFF29293D)),
                        ),
                    )
                    .border(
                        width = if (LocalVisualPreferences.current.highContrast) 2.dp
                        else if (highlightPortrait) 1.4.dp else 0.9.dp,
                        // ALL layers stay discernible when high-contrast visuals disable rotation.
                        color = if (LocalVisualPreferences.current.highContrast) Color.White
                        else if (highlightPortrait) PrimaryPink.copy(alpha = 0.56f)
                        else if (model != null) Color.White.copy(alpha = 0.23f)
                        else PrimaryPink.copy(alpha = 0.37f),
                        shape = CircleShape,
                    )
                    .testTag("artist_mosaic_portrait_${artist.entryKey}"),
                contentAlignment = Alignment.Center,
            ) {
                var photoVisible by remember(model) { mutableStateOf(false) }
                // Kept under the async image, including offline/error states; never
                // replace a failed portrait with unrelated album artwork.
                if (!photoVisible) {
                    Text(
                        text = artistMosaicMonogram(name),
                        modifier = Modifier.testTag("artist_mosaic_monogram_${artist.credit}"),
                        fontFamily = InterFontFamily,
                        fontSize = 31.sp,
                        fontWeight = FontWeight.Medium,
                        color = PureWhite.copy(alpha = 0.92f),
                    )
                }
                if (model != null) {
                    val alignment = artwork?.focus?.let {
                        BiasAlignment(it.x * 2f - 1f, it.y * 2f - 1f)
                    } ?: Alignment.Center
                    AsyncImage(
                        model = model,
                        contentDescription = null, // Parent owns the accessible artist action.
                        contentScale = ContentScale.Crop,
                        alignment = alignment,
                        onSuccess = { photoVisible = true },
                        onError = { photoVisible = false },
                        modifier = Modifier.matchParentSize()
                            .clip(CircleShape)
                            .testTag("artist_mosaic_photo_${artist.credit}"),
                    )
                    if (photoVisible) {
                        Box(
                            Modifier.matchParentSize()
                                .testTag("artist_mosaic_photo_loaded_${artist.credit}"),
                        )
                    }
                }
            }
        }
        if (showLabel) {
            Text(
                text = name,
                modifier = Modifier.fillMaxWidth(),
                color = PureWhite,
                fontFamily = InterFontFamily,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            identityLabel?.let { label ->
                Text(label, color = TextSecondary, fontFamily = InterFontFamily,
                    fontSize = 11.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().testTag("artist_identity_${artist.entryKey}"))
            }
            if (showSupportingMetadata) {
                Text(
                    text = "$albumDescription · $trackDescription",
                    modifier = Modifier.fillMaxWidth(),
                    color = TextSecondary,
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            // Preserve a baseline for rear circles without exposing ghosted artist labels.
            Box(Modifier.fillMaxWidth().height(38.dp))
        }
    }
}
