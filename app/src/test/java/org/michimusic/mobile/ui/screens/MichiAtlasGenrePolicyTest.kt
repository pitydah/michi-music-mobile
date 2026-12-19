package org.michimusic.mobile.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.Track

class MichiAtlasGenrePolicyTest {
    private fun track(id: String, artist: String) =
        Track(id = id, title = id, artist = artist, genre = "Pop")

    @Test fun playbackGuardRejectsOldPagePendingScopeAndOutOfRangeTap() {
        val one = Track(id = "a", title = "One", artist = "Artist", genre = "Pop",
            sourceId = "local", filepath = "content://library/a")
        val pop = LibraryGenre("pop", "Pop", listOf(one), 1)
        val snapshot = atlasBuildPlaybackSnapshot("pop", listOf(pop), setOf("a"), emptySet())
        assertTrue(atlasMayDispatch(snapshot, "pop", 0, true))
        assertFalse(atlasMayDispatch(snapshot, "rock", 0, true))
        assertFalse(atlasMayDispatch(snapshot, "pop", -1, true))
        assertFalse(atlasMayDispatch(snapshot, "pop", 1, true))
        assertFalse(atlasMayDispatch(snapshot, "pop", null, true))
        assertFalse(atlasMayDispatch(snapshot, "pop", 0, false))
        assertFalse(atlasMayDispatch(null, "pop", 0, true))
    }

    @Test fun sharedCollisionIndexRejectsForeignOwnerOnEveryGenreVisited() {
        val origin = Track(id = "dup", title = "Same ID", genre = "Pop",
            sourceId = "a", filepath = "content://a/dup")
        val foreign = Track(id = "dup", title = "Different file", genre = "Synth-Pop",
            sourceId = "b", filepath = "content://b/dup")
        val safe = Track(id = "ok", title = "Allowed", genre = "Synth-Pop",
            sourceId = "b", filepath = "content://b/ok")
        val genres = listOf(
            LibraryGenre("pop", "Pop", listOf(origin), 1),
            LibraryGenre("synth-pop", "Synth-Pop", listOf(foreign, safe), 1),
        )
        val oncePerScope = atlasAmbiguousTrackIds(genres)
        assertEquals(setOf("dup"), oncePerScope)
        val first = atlasBuildPlaybackSnapshot("pop", genres, setOf("dup", "ok"),
            emptySet(), oncePerScope)
        val visited = atlasBuildPlaybackSnapshot("synth-pop", genres,
            setOf("dup", "ok"), emptySet(), oncePerScope)
        assertTrue(first.tracks.isEmpty())
        assertEquals(listOf("ok"), visited.tracks.map { it.id })
        assertEquals(listOf(null, 0), visited.allPreviews.map { it.playbackIndex })
        assertFalse(atlasMayDispatch(visited, "pop", 0, true))
        assertTrue(atlasMayDispatch(visited, "synth-pop", 0, true))
    }

    @Test fun atlasUsesTheExactCanonicalGenreIdentityAndAlreadyScopedTracks() {
        val genre = LibraryGenre("pop", "Pop", listOf(
            track("1", "a-ha"), track("2", "A-HA"), track("3", "Cock Robin")), 2)
        val snapshot = requireNotNull(atlasGenreSnapshot(genre))
        assertEquals("pop", snapshot.genreId)
        assertEquals("Pop", snapshot.title)
        assertEquals(3, snapshot.songCount)
        assertEquals(2, snapshot.albumCount)
        assertEquals(listOf("a-ha", "Cock Robin"), snapshot.artists)
    }


    @Test fun traversedPageReadsOnlyTheExactGenreFromTheCurrentScope() {
        val nw = LibraryGenre("new wave", "New Wave", listOf(track("nw", "Origin")), 1)
        val synth = LibraryGenre("synth-pop", "Synth-Pop", listOf(track("sp", "Target")), 1)
        val scope = listOf(nw, synth)
        assertEquals("Target", atlasGenreSnapshot(requireNotNull(
            atlasScopedGenre("synth-pop", scope)))?.artists?.single())
        assertNull(atlasScopedGenre("synth pop", scope))
        assertNull(atlasScopedGenre("k-pop", scope))
        assertNull(atlasScopedGenre("synth-pop", listOf(nw)))
        assertEquals(listOf("sp"), atlasScopedPlayableTracks(
            "synth-pop", scope, setOf("nw", "sp"), emptySet()).map { it.id })
        assertEquals(emptyList<Track>(), atlasScopedPlayableTracks(
            "synth-pop", scope, setOf("nw", "sp"), setOf("sp")))
    }

    @Test fun ambiguousScopedDuplicateGenreIdentityFailsClosed() {
        val a = LibraryGenre("pop", "Pop", listOf(track("a", "First")), 1)
        val b = LibraryGenre("pop", "Pop", listOf(track("b", "Second")), 1)
        assertNull(atlasScopedGenre("pop", listOf(a, b)))
        assertTrue(atlasScopedPlayableTracks("pop", listOf(a, b), setOf("a", "b"),
            emptySet()).isEmpty())
    }

    @Test fun unclassifiedOrMissingKeyCannotOpenAnAtlasGenre() {
        assertFalse(atlasGenreIsEligible(LibraryGenre("", "Vacío", emptyList(), 0)))
        assertNull(atlasGenreSnapshot(LibraryGenre("", "Vacío", emptyList(), 0)))
        val unclassified = groupLibraryGenres(listOf(Track(id = "x", title = "X", genre = ""))).single()
        assertTrue(genreIsUnclassified(unclassified.id))
        assertNull(atlasGenreSnapshot(unclassified))
    }

    @Test fun artistProjectionCarriesExactAlbumAndTrackKeysWithoutNameInference() {
        val t1 = Track(id = "1", title = "One", artist = "a-ha", albumId = "album-a",
            sourceId = "local", filepath = "content://lib/1")
        val t2 = Track(id = "2", title = "Two", artist = "A-HA", albumId = "album-b",
            sourceId = "local", filepath = "content://lib/2")
        val genre = LibraryGenre("pop", "Pop", listOf(t1, t2), 2)
        val projection = requireNotNull(atlasGenreSnapshot(genre)).artistProjections.single()
        assertEquals("a-ha", projection.credit)
        assertEquals(listOf("album-a", "album-b"), projection.albumIds)
        assertEquals(listOf("local\u00001\u0000content://lib/1", "local\u00002\u0000content://lib/2"), projection.trackKeys)
    }

    @Test fun artistProjectionIsBoundedAndDoesNotTreatArtistsAsGenreInfluences() {
        val genre = LibraryGenre("pop", "Pop", (1..20).map { track("$it", "Band $it") }, 0)
        assertEquals(6, atlasGenreSnapshot(genre)?.artists?.size)
        assertTrue(atlasAcceptedRelations("pop", emptyList()).isEmpty())
    }

    @Test fun boundedNavigationRequiresPublishedDestinationAndValidDirectedProvenance() {
        val relation = AtlasVerifiedRelation(
            "new wave", "synth-pop", AtlasRelationKind.ASSOCIATED_WITH,
            listOf(AtlasSource("Rock Hall", "https://rockhall.com/inductees/duran-duran/")),
            "Synth-Pop", "Contexto documentado",
        )
        val root = listOf("new wave")
        val next = atlasAdvanceRoute(root, "new wave", relation, true)
        assertEquals(listOf("new wave", "synth-pop"), next)
        assertEquals(root, atlasPreviousRoute(requireNotNull(next)))
        assertNull(atlasPreviousRoute(root))
        assertNull(atlasAdvanceRoute(root, "pop", relation, true))
        assertNull(atlasAdvanceRoute(root, "new wave", relation.copy(sources = emptyList()), true))
        assertNull(atlasAdvanceRoute(root, "new wave", relation, false))
        assertNull(atlasAdvanceRoute(root, "new wave", relation.copy(toGenreId = "new wave"), true))
    }

    @Test fun relationCycleRewindsHistoryAndNeverGrowsWithoutLimit() {
        val linked = AtlasVerifiedRelation("synth-pop", "new wave",
            AtlasRelationKind.ASSOCIATED_WITH,
            listOf(AtlasSource("Fuente", "https://example.org/")),
        )
        val trail = listOf("new wave", "synth-pop")
        assertEquals(listOf("new wave"), atlasAdvanceRoute(trail, "synth-pop", linked, true))
        val max = listOf("root", "a", "b", "c", "d", "e", "f", "g")
        assertEquals(ATLAS_MAX_ROUTE_DEPTH, max.size)
        val over = AtlasVerifiedRelation("g", "h", AtlasRelationKind.ASSOCIATED_WITH,
            listOf(AtlasSource("Fuente", "https://example.org/")))
        assertNull(atlasAdvanceRoute(max, "g", over, true))
        assertEquals(max.dropLast(1), atlasPreviousRoute(max))
    }

    @Test fun historicalRelationsFailClosedWithoutSourcesAndRejectSelfEdges() {
        val valid = AtlasVerifiedRelation("pop", "synth pop", AtlasRelationKind.SUBGENRE,
            listOf(AtlasSource("Verified reference", "https://example.org/research")))
        val missingSource = valid.copy(toGenreId = "other", sources = emptyList())
        val self = valid.copy(toGenreId = "pop")
        val broken = valid.copy(toGenreId = "rock", sources = listOf(AtlasSource("", "wrong")))
        val malicious = valid.copy(toGenreId = "unsafe", sources =
            listOf(AtlasSource("Fake", "https://")))
        val wrongDirection = valid.copy(fromGenreId = "different")
        assertEquals(listOf(valid), atlasAcceptedRelations("pop",
            listOf(valid, missingSource, self, broken, malicious, wrongDirection, valid)))
    }

    @Test fun crossGenreSameIdDifferentOwnerIsBlockedWithoutPunishingRealMultiGenreTrack() {
        val origin = Track(id = "id42", title = "Origin", genre = "New Wave",
            sourceId = "library-A", filepath = "content://a/id42")
        val foreign = Track(id = "id42", title = "Other file", genre = "Synth-Pop",
            sourceId = "library-B", filepath = "content://b/id42")
        val a = LibraryGenre("new wave", "New Wave", listOf(origin), 1)
        val b = LibraryGenre("synth-pop", "Synth-Pop", listOf(foreign), 1)
        val colliding = listOf(a, b)
        assertEquals(setOf("id42"), atlasAmbiguousTrackIds(colliding))
        assertTrue(atlasScopedPlayableTracks("new wave", colliding, setOf("id42"), emptySet()).isEmpty())
        assertTrue(atlasScopedPlayableTracks("synth-pop", colliding, setOf("id42"), emptySet()).isEmpty())

        // One physical track carrying two verified genre memberships is NOT ambiguous.
        val sameOwner = listOf(a, b.copy(tracks = listOf(origin)))
        assertTrue(atlasAmbiguousTrackIds(sameOwner).isEmpty())
        assertEquals(listOf(origin), atlasScopedPlayableTracks("synth-pop", sameOwner,
            setOf("id42"), emptySet()))
    }

    @Test fun previewIndexesAreBoundToAuthorizedQueueAndDisabledRowsRemainVisible() {
        val a = Track(id = "a", title = "Blocked", genre = "Pop", sourceId = "local",
            filepath = "content://local/a")
        val b = Track(id = "b", title = "Playable", genre = "Pop", sourceId = "local",
            filepath = "content://local/b")
        val c = Track(id = "c", title = "Playable 2", genre = "Pop", sourceId = "local",
            filepath = "content://local/c")
        val genre = LibraryGenre("pop", "Pop", listOf(a, b, c), 3)
        val playable = atlasScopedPlayableTracks("pop", listOf(genre), setOf("a", "b", "c"),
            setOf("a"))
        assertEquals(listOf("b", "c"), playable.map { it.id })
        val preview = atlasTrackPreviews(genre, playable)
        assertEquals(listOf("a", "b", "c"), preview.map { it.track.id })
        assertEquals(listOf(null, 0, 1), preview.map { it.playbackIndex })
        assertEquals(emptyList<AtlasTrackPreview>(), atlasTrackPreviews(null, playable))
    }

    @Test fun previewIsBoundedAndDoesNotDuplicatePhysicalIdentity() {
        val items = (0..22).map { Track(id = "id$it", genre = "Pop", title = "Track $it") }
        val genre = LibraryGenre("pop", "Pop", listOf(items.first()) + items, 0)
        val preview = atlasTrackPreviews(genre, items)
        assertEquals(ATLAS_TRACK_PREVIEW_LIMIT, preview.size)
        assertEquals((0..7).map { "id$it" }, preview.map { it.track.id })
        assertTrue(preview.all { it.playbackIndex != null })
    }


    @Test fun availableOnlyFilterFindsSongsBeyondEightBlockedRows() {
        val tracks = (1..14).map { index ->
            Track(id = "track$index", title = "Track $index", artist = "Band",
                genre = "Pop", sourceId = "local", filepath = "content://local/$index")
        }
        val genre = LibraryGenre("pop", "Pop", tracks, 1)
        val playableIds = tracks.drop(10).map { it.id }.toSet()
        val snapshot = atlasBuildPlaybackSnapshot("pop", listOf(genre), playableIds, emptySet())
        assertEquals(14, genre.tracks.size)
        assertEquals((1..8).map { "track$it" }, snapshot.allPreviews.map { it.track.id })
        assertTrue(snapshot.allPreviews.all { it.playbackIndex == null })
        assertEquals((11..14).map { "track$it" },
            snapshot.playablePreviews.map { it.track.id })
        assertEquals(listOf(0, 1, 2, 3),
            snapshot.playablePreviews.map { it.playbackIndex })
        assertEquals(playableIds.size, snapshot.tracks.size)
    }

    @Test fun scopePlaybackProjectionKeepsOwnersAndPermissionsAcrossVisit() {
        val primary = Track(id = "dup", title = "Primary", artist = "A", genre = "New Wave",
            sourceId = "library-a", filepath = "content://a/dup")
        val foreign = Track(id = "dup", title = "Foreign", artist = "B", genre = "Synth-Pop",
            sourceId = "library-b", filepath = "content://b/dup")
        val unique = Track(id = "ok", title = "Allowed", artist = "C", genre = "Synth-Pop",
            sourceId = "library-b", filepath = "content://b/ok")
        val scopes = listOf(
            LibraryGenre("new wave", "New Wave", listOf(primary), 1),
            LibraryGenre("synth-pop", "Synth-Pop", listOf(foreign, unique), 2),
        )
        val p = atlasBuildPlaybackSnapshot("synth-pop", scopes, setOf("dup", "ok"), emptySet())
        assertEquals(setOf("dup"), p.ambiguousIds)
        assertEquals(listOf("ok"), p.tracks.map { it.id })
        assertEquals(listOf("ok"), p.playablePreviews.map { it.track.id })
        val forbidden = atlasBuildPlaybackSnapshot("synth-pop", scopes, setOf("dup", "ok"), setOf("ok"))
        assertTrue(forbidden.tracks.isEmpty())
        assertTrue(forbidden.playablePreviews.isEmpty())
        val external = atlasBuildPlaybackSnapshot("art rock", scopes, setOf("ok"), emptySet())
        assertTrue(external.tracks.isEmpty())
        assertTrue(external.allPreviews.isEmpty())
    }

    @Test fun breadcrumbsMayOnlyRewindToAnActualVisitedGenre() {
        val trail = listOf("new wave", "synth-pop", "darkwave")
        assertEquals(listOf("new wave", "synth-pop"), atlasRewindRoute(trail, "synth-pop"))
        assertEquals(listOf("new wave"), atlasRewindRoute(trail, "new wave"))
        assertEquals(trail, atlasRewindRoute(trail, "darkwave"))
        assertNull(atlasRewindRoute(trail, "art rock"))
        assertNull(atlasRewindRoute(emptyList(), "new wave"))
        assertNull(atlasRewindRoute((1..9).map { "g$it" }, "g1"))
    }

    @Test fun atlasPagedSearchKeepsAuthorizedQueueIndexesAndSupportsFullLibrary() {
        val tracks = (1..20).map { number ->
            Track(id = "p$number", title = "Tema $number", artist = "Banda",
                album = if (number % 2 == 0) "Disco A" else "Disco B",
                genre = "Pop", sourceId = "local", filepath = "content://local/$number")
        }
        val genre = LibraryGenre("pop", "Pop", tracks, 2)
        val playable = tracks.filter { it.id != "p1" && it.id != "p2" }
        val first = atlasTrackPage(genre, playable, AtlasPreviewFilter.ALL, 0, "")
        assertEquals(8, first.rows.size)
        assertTrue(first.hasNext)
        assertNull(first.rows[0].playbackIndex)
        assertEquals(0, first.rows[2].playbackIndex)
        val second = atlasTrackPage(genre, playable, AtlasPreviewFilter.ALL, 1, "")
        assertEquals("p9", second.rows.first().track.id)
        assertEquals(6, second.rows.first().playbackIndex)
        val last = atlasTrackPage(genre, playable, AtlasPreviewFilter.ALL, 2, "")
        assertEquals(4, last.rows.size)
        assertFalse(last.hasNext)
        val filtered = atlasTrackPage(genre, playable, AtlasPreviewFilter.PLAYABLE_ONLY, 0, "tema 20")
        assertEquals(listOf("p20"), filtered.rows.map { it.track.id })
        assertEquals(listOf(17), filtered.rows.map { it.playbackIndex })
    }

    @Test fun atlasSearchIsReadOnlyBoundedAndCannotSelectForeignGenre() {
        val external = LibraryGenre("jazz", "Jazz", listOf(track("j1", "Jazz Band")), 1)
        val own = LibraryGenre("pop", "Pop", listOf(track("p1", "Pop Band")), 1)
        val missing = atlasTrackPage(null, emptyList(), AtlasPreviewFilter.ALL, 0, "anything")
        assertTrue(missing.rows.isEmpty())
        val result = atlasTrackPage(own, own.tracks, AtlasPreviewFilter.ALL, 0, "jazz")
        assertEquals(0, result.matchingTracks)
        val pastEnd = atlasTrackPage(external, external.tracks,
            AtlasPreviewFilter.ALL, Int.MAX_VALUE, "")
        assertEquals(0, pastEnd.rows.size)
    }


    @Test fun listeningRouteUsesVerifiedEdgesAndOneUniqueOwnerSafeTrackPerGenre() {
        val a = Track(id = "a", title = "New Wave track", sourceId = "local",
            filepath = "content://local/a")
        val b = Track(id = "b", title = "Synth track", sourceId = "local",
            filepath = "content://local/b")
        val genres = listOf(
            LibraryGenre("new wave", "New Wave", listOf(a), 1),
            LibraryGenre("synth-pop", "Synth-Pop", listOf(b), 1),
        )
        val edge = AtlasVerifiedRelation("new wave", "synth-pop",
            AtlasRelationKind.ASSOCIATED_WITH,
            listOf(AtlasSource("Fuente académica", "https://example.org/study")))
        val route = atlasBuildListeningRoute("new wave", genres, setOf("a", "b"),
            emptySet(), emptySet(), listOf(edge))
        assertEquals(listOf("new wave", "synth-pop"), route.stops.map { it.genreId })
        assertEquals(listOf("a", "b"), route.tracks.map { it.id })
        assertTrue(atlasMayDispatchListeningRoute(route, "new wave", true, emptySet()))
        assertFalse(atlasMayDispatchListeningRoute(route, "synth-pop", true, emptySet()))
        assertFalse(atlasMayDispatchListeningRoute(route, "new wave", false, emptySet()))
        assertFalse(atlasMayDispatchListeningRoute(route, "new wave", true, null))
    }

    @Test fun listeningRouteDispatchRejectsDuplicateTrackIdsAndMalformedGenreIds() {
        val first = Track(id = "same", title = "First", sourceId = "owner-a", filepath = "content://a/file")
        val foreign = Track(id = "same", title = "Second", sourceId = "owner-b", filepath = "content://b/file")
        val root = AtlasListeningStop("new wave", "New Wave", first, null)
        val target = AtlasListeningStop("synth-pop", "Synth-Pop", foreign, AtlasRelationKind.ASSOCIATED_WITH)
        val route = AtlasListeningRoute("new wave", listOf(root, target))
        assertFalse(atlasMayDispatchListeningRoute(route, "new wave", true, emptySet()))
        val unique = target.copy(track = foreign.copy(id = "other"))
        assertTrue(atlasMayDispatchListeningRoute(route.copy(stops = listOf(root, unique)), "new wave", true, emptySet()))
        assertFalse(atlasMayDispatchListeningRoute(route.copy(stops = listOf(root, unique.copy(genreId = " synth-pop"))),
            "new wave", true, emptySet()))
    }

    @Test fun listeningRouteNeverUsesAnUnsourcedRelationOrBlockedForeignOwner() {
        val origin = Track(id = "same", title = "First", sourceId = "owner-a",
            filepath = "content://a/file")
        val foreign = Track(id = "same", title = "Second", sourceId = "owner-b",
            filepath = "content://b/file")
        val safe = Track(id = "safe", title = "Allowed", sourceId = "owner-b",
            filepath = "content://b/safe")
        val genres = listOf(
            LibraryGenre("new wave", "New Wave", listOf(origin), 1),
            LibraryGenre("synth-pop", "Synth-Pop", listOf(foreign, safe), 1),
        )
        val edge = AtlasVerifiedRelation("new wave", "synth-pop",
            AtlasRelationKind.ASSOCIATED_WITH,
            listOf(AtlasSource("Revisión", "https://example.org/research")))
        val collisionIds = atlasAmbiguousTrackIds(genres)
        assertEquals(setOf("same"), collisionIds)
        val route = atlasBuildListeningRoute("new wave", genres,
            setOf("same", "safe"), emptySet(), collisionIds, listOf(edge))
        assertTrue(route.tracks.isEmpty())
        assertFalse(atlasMayDispatchListeningRoute(route, "new wave", true, collisionIds))
        val noEvidence = atlasBuildListeningRoute("new wave", genres,
            setOf("same", "safe"), emptySet(), collisionIds,
            listOf(edge.copy(sources = emptyList())))
        assertTrue(noEvidence.tracks.isEmpty())
    }

    @Test fun listeningRouteDoesNotInferAVerifiedSongFromAnHistoricalGenreRelation() {
        val a = Track(id = "a", title = "Track A", sourceId = "local", filepath = "uri:a")
        val b = Track(id = "b", title = "Track B", sourceId = "local", filepath = "uri:b")
        val genres = listOf(LibraryGenre("pop", "Pop", listOf(a), 1),
            LibraryGenre("synth-pop", "Synth Pop", listOf(b), 1))
        val unsourced = AtlasVerifiedRelation("pop", "synth-pop",
            AtlasRelationKind.INFLUENCES, emptyList())
        assertEquals(listOf("a"), atlasBuildListeningRoute("pop", genres,
            setOf("a", "b"), emptySet(), emptySet(), listOf(unsourced))
            .tracks.map { it.id })
    }

    @Test fun graphWindowIsBoundedAndHandlesPagesWithoutInventingEdges() {
        val source = AtlasSource("Archive", "https://example.org/atlas")
        val relations = (1..11).map { index ->
            AtlasVerifiedRelation("pop", "style$index", AtlasRelationKind.ASSOCIATED_WITH,
                listOf(source), "Style $index", "Curated relation")
        }
        val first = atlasGraphWindow(relations, 0)
        assertEquals(3, first.totalPages)
        assertEquals(4, first.relations.size)
        assertEquals("style1", first.relations.first().toGenreId)
        assertEquals((9..11).map { "style$it" },
            atlasGraphWindow(relations, 99).relations.map { it.toGenreId })
        assertEquals(0, atlasGraphWindow(emptyList(), -20).totalPages)
        assertTrue(atlasGraphWindow(emptyList(), 0).relations.isEmpty())
    }

    @Test fun graphSelectionDistinguishesTwoDocumentedKindsForTheSameDestination() {
        val source = AtlasSource("Archive", "https://example.org/genre")
        val one = AtlasVerifiedRelation("pop", "new wave", AtlasRelationKind.INFLUENCES,
            listOf(source), "New Wave", "Cited")
        val two = one.copy(kind = AtlasRelationKind.ASSOCIATED_WITH)
        assertFalse(atlasRelationSelectionKey(one) == atlasRelationSelectionKey(two))
        assertEquals(2, atlasGraphWindow(listOf(one, two), 0).relations.size)
    }

    @Test fun graphArrowheadsNeverPromoteAssociationToAnInfluence() {
        assertEquals(AtlasGraphDirection.FROM_CENTRE,
            atlasGraphDirection(AtlasRelationKind.INFLUENCES))
        assertEquals(AtlasGraphDirection.TO_CENTRE,
            atlasGraphDirection(AtlasRelationKind.INFLUENCED_BY))
        assertEquals(AtlasGraphDirection.NON_CAUSAL,
            atlasGraphDirection(AtlasRelationKind.ASSOCIATED_WITH))
        assertEquals(AtlasGraphDirection.NON_CAUSAL,
            atlasGraphDirection(AtlasRelationKind.FUSION_OF))
        assertEquals(AtlasGraphDirection.NON_CAUSAL,
            atlasGraphDirection(AtlasRelationKind.SUBGENRE_OF))
    }

    @Test fun rowGuardRejectsAnIndexReusedForDifferentPhysicalTrack() {
        val a = Track(id = "a", title = "A", sourceId = "local", filepath = "uri:a")
        val b = Track(id = "b", title = "B", sourceId = "local", filepath = "uri:b")
        val genre = LibraryGenre("pop", "Pop", listOf(a, b), 1)
        val snap = atlasBuildPlaybackSnapshot("pop", listOf(genre), setOf("a", "b"), emptySet())
        val row = AtlasTrackPreview(a, 0)
        assertTrue(atlasMayDispatchTrack(snap, "pop", row, true))
        assertFalse(atlasMayDispatchTrack(snap.copy(tracks = listOf(b, a)), "pop", row, true))
        assertFalse(atlasMayDispatchTrack(snap.copy(tracks = listOf(Track(id = "a", title = "A", sourceId = "local", filepath = "uri:other"))), "pop", row, true))
        assertFalse(atlasMayDispatchTrack(snap, "pop", row, false))
    }

    @Test fun restoredTrailRejectsUnknownRootDuplicatesAndUndocumentedHop() = kotlinx.coroutines.runBlocking {
        val root = "new wave"
        val resolve: suspend (String) -> AtlasEditorialPage? = { MichiAtlasEditorialCatalog.find(it) }
        assertEquals(listOf(root), atlasValidatedTrail(root, listOf("pop", "synth-pop"), resolve))
        assertEquals(listOf(root), atlasValidatedTrail(root, listOf(root, root), resolve))
        assertEquals(listOf(root), atlasValidatedTrail(root, listOf(root, "son cubano"), resolve))
        assertEquals(listOf(root, "synth-pop"), atlasValidatedTrail(root, listOf(root, "synth-pop"), resolve))
        assertEquals(listOf(root), atlasValidatedTrail(root, listOf(root, "synth-pop")) { id ->
            if (id == root) resolve(id) else null
        })
    }

    @Test fun restoredTrailTruncatesWhenAnIntermediateEdgeIsRevoked() = kotlinx.coroutines.runBlocking {
        val root = "new wave"
        val destination = "synth-pop"
        val proposed = listOf(root, destination)
        assertEquals(listOf(root), atlasValidatedTrail(root, proposed) { id ->
            MichiAtlasEditorialCatalog.find(id)?.let { page ->
                if (id == root) page.copy(relations = emptyList()) else page
            }
        })
    }

    @Test fun songScanHonorsCooperativeCancellationCheckpoint() {
        val genre = LibraryGenre("pop", "Pop", listOf(track("a", "A"), track("b", "B")), 1)
        var calls = 0
        try {
            atlasTrackPage(genre, emptyList(), AtlasPreviewFilter.ALL, 0, "") {
                if (++calls == 2) throw kotlinx.coroutines.CancellationException("obsolete")
            }
            org.junit.Assert.fail("Expected cancellation")
        } catch (_: kotlinx.coroutines.CancellationException) {
            assertEquals(2, calls)
        }
    }
    @Test fun reviewedExtensionCanBeVisitedButRemovingItsDestinationTruncatesTrail() = kotlinx.coroutines.runBlocking {
        val seed = requireNotNull(MichiAtlasEditorialCatalog.find("new wave"))
        val extensionId = "fixture-extension"
        val relation = AtlasVerifiedRelation(seed.genreId, extensionId,
            AtlasRelationKind.ASSOCIATED_WITH, listOf(seed.overviewSource))
        val origin = seed.copy(relations = listOf(relation))
        val extension = seed.copy(genreId = extensionId, displayName = "Fixture", relations = emptyList())
        val trail = listOf(seed.genreId, extensionId)
        assertEquals(trail, atlasValidatedTrail(seed.genreId, trail) { id ->
            when (id) { seed.genreId -> origin; extensionId -> extension; else -> null }
        })
        assertEquals(listOf(seed.genreId), atlasValidatedTrail(seed.genreId, trail) { id ->
            if (id == seed.genreId) origin else null
        })
    }

    @Test fun pagedScreenDoesNotBuildUnusedLegacyPreviews() {
        val genre = LibraryGenre("pop", "Pop", listOf(track("a", "A"), track("b", "B")), 1)
        val genres = listOf(genre)
        val classic = atlasBuildPlaybackSnapshot("pop", genres, setOf("a", "b"), setOf("b"))
        val paged = atlasBuildPlaybackSnapshot("pop", genres, setOf("a", "b"), setOf("b"),
            includeLegacyPreviews = false)
        assertEquals(classic.tracks, paged.tracks)
        assertEquals(classic.ambiguousIds, paged.ambiguousIds)
        assertTrue(paged.allPreviews.isEmpty())
        assertTrue(paged.playablePreviews.isEmpty())
        assertEquals(classic.allPreviews, atlasTrackPage(genre, paged.tracks,
            AtlasPreviewFilter.ALL, 0, "").rows)
    }

    @Test fun longArtistProjectionPropagatesCancellation() {
        val genre = LibraryGenre("pop", "Pop", (1..100).map { track("$it", "Same") }, 1)
        var checkpoints = 0
        val failure = runCatching { atlasGenreSnapshot(genre) {
            if (++checkpoints == 12) throw kotlinx.coroutines.CancellationException("obsolete")
        } }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertEquals(12, checkpoints)
    }

    @Test fun listeningRouteStopsBeforeScanningTargetsWithoutAnAuthorizedOrigin() {
        val origin = LibraryGenre("pop", "Pop", listOf(track("a", "A")), 1)
        val target = LibraryGenre("rock", "Rock", (1..100).map { track("r$it", "R") }, 1)
        val edge = AtlasVerifiedRelation("pop", "rock", AtlasRelationKind.ASSOCIATED_WITH,
            listOf(AtlasSource("Archive", "https://example.org/study")))
        var checkpoints = 0
        val route = atlasBuildListeningRoute("pop", listOf(origin, target),
            target.tracks.map { it.id }.toSet(), emptySet(), emptySet(), listOf(edge)) {
            checkpoints++
        }
        assertTrue(route.stops.isEmpty())
        assertTrue(checkpoints < 12)
    }

    @Test fun poppedRouteStatesAreDiscardedButAncestorsRemain() {
        val root = listOf("new wave")
        val first = root + "synth-pop"
        val second = first + "darkwave"
        assertTrue(atlasDiscardedRouteIds(root, first).isEmpty())
        assertEquals(setOf("darkwave"), atlasDiscardedRouteIds(second, first))
        assertEquals(setOf("synth-pop", "darkwave"), atlasDiscardedRouteIds(second, root))
        assertEquals(setOf("synth-pop"), atlasDiscardedRouteIds(first, root + "punk"))
        assertEquals(setOf("foreign"), atlasDiscardedRouteIds(listOf("foreign", "new wave"), root))
    }

    @Test fun malformedHostIdsDoNotReachAtlasOrGenerateCards() {
        val good = LibraryGenre("new wave", "New Wave", listOf(track("a", "A")), 1)
        val badIds = listOf(" pop", "pop ", "x".repeat(97), "bad\tkey", "bad\uD800")
        val bad = badIds.map { LibraryGenre(it, good.title, good.tracks, good.albumCount) }
        assertTrue(atlasGenreIsEligible(good))
        bad.forEach { genre ->
            assertFalse(atlasGenreIsEligible(genre))
            assertNull(atlasScopedGenre(genre.id, bad + good))
        }
        assertEquals(setOf(good.id), atlasPresentGenreIds(bad + good))
    }

    @Test fun unclassifiedGenreCannotBecomeDocumentedRelationEndpoint() {
        val unclassified = groupLibraryGenres(listOf(Track(id = "x", title = "X", genre = ""))).single().id
        val source = AtlasSource("Archive", "https://example.org/study")
        val edge = AtlasVerifiedRelation("pop", unclassified, AtlasRelationKind.ASSOCIATED_WITH, listOf(source))
        assertTrue(atlasAcceptedRelations("pop", listOf(edge)).isEmpty())
        assertTrue(atlasAcceptedRelations(unclassified, listOf(edge.copy(fromGenreId = unclassified, toGenreId = "pop"))).isEmpty())
    }


    @Test fun pagerRejectsStaleResultInvalidStepAndPageCap() {
        val result = AtlasTrackPage(emptyList(), 19, 1, true)
        assertEquals(2, atlasTrackPageStep(result, 1, 1))
        assertEquals(0, atlasTrackPageStep(result, 1, -1))
        assertNull(atlasTrackPageStep(result, 2, 1))
        assertNull(atlasTrackPageStep(result, 1, 2))
        assertNull(atlasTrackPageStep(result.copy(hasNext = false), 1, 1))
        assertNull(atlasTrackPageStep(result.copy(pageIndex = 0), 0, -1))
        assertNull(atlasTrackPageStep(result.copy(pageIndex = ATLAS_TRACK_MAX_PAGE), ATLAS_TRACK_MAX_PAGE, 1))
        assertEquals(ATLAS_TRACK_MAX_PAGE, atlasTrackPage(null, emptyList(),
            AtlasPreviewFilter.ALL, Int.MAX_VALUE, "").pageIndex)
    }

    @Test fun dispatchRejectsAmbiguousOrMalformedSnapshotEvenAtValidIndex() {
        val valid = track("a", "A")
        val snapshot = AtlasPlaybackSnapshot("pop", listOf(valid), setOf("a"), emptyList(), emptyList())
        assertFalse(atlasMayDispatch(snapshot, "pop", 0, true))
        assertFalse(atlasMayDispatch(snapshot.copy(tracks = listOf(track("", "A")),
            ambiguousIds = emptySet()), "pop", 0, true))
        assertFalse(atlasMayDispatch(snapshot.copy(genreId = " pop", ambiguousIds = emptySet()), " pop", 0, true))
        assertTrue(atlasMayDispatch(snapshot.copy(ambiguousIds = emptySet()), "pop", 0, true))
    }
    @Test fun savedTrailRequiresExactScopeRootAndCanonicalBoundedShape() {
        val trail = listOf("new wave", "synth-pop")
        val saved = atlasEncodeSavedTrail("owner-a|1", "new wave", trail)
        assertEquals(trail, atlasRestoreSavedTrail("owner-a|1", "new wave", saved))
        assertNull(atlasRestoreSavedTrail("owner-b|1", "new wave", saved))
        assertNull(atlasRestoreSavedTrail("owner-a|2", "new wave", saved))
        assertNull(atlasRestoreSavedTrail("owner-a|1", "pop", saved))
        assertNull(atlasRestoreSavedTrail("owner-a|1", "new wave", saved + "new wave"))
        assertNull(atlasRestoreSavedTrail("owner-a|1", "new wave", saved + " pop"))
        assertNull(atlasRestoreSavedTrail("owner-a|1", "new wave", saved + (1..8).map { "fixture-$it" }))
        assertEquals(listOf("owner-a|1", "new wave"),
            atlasEncodeSavedTrail("owner-a|1", "new wave", listOf("new wave", "new wave")))
    }


    @Test fun reusableQueryMatchesStandalonePagesAcrossFiltersAndDuplicates() {
        val songs = (0 until 29).map { n ->
            Track(id = "q$n", title = "Tema $n", artist = if (n % 2 == 0) "Ärtist" else "Other",
                album = "Album", sourceId = "owner", filepath = "content://owner/$n")
        }
        val genre = LibraryGenre("pop", "Pop", songs + songs[3].copy(title = "Duplicate"), 1)
        val authorized = songs.filterIndexed { i, _ -> i % 3 != 0 }.reversed()
        for (filter in AtlasPreviewFilter.values()) {
            for (query in listOf("", "  ÄRTIST  ", "tema 2", "duplicate", "not present")) {
                val projection = AtlasTrackQuery.build(genre, authorized, filter, query)
                for (page in listOf(-1, 0, 1, 2, 3, 5, ATLAS_TRACK_MAX_PAGE, Int.MAX_VALUE)) {
                    assertEquals(atlasTrackPage(genre, authorized, filter, page, query), projection.page(page))
                }
            }
        }
    }

    @Test fun reusableQueryPaginatesWithoutRevisitingSourceIterator() {
        val songs = (0 until 30).map { n -> track("q$n", "Artist") }
        var reads = 0
        val counted = object : AbstractList<Track>(), java.util.RandomAccess {
            override val size: Int get() = songs.size
            override fun get(index: Int): Track { reads++; return songs[index] }
        }
        val genre = LibraryGenre("pop", "Pop", counted, 1)
        val projection = AtlasTrackQuery.build(genre, songs, AtlasPreviewFilter.ALL, "")
        reads = 0
        assertEquals(songs.subList(8, 16), requireNotNull(projection.page(1)).rows.map { it.track })
        assertEquals(songs.subList(16, 24), requireNotNull(projection.page(2)).rows.map { it.track })
        assertEquals(16, reads)
        assertEquals(30, projection.matchingTracks)
    }

    @Test fun queryCancellationCannotReturnPartialProjection() {
        val genre = LibraryGenre("pop", "Pop", (0 until 80).map { track("q$it", "Artist") }, 1)
        var checks = 0
        try {
            AtlasTrackQuery.build(genre, emptyList(), AtlasPreviewFilter.ALL, "") {
                if (++checks == 20) throw java.util.concurrent.CancellationException("fixture")
            }
            throw AssertionError("Partial query returned")
        } catch (_: java.util.concurrent.CancellationException) {
            assertEquals(20, checks)
        }
    }

    @Test fun sharedScopeIndexRejectsDuplicatesIncludingEmptyGroupsAndPreservesEmptyUnique() {
        val pop = LibraryGenre("pop", "Pop", listOf(track("a", "A")), 1)
        val duplicate = pop.copy(tracks = emptyList())
        val synth = LibraryGenre("synth-pop", "Synth-Pop", emptyList(), 0)
        val nw = LibraryGenre("new wave", "New Wave", listOf(track("b", "B")), 1)
        val bad = LibraryGenre(" new wave", "Bad", listOf(track("c", "C")), 1)
        val genres = listOf(pop, duplicate, pop, synth, nw, bad)
        val index = AtlasScopedGenreIndex.build(genres)
        for (id in listOf("pop", "synth-pop", "new wave", " new wave", "unknown")) {
            assertEquals(atlasScopedGenre(id, genres), index[id])
        }
        assertEquals(setOf("new wave"), index.presentIds)
        assertEquals(2, index.uniqueCount)
        assertEquals(1, index.duplicateCanonicalIds)
        assertEquals(AtlasScopedEditorialCoverage(2, 2, 1), atlasScopedEditorialCoverage(index))
    }

    @Test fun collisionIndexIgnoresFurtherCopiesOnlyAfterProvingAmbiguity() {
        val a = Track(id = "same", title = "A", sourceId = "a", filepath = "content://a/same")
        val b = a.copy(sourceId = "b", filepath = "content://b/same")
        val blank = a.copy(id = "")
        val good = a.copy(id = "ok")
        val groups = listOf(LibraryGenre("pop", "Pop", listOf(a, a, b, a, b, blank, good, good), 1))
        assertEquals(setOf("same", ""), atlasAmbiguousTrackIds(groups))
    }


    @Test fun retainedPrefixReportsExactTotalsAndRequestsOnlyRealOverflowPages() {
        val songs = (0 until 29).map { track("q$it", "Artist") }
        val genre = LibraryGenre("pop", "Pop", songs, 1)
        val indexed = AtlasTrackQuery.build(genre, songs, AtlasPreviewFilter.ALL, "", retainedPages = 2)
        assertEquals(29, indexed.matchingTracks)
        assertEquals(atlasTrackPage(genre, songs, AtlasPreviewFilter.ALL, 1, ""), indexed.page(1))
        assertTrue(requireNotNull(indexed.page(1)).hasNext)
        assertNull(indexed.page(2))
        assertNull(indexed.page(3))
        assertEquals(atlasTrackPage(genre, songs, AtlasPreviewFilter.ALL, 4, ""), indexed.page(4))
    }


    @Test fun queryDoesNotConfuseSameLogicalIdFromDifferentPhysicalOwners() {
        val first = Track(id = "shared", title = "First", sourceId = "a", filepath = "content://a/1")
        val second = first.copy(title = "Second", sourceId = "b", filepath = "content://b/1")
        val genre = LibraryGenre("pop", "Pop", listOf(first, first.copy(title = "Ignored"), second), 1)
        // This fixture deliberately supplies only the second physical identity.
        // The query is not the authorizer: it must map only the exact physical row.
        val all = requireNotNull(AtlasTrackQuery.build(genre, listOf(second), AtlasPreviewFilter.ALL, "").page(0))
        assertEquals(2, all.matchingTracks)
        assertEquals(listOf(first, second), all.rows.map { it.track })
        assertEquals(listOf(null, 0), all.rows.map { it.playbackIndex })
        val filtered = requireNotNull(AtlasTrackQuery.build(genre, listOf(second), AtlasPreviewFilter.PLAYABLE_ONLY, "").page(0))
        assertEquals(listOf(AtlasTrackPreview(second, 0)), filtered.rows)
    }

    @Test fun listeningRouteSharedIndexMatchesLegacyResolutionAndRejectsDuplicateTargets() {
        val origin = LibraryGenre("new wave", "New Wave", listOf(Track(id = "a", title = "A",
            sourceId = "local", filepath = "content://local/a")), 1)
        val target = LibraryGenre("synth-pop", "Synth-Pop", listOf(Track(id = "b", title = "B",
            sourceId = "local", filepath = "content://local/b")), 1)
        val edge = requireNotNull(MichiAtlasEditorialCatalog.find("new wave")).relations
            .first { it.toGenreId == "synth-pop" }
        val genres = listOf(origin, target)
        val allowed = setOf("a", "b")
        val result = atlasBuildListeningRoute(origin.id, AtlasScopedGenreIndex.build(genres), allowed,
            emptySet(), emptySet(), listOf(edge))
        assertEquals(listOf("a", "b"), result.tracks.map { it.id })
        assertEquals(atlasBuildListeningRoute(origin.id, genres, allowed, emptySet(), emptySet(), listOf(edge)), result)
        val duplicate = AtlasScopedGenreIndex.build(genres + target.copy(tracks = emptyList()))
        assertEquals(listOf("a"), atlasBuildListeningRoute(origin.id, duplicate, allowed,
            emptySet(), emptySet(), listOf(edge)).tracks.map { it.id })
    }


    @Test fun malformedOrDuplicatedTrailCannotAdvanceOrRewind() {
        val edge = AtlasVerifiedRelation("new wave", "synth-pop", AtlasRelationKind.ASSOCIATED_WITH,
            listOf(AtlasSource("Fixture", "https://example.org/source")))
        for (trail in listOf(listOf(" pop", "new wave"), listOf("new wave", "new wave"))) {
            assertNull(atlasAdvanceRoute(trail, "new wave", edge, true))
            assertNull(atlasRewindRoute(trail, "new wave"))
        }
        assertEquals(listOf("new wave", "synth-pop"),
            atlasAdvanceRoute(listOf("new wave"), "new wave", edge, true))
    }

    @Test fun playbackAndStandalonePageDoNotExposeMutableProjections() {
        val song = track("one", "Artist")
        val genre = LibraryGenre("pop", "Pop", listOf(song), 1)
        val snapshot = atlasBuildPlaybackSnapshot("pop", listOf(genre), setOf(song.id), emptySet())
        val page = atlasTrackPage(genre, snapshot.tracks, AtlasPreviewFilter.ALL, 0, "")
        assertTrue(runCatching { (snapshot.tracks as MutableList<*>).clear() }.isFailure)
        assertTrue(runCatching { (snapshot.allPreviews as MutableList<*>).clear() }.isFailure)
        assertTrue(runCatching { (page.rows as MutableList<*>).clear() }.isFailure)
        assertTrue(runCatching { (requireNotNull(atlasGenreSnapshot(genre)).artists as MutableList<*>).clear() }.isFailure)
        assertEquals(listOf(song), snapshot.tracks)
        assertEquals(song, page.rows.single().track)
    }

    private val exactMbid = "05072650-4b05-4e8b-83d0-dba2576e306a"
    private val otherMbid = "6f1d5f9c-2a8e-4b3a-9f0d-3c8a1b2d4e5f"

    private fun exactFixture() {
        // fixture built inside each test to keep locations local
    }


    @Test fun atlasArtistProjectionScalesOnTenThousandSyntheticTracks() {
        val tracks = List(10_000) { index ->
            Track(id = "track-$index", title = "Track $index", artist = "Artist ${index % 20}",
                albumId = "album-${index / 20}", genre = "Pop", sourceId = "local",
                filepath = "content://local/$index")
        }
        val genre = LibraryGenre("pop", "Pop", tracks, 500)
        val started = System.nanoTime()
        val snapshot = requireNotNull(atlasGenreSnapshot(genre))
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("ATLAS-PERF projection tracks=10000 projections=${snapshot.artistProjections.size} elapsedMs=$elapsedMs")
        assertEquals(6, snapshot.artists.size)
        assertEquals(6, snapshot.artistProjections.size)
        assertTrue(snapshot.artistProjections.all { it.trackKeys.isNotEmpty() && it.albumIds.isNotEmpty() })
        assertTrue("bounded projection at 10k tracks took ${elapsedMs}ms", elapsedMs < 5_000)
    }

    @Test fun atlasArtistRouteUsesBoundedIndexAtOneHundredThousandRows() {
        val targetCount = 2048
        val albumCount = 512
        val targetTracks = List(targetCount) { index ->
            Track(id = "target-$index", title = "Target $index", artist = "Exact Artist",
                album = "Album ${index % albumCount}", albumId = "album-${index % albumCount}",
                genre = "Pop", sourceId = "lib", filepath = "content://lib/target-$index")
        }
        val foreignTracks = List(97_952) { index ->
            Track(id = "foreign-$index", title = "Foreign $index", artist = "Foreign ${index % 64}",
                albumId = "foreign-album-${index % 977}", genre = "Pop", sourceId = "lib",
                filepath = "content://lib/foreign-$index")
        }
        val genre = LibraryGenre("pop", "Pop", targetTracks + foreignTracks, 1024)
        val projection = requireNotNull(atlasGenreSnapshot(genre)).artistProjections.first()
        assertEquals("Exact Artist", projection.credit)
        assertEquals(targetCount, projection.occurrences.size)
        val targetRows = targetTracks.map(::atlasOccurrence)
        val foreignRows = foreignTracks.map { track ->
            org.michimusic.mobile.artist.ArtistMembershipOccurrence(
                "lib", track.albumId, "Foreign ${track.id.substringAfter("foreign-").toInt() % 64}",
                org.michimusic.mobile.artist.exactArtistTrackIdentity(track), verifiedMbid = null,
            )
        }
        val rows = targetRows + foreignRows
        val entries = org.michimusic.mobile.artist.planArtistMemberships(targetRows).entries
        val albums = targetTracks.map { atlasAlbum(it) }.distinctBy { it.album.id }
        val measured = mutableListOf<Long>()
        repeat(3) {
            val started = System.nanoTime()
            val route = atlasRoute(projection, rows, entries, albums)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            measured += elapsedMs
            assertTrue(route is AtlasArtistRoute.ExactMembership)
        }
        println("ATLAS-PERF route rows=${rows.size} occurrences=${targetCount} samplesMs=$measured")
        assertTrue("100k-row exact route took ${measured.max()}ms", measured.max() < 3_000)
    }

    @Test fun atlasArtistRouteOpensExactConfirmedLocalDestination() {
        val track = Track(id = "t1", title = "One", artist = "Exact Artist", album = "Album",
            albumId = "album-a", genre = "Pop", sourceId = "local", filepath = "content://local/1")
        val albums = listOf(org.michimusic.data.repository.LocalMediaRepository.LocalAlbum(
            org.michimusic.core.models.Album("album-a", "Album", "Exact Artist", trackCount = 1), listOf(track)))
        val occurrence = org.michimusic.mobile.artist.ArtistMembershipOccurrence(
            "lib", "album-a", "Exact Artist",
            org.michimusic.mobile.artist.exactArtistTrackIdentity(track), verifiedMbid = exactMbid)
        val plan = org.michimusic.mobile.artist.planArtistMemberships(listOf(occurrence))
        val projection = requireNotNull(atlasGenreSnapshot(
            LibraryGenre("pop", "Pop", listOf(track), 1))).artistProjections.single()
        val epoch = org.michimusic.mobile.library.ArtistContextEpoch("root", 1, 2, 3)
        val route = resolveAtlasArtistRoute(
            projection, listOf(occurrence), plan.entries, albums, "lib",
            org.michimusic.core.models.LibraryScope.One("lib"),
            org.michimusic.mobile.library.ArtistIdentityMemberships(true, emptyMap()), epoch,
            "lib", verifiedReady = true, verifiedError = false)
        assertTrue(route is AtlasArtistRoute.StandardDetail)
        assertEquals("Exact Artist", route?.entry?.credit)
        assertEquals(exactMbid, route?.entry?.mbid)
    }

    @Test fun atlasArtistRouteRejectsHomonymsDifferentMbidsAndUnownedRows() {
        val track = Track(id = "t1", title = "One", artist = "Exact Artist", album = "Album",
            albumId = "album-a", genre = "Pop", sourceId = "local", filepath = "content://local/1")
        val albums = listOf(org.michimusic.data.repository.LocalMediaRepository.LocalAlbum(
            org.michimusic.core.models.Album("album-a", "Album", "Exact Artist", trackCount = 1), listOf(track)))
        val key = org.michimusic.mobile.artist.exactArtistTrackIdentity(track)
        val first = org.michimusic.mobile.artist.ArtistMembershipOccurrence(
            "lib", "album-a", "Exact Artist", key, verifiedMbid = exactMbid)
        val second = first.copy(verifiedMbid = otherMbid)
        val plan = org.michimusic.mobile.artist.planArtistMemberships(listOf(first, second))
        val projection = requireNotNull(atlasGenreSnapshot(
            LibraryGenre("pop", "Pop", listOf(track), 1))).artistProjections.single()
        val epoch = org.michimusic.mobile.library.ArtistContextEpoch("root", 1, 2, 3)
        val scope = org.michimusic.core.models.LibraryScope.One("lib")
        assertNull(resolveAtlasArtistRoute(projection, listOf(first, second), plan.entries, albums,
            "lib", scope, org.michimusic.mobile.library.ArtistIdentityMemberships(true, emptyMap()),
            epoch, "lib", true, false))
        // Another owner or a foreign library cannot resolve the row.
        assertNull(resolveAtlasArtistRoute(projection, listOf(first), plan.entries, albums,
            "other", scope, org.michimusic.mobile.library.ArtistIdentityMemberships(true, emptyMap()),
            epoch, "other", true, false))
        // Missing exact keys or unavailable verification stays non-actionable.
        assertNull(resolveAtlasArtistRoute(AtlasArtistProjection("Exact Artist", emptyList(), emptyList()),
            listOf(first), plan.entries, albums, "lib", scope,
            org.michimusic.mobile.library.ArtistIdentityMemberships(true, emptyMap()),
            epoch, "lib", true, false))
        assertNull(resolveAtlasArtistRoute(projection, listOf(first), plan.entries, albums,
            "lib", scope, org.michimusic.mobile.library.ArtistIdentityMemberships(true, emptyMap()),
            epoch, "lib", true, true))
    }

    @Test fun atlasArtistRouteAggregateRequiresUniqueOwnerAndExactRead() {
        val track = Track(id = "t1", title = "One", artist = "Exact Artist", album = "Album",
            albumId = "album-a", genre = "Pop", sourceId = "local", filepath = "content://local/1")
        val albums = listOf(org.michimusic.data.repository.LocalMediaRepository.LocalAlbum(
            org.michimusic.core.models.Album("album-a", "Album", "Exact Artist", trackCount = 1), listOf(track)))
        val occurrence = org.michimusic.mobile.artist.ArtistMembershipOccurrence(
            "lib", "album-a", "Exact Artist",
            org.michimusic.mobile.artist.exactArtistTrackIdentity(track), verifiedMbid = exactMbid)
        val plan = org.michimusic.mobile.artist.planArtistMemberships(listOf(occurrence))
        val projection = requireNotNull(atlasGenreSnapshot(
            LibraryGenre("pop", "Pop", listOf(track), 1))).artistProjections.single()
        val epoch = org.michimusic.mobile.library.ArtistContextEpoch("root", 1, 2, 3)
        val occurrenceKey = org.michimusic.mobile.artist.ArtistContextOccurrence("album-a", "t1")
        val coverage = org.michimusic.mobile.artist.ArtistContextCoverage(
            visible = setOf(occurrenceKey),
            byLibrary = mapOf("lib" to setOf(occurrenceKey)),
            observedLibraryIds = setOf("lib"),
        )
        val unique = org.michimusic.mobile.library.ArtistIdentityMemberships(
            ready = true, byCredit = emptyMap(),
            contexts = mapOf("Exact Artist" to coverage), observedEpoch = epoch)
        val route = resolveAtlasArtistRoute(projection, listOf(occurrence), plan.entries, albums,
            "lib", org.michimusic.core.models.LibraryScope.All, unique, epoch,
            "lib", true, false)
        assertTrue(route is AtlasArtistRoute.ExactMembership)
        // A stale observed epoch or a second visible owner prevents navigation.
        assertNull(resolveAtlasArtistRoute(projection, listOf(occurrence), plan.entries, albums,
            "lib", org.michimusic.core.models.LibraryScope.All,
            unique.copy(observedEpoch = epoch.copy(selectionEpoch = 4)), epoch,
            "lib", true, false))
        val twoOwners = coverage.copy(
            byLibrary = mapOf("lib" to setOf(occurrenceKey), "other" to setOf(occurrenceKey)))
        assertNull(resolveAtlasArtistRoute(projection, listOf(occurrence), plan.entries, albums,
            "lib", org.michimusic.core.models.LibraryScope.All,
            unique.copy(contexts = mapOf("Exact Artist" to twoOwners)), epoch,
            "lib", true, false))
        assertNull(resolveAtlasArtistRoute(projection, listOf(occurrence), plan.entries, albums,
            "lib", org.michimusic.core.models.LibraryScope.All,
            unique.copy(ready = false), epoch, "lib", true, false))
        assertNull(resolveAtlasArtistRoute(projection, listOf(occurrence), plan.entries, albums,
            "lib", org.michimusic.core.models.LibraryScope.All,
            unique.copy(error = true), epoch, "lib", true, false))
    }

    private fun atlasOccurrence(
        track: Track,
        mbid: String? = exactMbid,
        credit: String = track.artist,
        albumId: String = track.albumId,
        libraryId: String = "lib",
    ) = org.michimusic.mobile.artist.ArtistMembershipOccurrence(
        libraryId, albumId, credit,
        org.michimusic.mobile.artist.exactArtistTrackIdentity(track), verifiedMbid = mbid,
    )

    private fun atlasAlbum(
        track: Track,
        albumId: String = track.albumId,
        credit: String = track.artist,
    ) = org.michimusic.data.repository.LocalMediaRepository.LocalAlbum(
        org.michimusic.core.models.Album(albumId.ifBlank { "catalog-album" }, "Album", credit, trackCount = 1),
        listOf(track),
    )

    private fun atlasRoute(
        projection: AtlasArtistProjection,
        rows: List<org.michimusic.mobile.artist.ArtistMembershipOccurrence>,
        entries: List<org.michimusic.mobile.artist.ArtistPresentationEntry>,
        albums: List<org.michimusic.data.repository.LocalMediaRepository.LocalAlbum>,
        scope: org.michimusic.core.models.LibraryScope = org.michimusic.core.models.LibraryScope.One("lib"),
        memberships: org.michimusic.mobile.library.ArtistIdentityMemberships =
            org.michimusic.mobile.library.ArtistIdentityMemberships(true, emptyMap()),
        epoch: org.michimusic.mobile.library.ArtistContextEpoch =
            org.michimusic.mobile.library.ArtistContextEpoch("root", 1, 2, 3),
        exactCollectionLibrary: String? = "lib",
        libraryId: String? = "lib",
        ready: Boolean = true,
        error: Boolean = false,
    ): AtlasArtistRoute? = resolveAtlasArtistRoute(
        projection, rows, entries, albums, libraryId, scope, memberships, epoch,
        exactCollectionLibrary, ready, error,
    )

    @Test fun atlasArtistRouteProvesEveryOccurrenceForVerifiedCreditVariants() {
        val t1 = Track(id = "t1", title = "One", artist = "a-ha", album = "A",
            albumId = "album-a", genre = "Pop", sourceId = "lib", filepath = "content://lib/1")
        val t2 = Track(id = "t2", title = "Two", artist = "A-HA", album = "B",
            albumId = "album-b", genre = "Pop", sourceId = "lib", filepath = "content://lib/2")
        val genre = LibraryGenre("pop", "Pop", listOf(t1, t2), 2)
        val rows = listOf(atlasOccurrence(t1), atlasOccurrence(t2))
        val plan = org.michimusic.mobile.artist.planArtistMemberships(rows)
        val projection = requireNotNull(atlasGenreSnapshot(genre)).artistProjections.single()
        assertEquals(2, projection.occurrences.size)
        assertEquals(listOf("a-ha", "A-HA"), projection.occurrences.map { it.literalCredit })
        val route = atlasRoute(projection, rows, plan.entries, listOf(atlasAlbum(t1), atlasAlbum(t2)))
        assertTrue(route is AtlasArtistRoute.ExactMembership)
        assertEquals(exactMbid, route?.entry?.mbid)
        assertEquals(setOf("a-ha", "A-HA"), route?.entry?.mergedCredits?.toSet())
        assertEquals(listOf("album-a", "album-b"), route?.entry?.albumIds)
    }

    @Test fun atlasArtistRouteRejectsConflictingOrPartialCreditVariants() {
        val t1 = Track(id = "t1", title = "One", artist = "a-ha", albumId = "album-a",
            genre = "Pop", sourceId = "lib", filepath = "content://lib/1")
        val t2 = Track(id = "t2", title = "Two", artist = "A-HA", albumId = "album-b",
            genre = "Pop", sourceId = "lib", filepath = "content://lib/2")
        val genre = LibraryGenre("pop", "Pop", listOf(t1, t2), 2)
        val projection = requireNotNull(atlasGenreSnapshot(genre)).artistProjections.single()
        val conflictRows = listOf(atlasOccurrence(t1, exactMbid), atlasOccurrence(t2, otherMbid))
        assertNull(atlasRoute(projection, conflictRows,
            org.michimusic.mobile.artist.planArtistMemberships(conflictRows).entries,
            listOf(atlasAlbum(t1), atlasAlbum(t2))))
        val mixedRows = listOf(atlasOccurrence(t1, exactMbid), atlasOccurrence(t2, null))
        assertNull(atlasRoute(projection, mixedRows,
            org.michimusic.mobile.artist.planArtistMemberships(mixedRows).entries,
            listOf(atlasAlbum(t1), atlasAlbum(t2))))
    }

    @Test fun atlasArtistRouteRejectsMissingRequestedKeyEvenWhenBothAlbumsArePresent() {
        val t1 = Track(id = "t1", title = "One", artist = "a-ha", albumId = "album-a",
            genre = "Pop", sourceId = "lib", filepath = "content://lib/1")
        val t2 = Track(id = "t2", title = "Two", artist = "A-HA", albumId = "album-b",
            genre = "Pop", sourceId = "lib", filepath = "content://lib/2")
        val otherKey = Track(id = "t2-other", title = "Two", artist = "A-HA", albumId = "album-b",
            genre = "Pop", sourceId = "lib", filepath = "content://lib/2-other")
        val genre = LibraryGenre("pop", "Pop", listOf(t1, t2), 2)
        val projection = requireNotNull(atlasGenreSnapshot(genre)).artistProjections.single()
        val rows = listOf(atlasOccurrence(t1), atlasOccurrence(otherKey))
        val plan = org.michimusic.mobile.artist.planArtistMemberships(rows)
        assertEquals(listOf("album-a", "album-b"), plan.entries.single().albumIds)
        assertNull(atlasRoute(projection, rows, plan.entries,
            listOf(atlasAlbum(t1), atlasAlbum(otherKey))))
    }

    @Test fun atlasArtistRouteRejectsMismatchedCreditAlbumOwnerAndDuplicateRows() {
        val t1 = Track(id = "t1", title = "One", artist = "Exact Artist", albumId = "album-a",
            genre = "Pop", sourceId = "lib", filepath = "content://lib/1")
        val genre = LibraryGenre("pop", "Pop", listOf(t1), 1)
        val projection = requireNotNull(atlasGenreSnapshot(genre)).artistProjections.single()
        val expected = listOf(atlasOccurrence(t1))
        val expectedPlan = org.michimusic.mobile.artist.planArtistMemberships(expected)
        val baseAlbums = listOf(atlasAlbum(t1))

        val wrongCredit = listOf(atlasOccurrence(t1, credit = "Other Artist"))
        assertNull(atlasRoute(projection, wrongCredit,
            org.michimusic.mobile.artist.planArtistMemberships(wrongCredit).entries, baseAlbums))
        val wrongAlbum = listOf(atlasOccurrence(t1, albumId = "album-other"))
        assertNull(atlasRoute(projection, wrongAlbum,
            org.michimusic.mobile.artist.planArtistMemberships(wrongAlbum).entries,
            listOf(atlasAlbum(t1, albumId = "album-other"))))
        val foreignOwnerRows = listOf(atlasOccurrence(t1, libraryId = "other"))
        assertNull(atlasRoute(projection, foreignOwnerRows,
            org.michimusic.mobile.artist.planArtistMemberships(foreignOwnerRows).entries, baseAlbums))
        val duplicateRows = listOf(atlasOccurrence(t1), atlasOccurrence(t1))
        assertNull(atlasRoute(projection, duplicateRows,
            org.michimusic.mobile.artist.planArtistMemberships(expected).entries, baseAlbums))
        assertNull(atlasRoute(projection, expected, expectedPlan.entries, baseAlbums,
            libraryId = "other", exactCollectionLibrary = "other"))

        val duplicateTrack = Track(id = "t1", title = "Duplicate metadata", artist = "Exact Artist",
            albumId = "album-b", genre = "Pop", sourceId = "lib", filepath = "content://lib/1")
        val ambiguousProjection = requireNotNull(atlasGenreSnapshot(
            LibraryGenre("pop", "Pop", listOf(t1, duplicateTrack), 2))).artistProjections.single()
        assertTrue(ambiguousProjection.ambiguous)
        assertNull(atlasRoute(ambiguousProjection, expected, expectedPlan.entries, baseAlbums))
    }

    @Test fun atlasArtistRouteAllowsExactLocalAndBlankAlbumIdOnlyWhenUnique() {
        val local = Track(id = "t1", title = "One", artist = "Local Artist", albumId = "album-a",
            genre = "Pop", sourceId = "lib", filepath = "content://lib/1")
        val localGenre = LibraryGenre("pop", "Pop", listOf(local), 1)
        val localRows = listOf(atlasOccurrence(local, mbid = null))
        val localPlan = org.michimusic.mobile.artist.planArtistMemberships(localRows)
        val localProjection = requireNotNull(atlasGenreSnapshot(localGenre)).artistProjections.single()
        val localRoute = atlasRoute(localProjection, localRows, localPlan.entries,
            listOf(atlasAlbum(local)))
        assertTrue(localRoute is AtlasArtistRoute.StandardDetail)
        assertNull(localRoute?.entry?.mbid)

        val blankAlbum = Track(id = "blank", title = "Legacy", artist = "Local Artist",
            albumId = "", genre = "Pop", sourceId = "lib", filepath = "content://lib/blank")
        val blankGenre = LibraryGenre("pop", "Pop", listOf(blankAlbum), 1)
        val blankRows = listOf(atlasOccurrence(blankAlbum, albumId = "catalog-a"))
        val blankPlan = org.michimusic.mobile.artist.planArtistMemberships(blankRows)
        val blankProjection = requireNotNull(atlasGenreSnapshot(blankGenre)).artistProjections.single()
        assertEquals("", blankProjection.occurrences.single().albumId)
        val blankRoute = atlasRoute(blankProjection, blankRows, blankPlan.entries,
            listOf(atlasAlbum(blankAlbum, albumId = "catalog-a")))
        assertTrue(blankRoute != null)
        assertEquals(listOf("catalog-a"), blankRoute?.entry?.albumIds)

        val ambiguousAlbumRows = listOf(
            atlasOccurrence(blankAlbum, albumId = "catalog-a"),
            atlasOccurrence(blankAlbum, albumId = "catalog-b"),
        )
        assertNull(atlasRoute(blankProjection, ambiguousAlbumRows,
            org.michimusic.mobile.artist.planArtistMemberships(ambiguousAlbumRows).entries,
            listOf(atlasAlbum(blankAlbum, albumId = "catalog-a"), atlasAlbum(blankAlbum, albumId = "catalog-b"))))
        assertNull(atlasRoute(AtlasArtistProjection("Local Artist", listOf("album-a"), emptyList()),
            localRows, localPlan.entries, listOf(atlasAlbum(local))))
    }

    @Test fun atlasArtistProjectionSeparatesOccurrenceBudgetFromIdentityAmbiguity() {
        fun largeGenre(count: Int) = LibraryGenre("pop", "Pop", List(count) { index ->
            Track(id = "large-$index", title = "Track $index", artist = "Large Artist",
                albumId = "large-album-$index", genre = "Pop", sourceId = "lib",
                filepath = "content://lib/large-$index")
        }, count)
        val within = requireNotNull(atlasGenreSnapshot(largeGenre(2048))).artistProjections.single()
        assertEquals(2048, within.occurrences.size)
        assertFalse(within.ambiguous)
        assertFalse(within.projectionLimitExceeded)
        val over = requireNotNull(atlasGenreSnapshot(largeGenre(2049))).artistProjections.single()
        assertEquals(2048, over.occurrences.size)
        assertFalse(over.ambiguous)
        assertTrue(over.projectionLimitExceeded)
        val longKey = Track(id = "long", title = "Long", artist = "Large Artist",
            albumId = "long-album", genre = "Pop", sourceId = "lib",
            filepath = "content://lib/" + "x".repeat(2100))
        val limitedKey = requireNotNull(atlasGenreSnapshot(
            LibraryGenre("pop", "Pop", listOf(longKey), 1))).artistProjections.single()
        assertFalse(limitedKey.ambiguous)
        assertTrue(limitedKey.projectionLimitExceeded)
        val t1 = Track(id = "same", title = "A", artist = "Conflict Artist",
            albumId = "album-a", genre = "Pop", sourceId = "lib", filepath = "content://lib/same")
        val t2 = Track(id = "same", title = "B", artist = "Conflict Artist",
            albumId = "album-b", genre = "Pop", sourceId = "lib", filepath = "content://lib/same")
        val contradictory = requireNotNull(atlasGenreSnapshot(
            LibraryGenre("pop", "Pop", listOf(t1, t2), 2))).artistProjections.single()
        assertTrue(contradictory.ambiguous)
        assertFalse(contradictory.projectionLimitExceeded)
    }

    @Test fun atlasArtistRouteRejectsProjectionLimitExceededEvenWithExactRows() {
        val track = Track(id = "t1", title = "One", artist = "Exact Artist", albumId = "album-a",
            genre = "Pop", sourceId = "lib", filepath = "content://lib/1")
        val albums = listOf(atlasAlbum(track))
        val rows = listOf(atlasOccurrence(track))
        val plan = org.michimusic.mobile.artist.planArtistMemberships(rows)
        val projection = requireNotNull(atlasGenreSnapshot(
            LibraryGenre("pop", "Pop", listOf(track), 1))).artistProjections.single()
            .copy(projectionLimitExceeded = true)
        assertNull(atlasRoute(projection, rows, plan.entries, albums))
    }

    @Test fun atlasArtistRouteAllowsEntryWithOtherSongsOutsideGenre() {
        val t1 = Track(id = "t1", title = "Pop Song", artist = "Exact Artist", albumId = "album-a",
            genre = "Pop", sourceId = "lib", filepath = "content://lib/1")
        val otherGenre = Track(id = "t2", title = "Rock Song", artist = "Exact Artist",
            albumId = "album-b", genre = "Rock", sourceId = "lib", filepath = "content://lib/2")
        val genre = LibraryGenre("pop", "Pop", listOf(t1), 1)
        val rows = listOf(atlasOccurrence(t1), atlasOccurrence(otherGenre))
        val plan = org.michimusic.mobile.artist.planArtistMemberships(rows)
        assertEquals(listOf("album-a", "album-b"), plan.entries.single().albumIds)
        val projection = requireNotNull(atlasGenreSnapshot(genre)).artistProjections.single()
        val route = atlasRoute(projection, rows, plan.entries,
            listOf(atlasAlbum(t1), atlasAlbum(otherGenre)))
        assertTrue(route != null)
        assertEquals(listOf("album-a", "album-b"), route?.entry?.albumIds)
    }
}
