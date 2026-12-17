package org.michimusic.mobile.ui.screens

import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.ui.theme.MichiTheme

/** Navigation and playback authority stay with the existing UI7 panel. */
@RunWith(AndroidJUnit4::class)
class MichiAtlasNavigationComposeTest {
    @get:Rule val rule = createComposeRule()

    private fun awaitMosaicoTile(title: String) {
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag(mosaicArtworkTag(title), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitAtlasPlayability() {
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("michi_atlas_playability_loading")
                .fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun documentedNewWaveMapOpensRelationAndKeepsAudioOwnership() {
        val fixture = genreLayoutFixture()
        var playCount = 0
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = fixture.genres,
                        playableTrackIds = fixture.tracks.map { it.id }.toSet(),
                        currentTrack = null,
                        isPlaying = false,
                        onPlay = { _, _ -> playCount++ },
                    )
                }
            }
        }
        rule.waitForIdle()
        awaitMosaicoTile("New Wave")
        rule.onNodeWithTag(mosaicTileTag("New Wave")).performClick()
        rule.onNodeWithTag("michi_atlas_open_new wave").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen").assertIsDisplayed()
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToNode(
            hasTestTag("michi_atlas_connections_section"))
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").assertExists().performClick()
        rule.onNodeWithTag("michi_atlas_relation_detail").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToNode(
            hasTestTag("michi_atlas_toolbar"))
        rule.onNodeWithContentDescription("Volver a New Wave").performClick()
        rule.onNodeWithTag("genre_detail_header").assertIsDisplayed()
        org.junit.Assert.assertEquals(0, playCount)
    }

    @Test fun connectedGenreTraversalReturnsToOriginWithoutForeignLibraryOrPlayback() {
        val fixture = genreLayoutFixture()
        var plays = 0
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = fixture.genres,
                        playableTrackIds = fixture.tracks.map { it.id }.toSet(),
                        currentTrack = null,
                        isPlaying = false,
                        onPlay = { _, _ -> plays++ },
                    )
                }
            }
        }
        rule.waitForIdle()
        awaitMosaicoTile("New Wave")
        rule.onNodeWithTag(mosaicTileTag("New Wave")).performClick()
        rule.onNodeWithTag("michi_atlas_open_new wave").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_connections_section"))
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_explore_synth-pop"))
        rule.onNodeWithTag("michi_atlas_explore_synth-pop").performScrollTo().performClick()
        rule.onNodeWithTag("michi_atlas_genre_title").assertIsDisplayed()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithTag("michi_atlas_external_library_notice").assertExists()
        rule.onNodeWithTag("michi_atlas_library_count").assertDoesNotExist()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_toolbar"))
        rule.onNodeWithContentDescription("Volver al Atlas anterior").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithTag("michi_atlas_library_count").assertExists()
        // Root back must return to the same original genre detail.
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_toolbar"))
        rule.onNodeWithContentDescription("Volver a New Wave").performClick()
        rule.onNodeWithTag("genre_detail_header").assertIsDisplayed()
        org.junit.Assert.assertEquals(0, plays)
    }


    @Test fun relatedGenreWithScopedSongsShowsItsOwnLibraryAndPlaysOnlyItsOwnTrack() {
        val nw = Track(id = "nw1", title = "New Wave One", artist = "Origin Band",
            genre = "New Wave", sourceId = "local", filepath = "content://local/nw1")
        val synth = Track(id = "sp1", title = "Synth One", artist = "Target Band",
            genre = "Synth-Pop", sourceId = "local", filepath = "content://local/sp1")
        val genres = groupLibraryGenres(listOf(nw, synth))
        val played = mutableListOf<String>()
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = genres,
                        playableTrackIds = setOf("nw1", "sp1"),
                        currentTrack = null, isPlaying = false,
                        onPlay = { tracks, _ -> played += tracks.map { it.id } },
                    )
                }
            }
        }
        awaitMosaicoTile("New Wave")
        rule.onNodeWithTag(mosaicTileTag("New Wave")).performClick()
        rule.onNodeWithTag("michi_atlas_open_new wave").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_connections_section"))
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_explore_synth-pop"))
        rule.onNodeWithTag("michi_atlas_explore_synth-pop").performScrollTo().performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithTag("michi_atlas_library_count").assertExists()
        rule.onNodeWithContentDescription("Reproducir música de Synth-Pop desde Atlas")
            .performClick()
        org.junit.Assert.assertEquals(listOf("sp1"), played)
    }

    @Test fun relatedGenreWithGloballyBlockedTrackDoesNotTriggerPlayback() {
        val nw = Track(id = "nw1", title = "Origin", genre = "New Wave")
        val synth = Track(id = "sp1", title = "Blocked", genre = "Synth-Pop")
        val genres = groupLibraryGenres(listOf(nw, synth))
        var plays = 0
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = genres, playableTrackIds = setOf("nw1", "sp1"),
                        globallyBlockedTrackIds = setOf("sp1"),
                        currentTrack = null, isPlaying = false,
                        onPlay = { _, _ -> plays++ },
                    )
                }
            }
        }
        awaitMosaicoTile("New Wave")
        rule.onNodeWithTag(mosaicTileTag("New Wave")).performClick()
        rule.onNodeWithTag("michi_atlas_open_new wave").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_connections_section"))
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_explore_synth-pop"))
        rule.onNodeWithTag("michi_atlas_explore_synth-pop").performScrollTo().performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithContentDescription("Reproducir música de Synth-Pop desde Atlas")
            .assertIsNotEnabled()
        org.junit.Assert.assertEquals(0, plays)
    }

    @Test fun unpublishedConnectedStyleIsExplainedWithoutPhantomNavigation() {
        // K13 published Techno; Ska remains a documented but unpublished target.
        org.junit.Assert.assertNotNull(MichiAtlasEditorialCatalog.find("techno"))
        org.junit.Assert.assertNull(MichiAtlasEditorialCatalog.find("ska"))
        val genre = LibraryGenre("reggae", "Reggae", emptyList(), 0)
        rule.setContent {
            MichiTheme {
                MichiAtlasGenreScreen(
                    genre = genre, viewMode = GenreViewMode.FEATURED,
                    poster = null, mosaic = null,
                    scopedGenres = listOf(genre), playableTrackIds = emptySet(),
                    globallyBlockedTrackIds = emptySet(),
                    editorialAssets = emptyMap(), mosaicAssets = emptyMap(),
                    scopeIdentity = "test", onBack = {}, onPlay = { _, _ -> },
                    knowledgeProvider = AtlasSeedKnowledgeProvider,
                )
            }
        }
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_connections_section"))
        rule.onNodeWithTag("michi_atlas_relation_ska").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_target_not_published"))
        rule.onNodeWithTag("michi_atlas_target_not_published").assertExists()
        rule.onNodeWithTag("michi_atlas_explore_ska").assertDoesNotExist()
    }

    @Test fun bannerAtlasReturnsToSameGenreWithoutReplacingThePlaybackButtons() {
        val fixture = genreLayoutFixture()
        var playCount = 0
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = fixture.genres,
                        playableTrackIds = fixture.tracks.map { it.id }.toSet(),
                        currentTrack = null,
                        isPlaying = false,
                        onPlay = { _, _ -> playCount++ },
                    )
                }
            }
        }
        rule.waitForIdle()
        awaitMosaicoTile("Pop")
        rule.onNodeWithTag(mosaicTileTag("Pop")).performClick()
        rule.onNodeWithTag("michi_atlas_open_pop").assertIsDisplayed().performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen").assertIsDisplayed()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithTag("michi_atlas_library_count").assertIsDisplayed()
        rule.onNodeWithContentDescription("Volver a Pop").performClick()
        rule.onNodeWithTag("genre_detail_header").assertIsDisplayed()
        rule.onNodeWithContentDescription("Reproducir género Pop").assertIsDisplayed()
        org.junit.Assert.assertEquals(0, playCount)
    }

    @Test fun atlasTrackRowsPlayOnlyTheAuthorizedScopedQueueAndIndex() {
        val blocked = Track(id = "blocked", title = "Blocked", artist = "A",
            genre = "Pop", sourceId = "local", filepath = "content://a")
        val first = Track(id = "first", title = "First", artist = "B",
            genre = "Pop", sourceId = "local", filepath = "content://b")
        val second = Track(id = "second", title = "Second", artist = "C",
            genre = "Pop", sourceId = "local", filepath = "content://c")
        val played = mutableListOf<Pair<List<String>, Int>>()
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = groupLibraryGenres(listOf(blocked, first, second)),
                        playableTrackIds = setOf("blocked", "first", "second"),
                        globallyBlockedTrackIds = setOf("blocked"),
                        currentTrack = null, isPlaying = false,
                        onPlay = { queue, index -> played += queue.map { it.id } to index },
                    )
                }
            }
        }
        awaitMosaicoTile("Pop")
        rule.onNodeWithTag(mosaicTileTag("Pop")).performClick()
        rule.onNodeWithTag("michi_atlas_open_pop").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        awaitAtlasPlayability()
        rule.onNodeWithTag("michi_atlas_track_0").assertIsNotEnabled()
        rule.onNodeWithTag("michi_atlas_track_2").performScrollTo().performClick()
        org.junit.Assert.assertEquals(listOf(listOf("first", "second") to 1), played)
    }

    @Test fun atlasCannotPlayWhenCurrentSessionDisallowsLocalPlayback() {
        val pop = Track(id = "pop1", title = "Pop", genre = "Pop")
        var dispatched = 0
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = groupLibraryGenres(listOf(pop)),
                        playableTrackIds = setOf("pop1"), currentTrack = null,
                        isPlaying = false, onPlay = { _, _ -> dispatched++ },
                        canPlayLocally = { false },
                    )
                }
            }
        }
        awaitMosaicoTile("Pop")
        rule.onNodeWithTag(mosaicTileTag("Pop")).performClick()
        rule.onNodeWithTag("michi_atlas_open_pop").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        awaitAtlasPlayability()
        rule.onNodeWithTag("michi_atlas_track_0").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithContentDescription("Reproducir música de Pop desde Atlas")
            .performScrollTo().assertIsNotEnabled()
        org.junit.Assert.assertEquals(0, dispatched)
    }

    @Test fun exploredRelatedGenreCanOpenItsExactLibraryWithoutStartingPlayback() {
        val nw = Track(id = "nw1", title = "New Wave 1", genre = "New Wave")
        val synth = Track(id = "s1", title = "Synth 1", genre = "Synth-Pop")
        var dispatched = 0
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(genres = groupLibraryGenres(listOf(nw, synth)),
                        playableTrackIds = setOf("nw1", "s1"),
                        currentTrack = null, isPlaying = false,
                        onPlay = { _, _ -> dispatched++ })
                }
            }
        }
        awaitMosaicoTile("New Wave")
        rule.onNodeWithTag(mosaicTileTag("New Wave")).performClick()
        rule.onNodeWithTag("michi_atlas_open_new wave").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_connections_section"))
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_explore_synth-pop"))
        rule.onNodeWithTag("michi_atlas_explore_synth-pop").performScrollTo().performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithTag("michi_atlas_open_library_synth-pop").performScrollTo().performClick()
        rule.onNodeWithTag("genre_detail_title").assertTextEquals("Synth-Pop")
        rule.onNodeWithTag("michi_atlas_genre_screen").assertDoesNotExist()
        org.junit.Assert.assertEquals(0, dispatched)
    }


    @Test fun atlasBannerHasSingleExplicitActionAndSectionJumpsNeverDispatchPlayback() {
        val fixture = genreLayoutFixture()
        var played = 0
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = fixture.genres,
                        playableTrackIds = fixture.tracks.map { it.id }.toSet(),
                        currentTrack = null,
                        isPlaying = false,
                        onPlay = { _, _ -> played++ },
                    )
                }
            }
        }
        awaitMosaicoTile("New Wave")
        rule.onNodeWithTag(mosaicTileTag("New Wave")).performClick()
        rule.onNodeWithTag("genre_detail_header_artwork", useUnmergedTree = true)
            .assertHasNoClickAction()
        rule.onNodeWithTag("michi_atlas_open_new wave").assertIsDisplayed().performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen").assertIsDisplayed()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_section_jumps"))
        rule.onNodeWithTag("michi_atlas_jump_history").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("michi_atlas_history_section").assertIsDisplayed()
        rule.onNodeWithTag("michi_atlas_toolbar").assertIsDisplayed()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_section_jumps"))
        rule.onNodeWithTag("michi_atlas_jump_library").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("michi_atlas_library_section").assertIsDisplayed()
        org.junit.Assert.assertEquals(0, played)
    }

    @Test fun atlasStickyBackAndScopeSwitchDoNotReuseOldBannerOrPlayAction() {
        val fixture = genreLayoutFixture()
        val owner = mutableStateOf("first")
        var plays = 0
        rule.setContent {
            MichiTheme {
                GenreLibraryPanel(genres = fixture.genres,
                    playableTrackIds = fixture.tracks.map { it.id }.toSet(), currentTrack = null,
                    isPlaying = false, onPlay = { _, _ -> plays++ }, scopeKey = owner.value,
                    scopeGeneration = 1L)
            }
        }
        awaitMosaicoTile("New Wave")
        rule.onNodeWithTag(mosaicTileTag("New Wave")).performClick()
        val banner = rule.onNodeWithTag("michi_atlas_open_new wave")
        val oldAction = requireNotNull(banner.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        banner.performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToNode(hasTestTag("michi_atlas_sources_section"))
        rule.onNodeWithTag("michi_atlas_toolbar").assertIsDisplayed()
        rule.runOnIdle { owner.value = "second" }
        rule.onNodeWithTag("genres_overview").assertIsDisplayed()
        rule.runOnIdle { oldAction() }
        rule.onNodeWithTag("michi_atlas_genre_screen").assertDoesNotExist()
        org.junit.Assert.assertEquals(0, plays)
    }

    @Test fun playableOnlyFilterNeverMakesBlockedTrackClickable() {
        val tracks = (1..12).map { n ->
            Track(id = "t$n", title = "Song $n", artist = "Singer", genre = "Pop",
                sourceId = "local", filepath = "content://local/t$n")
        }
        val genres = groupLibraryGenres(tracks)
        var dispatched: List<String> = emptyList()
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = genres,
                        playableTrackIds = setOf("t11", "t12"),
                        currentTrack = null, isPlaying = false,
                        onPlay = { queue, _ -> dispatched = queue.map { it.id } },
                    )
                }
            }
        }
        awaitMosaicoTile("Pop")
        rule.onNodeWithTag(mosaicTileTag("Pop")).performClick()
        rule.onNodeWithTag("michi_atlas_open_pop").performClick()
        awaitAtlasPlayability()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithTag("michi_atlas_filter_playable").performScrollTo().performClick()
        rule.onNodeWithTag("michi_atlas_track_0").performScrollTo().performClick()
        org.junit.Assert.assertEquals(listOf("t11", "t12"), dispatched)
    }


    @Test fun atlasPagesMoreThanEightTracksWithoutChangingQueueOwner() {
        val tracks = (1..19).map { n ->
            Track(id = "p$n", title = "Pop item $n", artist = "Singer", genre = "Pop",
                sourceId = "local", filepath = "content://local/p$n")
        }
        var selectedIndex = -1
        var queue: List<String> = emptyList()
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(genres = groupLibraryGenres(tracks),
                        playableTrackIds = tracks.map { it.id }.toSet(),
                        currentTrack = null, isPlaying = false,
                        onPlay = { rows, index ->
                            selectedIndex = index
                            queue = rows.map { it.id }
                        })
                }
            }
        }
        awaitMosaicoTile("Pop")
        rule.onNodeWithTag(mosaicTileTag("Pop")).performClick()
        rule.onNodeWithTag("michi_atlas_open_pop").performClick()
        awaitAtlasPlayability()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithTag("michi_atlas_song_next").performScrollTo().performClick()
        rule.onNodeWithTag("michi_atlas_track_0").performScrollTo().performClick()
        org.junit.Assert.assertEquals(8, selectedIndex)
        org.junit.Assert.assertEquals(19, queue.size)
        org.junit.Assert.assertEquals("p9", queue[selectedIndex])
    }

    @Test fun atlasSongSearchFindsTrackBeyondInitialPreview() {
        val tracks = (1..20).map { n ->
            Track(id = "p$n", title = "Pop song $n", artist = "Singer", genre = "Pop",
                sourceId = "local", filepath = "content://local/p$n")
        }
        var selectedIndex = -1
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(genres = groupLibraryGenres(tracks),
                        playableTrackIds = tracks.map { it.id }.toSet(),
                        currentTrack = null, isPlaying = false,
                        onPlay = { _, index -> selectedIndex = index })
                }
            }
        }
        awaitMosaicoTile("Pop")
        rule.onNodeWithTag(mosaicTileTag("Pop")).performClick()
        rule.onNodeWithTag("michi_atlas_open_pop").performClick()
        awaitAtlasPlayability()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithTag("michi_atlas_song_search").performScrollTo()
            .performTextInput("Pop song 20")
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("michi_atlas_song_search_loading").fetchSemanticsNodes().isEmpty() &&
                rule.onAllNodes(hasTestTag("michi_atlas_track_0") and
                    hasContentDescription("Pop song 20", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("michi_atlas_track_0").performScrollTo().performClick()
        org.junit.Assert.assertEquals(19, selectedIndex)
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.onNodeWithContentDescription("Limpiar búsqueda Atlas").performScrollTo().performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("michi_atlas_song_search_loading").fetchSemanticsNodes().isEmpty() &&
                rule.onAllNodes(hasTestTag("michi_atlas_track_0") and
                    hasContentDescription("Pop song 1", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("michi_atlas_track_0").performScrollTo().performClick()
        org.junit.Assert.assertEquals(0, selectedIndex)
    }

    @Test fun atlasListeningRouteUsesSamePlaybackAuthorityWithoutAutoplay() {
        val nw = Track(id = "nw1", title = "Wave song", genre = "New Wave",
            sourceId = "local", filepath = "content://local/nw1")
        val synth = Track(id = "sp1", title = "Synth song", genre = "Synth-Pop",
            sourceId = "local", filepath = "content://local/sp1")
        val genres = groupLibraryGenres(listOf(nw, synth))
        val queues = mutableListOf<List<String>>()
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(genres = genres,
                        playableTrackIds = setOf("nw1", "sp1"),
                        currentTrack = null, isPlaying = false,
                        onPlay = { tracks, _ -> queues += tracks.map { it.id } })
                }
            }
        }
        awaitMosaicoTile("New Wave")
        rule.onNodeWithTag(mosaicTileTag("New Wave")).performClick()
        rule.onNodeWithTag("michi_atlas_open_new wave").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_connections_section"))
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("michi_atlas_route_loading")
                .fetchSemanticsNodes().isEmpty()
        }
        org.junit.Assert.assertTrue(queues.isEmpty())
        rule.onNodeWithTag("michi_atlas_route_play").performScrollTo().performClick()
        org.junit.Assert.assertEquals(listOf(listOf("nw1", "sp1")), queues)
    }

    @Test fun graphHasAccessibleListAlternativeAndNoAutomaticPlayback() {
        val fixture = genreLayoutFixture()
        var playCount = 0
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = fixture.genres,
                        playableTrackIds = fixture.tracks.map { it.id }.toSet(),
                        currentTrack = null,
                        isPlaying = false,
                        onPlay = { _, _ -> playCount++ },
                    )
                }
            }
        }
        awaitMosaicoTile("New Wave")
        rule.onNodeWithTag(mosaicTileTag("New Wave")).performClick()
        rule.onNodeWithTag("michi_atlas_open_new wave").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_connections_section"))
        rule.onNodeWithTag("michi_atlas_view_diagram").assertExists()
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").performClick()
        rule.onNodeWithTag("michi_atlas_relation_detail").assertExists()
        rule.onNodeWithTag("michi_atlas_view_list").performClick()
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").assertExists()
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").performClick()
        rule.onNodeWithTag("michi_atlas_relation_detail").assertExists()
        org.junit.Assert.assertEquals(0, playCount)
    }

    @Test fun atlasImportActionIsAbsentWithoutTrustedConfiguration() {
        val genre = LibraryGenre("pop", "Pop", emptyList(), 0)
        rule.setContent {
            MichiTheme {
                MichiAtlasGenreScreen(genre = genre, viewMode = GenreViewMode.FEATURED,
                    poster = null, mosaic = null, scopedGenres = listOf(genre),
                    playableTrackIds = emptySet(), globallyBlockedTrackIds = emptySet(),
                    editorialAssets = emptyMap(), mosaicAssets = emptyMap(),
                    scopeIdentity = "import-test", onBack = {}, onPlay = { _, _ -> })
            }
        }
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_sources_section"))
        rule.onNodeWithTag("michi_atlas_import_open").assertDoesNotExist()
        rule.onNodeWithTag("michi_atlas_editorial_status").assertExists()
    }

    @Test fun genericVerifierCannotExposePersistentImporter() {
        val key = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val verifier = AtlasEvidenceImportVerifier(mapOf("fixture-key" to key.public), setOf("pop"), registrySha256 = "a".repeat(64))
        val genre = LibraryGenre("pop", "Pop", emptyList(), 0)
        var plays = 0
        rule.setContent {
            MichiTheme {
                MichiAtlasGenreScreen(genre = genre, viewMode = GenreViewMode.FEATURED,
                    poster = null, mosaic = null, scopedGenres = listOf(genre),
                    playableTrackIds = emptySet(), globallyBlockedTrackIds = emptySet(),
                    editorialAssets = emptyMap(), mosaicAssets = emptyMap(),
                    scopeIdentity = "import-test", onBack = {}, onPlay = { _, _ -> plays++ },
                    importVerifier = verifier)
            }
        }
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_sources_section"))
        rule.onNodeWithTag("michi_atlas_import_open").assertDoesNotExist()
        org.junit.Assert.assertEquals(0, plays)
    }

    @Test fun admittedImportDialogCanCloseWithoutSelectingOrConsenting() {
        val key = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pub = key.public as java.security.interfaces.RSAPublicKey
        val registry = requireNotNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry(
            "fixture-v1", MichiAtlasEditorialCatalog.curatedKeys().sorted()))
        val verifier = requireNotNull(atlasEditorialVerifier(listOf(AtlasEditorialPin(
            "fixture-key", pub, atlasImportDigest(pub.encoded), 1, 5)), registry))
        var closed = false
        rule.setContent {
            MichiTheme {
                // Direct dialog fixture: never installs a test policy floor in app storage.
                MichiAtlasImportDialog(verifier) { closed = true }
            }
        }
        rule.onNodeWithTag("michi_atlas_import_select").assertExists()
        rule.onNodeWithTag("michi_atlas_import_confirm").assertDoesNotExist()
        rule.onNodeWithTag("michi_atlas_import_close").performClick()
        rule.runOnIdle { org.junit.Assert.assertTrue(closed) }
    }


    @Test fun repeatedOldPagerActionCannotSkipAResultPage() {
        val tracks = (1..25).map { n ->
            Track(id = "p$n", title = "Pop item $n", artist = "Singer", genre = "Pop",
                sourceId = "local", filepath = "content://local/p$n")
        }
        val genre = LibraryGenre("pop", "Pop", tracks, 1)
        var selectedIndex = -1
        rule.setContent {
            MichiTheme {
                MichiAtlasGenreScreen(genre = genre, viewMode = GenreViewMode.FEATURED,
                    poster = null, mosaic = null, scopedGenres = listOf(genre),
                    playableTrackIds = tracks.map { it.id }.toSet(), globallyBlockedTrackIds = emptySet(),
                    editorialAssets = emptyMap(), mosaicAssets = emptyMap(), scopeIdentity = "pager-test",
                    onBack = {}, onPlay = { _, index -> selectedIndex = index })
            }
        }
        awaitAtlasPlayability()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        val next = rule.onNodeWithTag("michi_atlas_song_next").performScrollTo()
        val action = requireNotNull(next.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle { action(); action() }
        rule.onNodeWithTag("michi_atlas_track_0").performScrollTo().performClick()
        org.junit.Assert.assertEquals(8, selectedIndex)
    }

    @Test fun staleTrackActionCannotCrossScopeEvenWithIdenticalGenreAndTrackId() {
        val first = Track(id = "shared", title = "First owner", artist = "Fixture",
            genre = "Pop", sourceId = "owner-a", filepath = "content://fixture/a")
        val second = Track(id = "shared", title = "Second owner", artist = "Fixture",
            genre = "Pop", sourceId = "owner-b", filepath = "content://fixture/b")
        val owner = mutableStateOf(false)
        val played = mutableListOf<String>()
        rule.setContent {
            MichiTheme {
                val current = if (owner.value) second else first
                val genre = LibraryGenre("pop", "Pop", listOf(current), 1)
                MichiAtlasGenreScreen(genre = genre, viewMode = GenreViewMode.FEATURED,
                    poster = null, mosaic = null, scopedGenres = listOf(genre),
                    playableTrackIds = setOf("shared"), globallyBlockedTrackIds = emptySet(),
                    editorialAssets = emptyMap(), mosaicAssets = emptyMap(),
                    scopeIdentity = if (owner.value) "owner-b|1" else "owner-a|1",
                    knowledgeProvider = AtlasSeedKnowledgeProvider,
                    onBack = {}, onPlay = { tracks, _ -> played += tracks.single().sourceId })
            }
        }
        awaitAtlasPlayability()
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("michi_atlas_track_0").fetchSemanticsNodes().isNotEmpty() }
        val old = requireNotNull(rule.onNodeWithTag("michi_atlas_track_0").performScrollTo()
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle { owner.value = true }
        rule.waitForIdle()
        rule.runOnIdle { old(); org.junit.Assert.assertTrue(played.isEmpty()) }
        awaitAtlasPlayability()
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("michi_atlas_track_0").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("michi_atlas_track_0").performScrollTo().performClick()
        rule.runOnIdle { org.junit.Assert.assertEquals(listOf("owner-b"), played) }
    }

    @Test fun queuedTrackActionRechecksLivePlaybackPermissionBeforeRecomposition() {
        val track = Track(id = "fixture", title = "Fixture", artist = "Fixture",
            genre = "Pop", sourceId = "local", filepath = "content://fixture/track")
        val genre = LibraryGenre("pop", "Pop", listOf(track), 1)
        var permit = true
        var plays = 0
        rule.setContent {
            MichiTheme {
                MichiAtlasGenreScreen(genre = genre, viewMode = GenreViewMode.FEATURED,
                    poster = null, mosaic = null, scopedGenres = listOf(genre),
                    playableTrackIds = setOf("fixture"), globallyBlockedTrackIds = emptySet(),
                    editorialAssets = emptyMap(), mosaicAssets = emptyMap(), scopeIdentity = "permit-test|1",
                    knowledgeProvider = AtlasSeedKnowledgeProvider, canPlayLocally = { permit },
                    onBack = {}, onPlay = { _, _ -> plays++ })
            }
        }
        awaitAtlasPlayability()
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("michi_atlas_track_0").fetchSemanticsNodes().isNotEmpty() }
        val action = requireNotNull(rule.onNodeWithTag("michi_atlas_track_0").performScrollTo()
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle { permit = false; action(); org.junit.Assert.assertEquals(0, plays) }
        rule.runOnIdle { permit = true; action(); org.junit.Assert.assertEquals(1, plays) }
    }

    @Test fun closedImportDialogRejectsRetainedCloseAndSelectCallbacks() {
        val key = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pub = key.public as java.security.interfaces.RSAPublicKey
        val registry = requireNotNull(AtlasGenreRegistrySnapshot.fromCanonicalRegistry(
            "fixture-v1", MichiAtlasEditorialCatalog.curatedKeys().sorted()))
        val verifier = requireNotNull(atlasEditorialVerifier(listOf(AtlasEditorialPin(
            "fixture-key", pub, atlasImportDigest(pub.encoded), 1, 5)), registry))
        var closes = 0
        rule.setContent { MichiTheme { MichiAtlasImportDialog(verifier) { closes++ } } }
        val close = requireNotNull(rule.onNodeWithTag("michi_atlas_import_close")
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val select = requireNotNull(rule.onNodeWithTag("michi_atlas_import_select")
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        // Parent intentionally keeps dialog composed until assertions complete.
        rule.runOnIdle { close(); close(); select(); org.junit.Assert.assertEquals(1, closes) }
        rule.onNodeWithTag("michi_atlas_import_select").assertDoesNotExist()
        rule.onNodeWithTag("michi_atlas_import_confirm").assertDoesNotExist()
        rule.onNodeWithTag("michi_atlas_import_close").assertIsNotEnabled()
    }

    @Test fun queuedExploreActionCannotCrossEvidenceEpochBeforeRecomposition() {
        val track = Track(id = "nw", title = "Fixture", artist = "Fixture",
            genre = "New Wave", sourceId = "local", filepath = "content://fixture/nw")
        val genre = LibraryGenre("new wave", "New Wave", listOf(track), 1)
        val epoch = kotlinx.coroutines.flow.MutableStateFlow(AtlasEvidenceEpoch(0))
        val provider = object : AtlasKnowledgeEvidenceProvider {
            override val changes = epoch
            override suspend fun findApprovedEvidence(canonicalGenreId: String) =
                AtlasSeedKnowledgeProvider.findApprovedEvidence(canonicalGenreId)
        }
        var plays = 0
        rule.setContent {
            MichiTheme {
                MichiAtlasGenreScreen(genre = genre, viewMode = GenreViewMode.FEATURED,
                    poster = null, mosaic = null, scopedGenres = listOf(genre),
                    playableTrackIds = setOf("nw"), globallyBlockedTrackIds = emptySet(),
                    editorialAssets = emptyMap(), mosaicAssets = emptyMap(), scopeIdentity = "epoch-test|1",
                    knowledgeProvider = provider, onBack = {}, onPlay = { _, _ -> plays++ })
            }
        }
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_connections_section"))
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_explore_synth-pop"))
        val explore = requireNotNull(rule.onNodeWithTag("michi_atlas_explore_synth-pop")
            .performScrollTo().fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle {
            epoch.value = AtlasEvidenceEpoch(1, updating = true)
            explore()
            epoch.value = AtlasEvidenceEpoch(2)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToIndex(0)
        rule.onNodeWithTag("michi_atlas_genre_title").assertTextEquals("New Wave")
        rule.runOnIdle { org.junit.Assert.assertEquals(0, plays) }
    }
    @Test fun savedRouteRestoresSameScopeWithoutDispatchingPlayback() {
        val track = Track(id = "nw", title = "Fixture", artist = "Fixture", genre = "New Wave",
            sourceId = "local", filepath = "content://fixture/nw")
        val genre = LibraryGenre("new wave", "New Wave", listOf(track), 1)
        var plays = 0
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            MichiTheme {
                MichiAtlasGenreScreen(genre = genre, viewMode = GenreViewMode.FEATURED,
                    poster = null, mosaic = null, scopedGenres = listOf(genre),
                    playableTrackIds = setOf("nw"), globallyBlockedTrackIds = emptySet(),
                    editorialAssets = emptyMap(), mosaicAssets = emptyMap(), scopeIdentity = "restore|1",
                    knowledgeProvider = AtlasSeedKnowledgeProvider,
                    onBack = {}, onPlay = { _, _ -> plays++ })
            }
        }
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToNode(hasTestTag("michi_atlas_connections_section"))
        rule.onNodeWithTag("michi_atlas_relation_synth-pop").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToNode(hasTestTag("michi_atlas_explore_synth-pop"))
        rule.onNodeWithTag("michi_atlas_explore_synth-pop").performScrollTo().performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("michi_atlas_genre_screen").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("michi_atlas_genre_title").assertTextEquals("Synth-Pop")
        restoration.emulateSavedInstanceStateRestore()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("michi_atlas_genre_screen").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToIndex(0)
        rule.onNodeWithTag("michi_atlas_genre_title").assertTextEquals("Synth-Pop")
        rule.onNodeWithContentDescription("Volver al Atlas anterior").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("michi_atlas_genre_screen").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("michi_atlas_genre_screen").performScrollToIndex(0)
        rule.onNodeWithTag("michi_atlas_genre_title").assertTextEquals("New Wave")
        rule.runOnIdle { org.junit.Assert.assertEquals(0, plays) }
    }


    @Test fun atlasArtistRowsNavigateOnlyWhenHostSuppliesExactCurrentDestination() {
        val confirmed = Track(id = "c1", title = "Confirmed Song", artist = "Confirmed Artist",
            albumId = "album-c", genre = "Pop", sourceId = "local", filepath = "content://fixture/c1")
        val ambiguous = Track(id = "a1", title = "Ambiguous Song", artist = "Ambiguous Artist",
            albumId = "album-a", genre = "Pop", sourceId = "local", filepath = "content://fixture/a1")
        val genre = LibraryGenre("pop", "Pop", listOf(confirmed, ambiguous), 2)
        var allowed = true
        var opened = mutableListOf<String>()
        var canCalls = 0
        val navigation = AtlasArtistNavigation(
            canOpen = { row ->
                if (row.credit == "Confirmed Artist") { canCalls++; allowed } else false
            },
            open = { row -> if (allowed && row.credit == "Confirmed Artist") { opened += row.credit; true } else false },
        )
        rule.setContent {
            MichiTheme {
                MichiAtlasGenreScreen(genre = genre, viewMode = GenreViewMode.FEATURED,
                    poster = null, mosaic = null, scopedGenres = listOf(genre),
                    playableTrackIds = setOf("c1", "a1"), globallyBlockedTrackIds = emptySet(),
                    editorialAssets = emptyMap(), mosaicAssets = emptyMap(), scopeIdentity = "artist-bridge|1",
                    knowledgeProvider = AtlasSeedKnowledgeProvider, artistNavigation = navigation,
                    onBack = {}, onPlay = { _, _ -> })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("michi_atlas_artist_Confirmed Artist").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("michi_atlas_artist_Ambiguous Artist").assertHasNoClickAction()
        assertEquals(0, opened.size)
        rule.onNodeWithTag("michi_atlas_artist_Confirmed Artist").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf("Confirmed Artist"), opened) }
        allowed = false
        rule.waitForIdle()
        rule.onNodeWithTag("michi_atlas_artist_Confirmed Artist").performClick()
        rule.runOnIdle { assertEquals(1, opened.size) }
        assertTrue(canCalls > 0)
    }

    @Test fun atlasArtistRowsUseRealGenreHostWiringAndBackKeepsGenreState() {
        val confirmed = Track(id = "c1", title = "Confirmed Song", artist = "Confirmed Artist",
            albumId = "album-c", genre = "Pop", sourceId = "local", filepath = "content://fixture/c1")
        var opened: AtlasArtistProjection? = null
        val genre = LibraryGenre("pop", "Pop", listOf(confirmed), 1)
        rule.setContent {
            MichiTheme {
                Box(Modifier.width(411.dp).fillMaxHeight()) {
                    GenreLibraryPanel(
                        genres = listOf(genre),
                        playableTrackIds = setOf("c1"),
                        currentTrack = null,
                        isPlaying = false,
                        onPlay = { _, _ -> },
                        artistNavigation = AtlasArtistNavigation(
                            canOpen = { row -> row.credit == "Confirmed Artist" && row.trackKeys.isNotEmpty() },
                            open = { row -> opened = row; true },
                        ),
                    )
                }
            }
        }
        rule.waitForIdle()
        awaitMosaicoTile("Pop")
        rule.onNodeWithTag(mosaicTileTag("Pop")).performClick()
        rule.onNodeWithTag("michi_atlas_open_pop").performClick()
        rule.onNodeWithTag("michi_atlas_genre_screen")
            .performScrollToNode(hasTestTag("michi_atlas_library_section"))
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("michi_atlas_artist_Confirmed Artist").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("michi_atlas_artist_Confirmed Artist").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals("Confirmed Artist", opened?.credit)
            assertEquals(listOf("album-c"), opened?.albumIds)
            assertEquals(listOf("local\u0000c1\u0000content://fixture/c1"), opened?.trackKeys)
        }
        rule.onNodeWithContentDescription("Volver a Pop").performClick()
        rule.onNodeWithTag("genre_detail_header").assertIsDisplayed()
        rule.onNodeWithTag("michi_atlas_genre_screen").assertDoesNotExist()
    }
}
