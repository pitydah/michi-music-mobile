package org.michimusic.mobile.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import org.michimusic.mobile.ui.components.premium.MichiPlaybackControls
import org.michimusic.mobile.ui.components.premium.PlaybackControlUiState
import org.michimusic.mobile.ui.theme.AeroSeekerStyle
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.MichiTypography
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private data class NowPlayingVisualState(
    val title: String = "Das Modell",
    val artist: String = "Kraftwerk",
    val showNotice: Boolean = false,
    val hasNext: Boolean = true,
    val hasStatus: Boolean = false,
    val hasSeekerFallback: Boolean = false,
    val position: Float = 35f,
    val duration: Float = 210f,
)

private data class NowPlayingScenario(
    val width: Int,
    val height: Int,
    val fontScale: Float = 1f,
    val state: NowPlayingVisualState = NowPlayingVisualState(),
)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, qualifiers = "w1200dp-h2200dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UI9NowPlayingAdaptiveLayoutTest {
    @get:Rule val compose = createComposeRule()

    private var favoriteClicks = 0
    private var playClicks = 0
    private var queueClicks = 0
    private var signalClicks = 0
    private var routeClicks = 0

    @Composable
    private fun Host(
        width: Dp,
        height: Dp,
        fontScale: Float,
        state: NowPlayingVisualState,
        scrollState: ScrollState,
        density: Float = 1f,
        ambientBackground: Boolean = false,
    ) {
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
            MichiTheme {
                Box(Modifier.width(width).testTag("test_root")) {
                    if (ambientBackground) {
                        org.michimusic.mobile.ui.motion.AeroDynamicMeshBackground(
                            track = null,
                            playing = true,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    UI9NowPlayingAdaptiveLayout(
                        safeHeight = height,
                        trackId = "das-modell",
                        title = state.title,
                        artist = state.artist,
                        showIndexedNotice = state.showNotice,
                        scrollState = scrollState,
                        header = {
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .testTag("test_header"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MichiIconAction(
                                    icon = Icons.Filled.ExpandMore,
                                    contentDescription = "Colapsar reproductor",
                                    onClick = {},
                                    iconSize = 24.dp,
                                    minTargetSize = 48.dp,
                                    testTag = "now_playing_close_button",
                                )
                                MichiControlBadge(
                                    activeEndpoint = PlaybackEndpoint.LocalPhone,
                                    endpoints = emptyList(),
                                    currentTrackTitle = state.title,
                                    isPlaying = true,
                                    expanded = false,
                                    errorMessage = null,
                                    previews = emptyMap(),
                                    onToggle = {},
                                    onDismiss = {},
                                    onSelect = {},
                                )
                            }
                        },
                        artwork = { side ->
                            UI9NowPlayingArtworkSlot(side) { frame ->
                                Box(frame.background(Color(0xFF211A30)))
                            }
                        },
                        favorite = {
                            MichiIconAction(
                                icon = Icons.Filled.FavoriteBorder,
                                contentDescription = "Añadir a favoritos",
                                onClick = { favoriteClicks++ },
                                iconSize = 22.dp,
                                minTargetSize = 48.dp,
                                testTag = "now_playing_favorite_button",
                            )
                        },
                        seeker = {
                            Column(Modifier.fillMaxWidth().testTag("test_seeker_block")) {
                                GradientProgressBar(
                                    currentValue = state.position,
                                    maxValue = state.duration,
                                    onSeek = {},
                                    trackHeight = 4.dp,
                                    showThumb = true,
                                    testTag = "now_playing_seeker",
                                    appearance = ProgressAppearance.MICHI_AURORA,
                                    aeroStyle = AeroSeekerStyle.WAVY,
                                    playing = false,
                                )
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 16.dp)
                                        .testTag("now_playing_times"),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "1:23",
                                        style = MichiTypography.microLabel,
                                        color = Color(0xCCFFFFFF),
                                        modifier = Modifier.testTag("now_playing_elapsed"),
                                    )
                                    Text(
                                        text = "3:45",
                                        style = MichiTypography.microLabel,
                                        color = Color(0xCCFFFFFF),
                                        modifier = Modifier.testTag("now_playing_duration"),
                                    )
                                }
                                if (state.hasSeekerFallback) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "Forma de onda no disponible; barra de progreso original",
                                        style = MichiTypography.microLabel,
                                        modifier = Modifier.fillMaxWidth()
                                            .testTag("now_playing_seeker_fallback"),
                                    )
                                }
                            }
                        },
                        transport = {
                            Box(Modifier.fillMaxWidth().testTag("test_transport_block")) {
                                MichiPlaybackControls(
                                    state = PlaybackControlUiState(
                                        isPlaying = false,
                                        canSkipPrevious = true,
                                        canSkipNext = true,
                                        canPlayPause = true,
                                        isShuffleEnabled = false,
                                        repeatMode = 0,
                                        isLoading = false,
                                    ),
                                    onPlayPause = { playClicks++ },
                                    onSkipPrevious = {},
                                    onSkipNext = {},
                                    onToggleShuffle = {},
                                    onCycleRepeat = {},
                                    playPauseTestTag = "now_playing_play_pause",
                                    prevTestTag = "now_playing_prev",
                                    nextTestTag = "now_playing_next",
                                    repeatTestTag = "now_playing_repeat",
                                    shuffleTestTag = "now_playing_shuffle",
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        },
                        actions = {
                            UI9ReachActions(Modifier.fillMaxWidth()) {
                                val actionTags = listOf(
                                    "now_playing_queue_button",
                                    "sleep_timer_button",
                                    "equalizer_button",
                                    "now_playing_more_button",
                                    "now_playing_reach_close",
                                )
                                actionTags.forEachIndexed { index, tag ->
                                    MichiIconAction(
                                        icon = Icons.Filled.MoreVert,
                                        contentDescription = "Acción $index",
                                        onClick = { if (index == 0) queueClicks++ },
                                        iconSize = 22.dp,
                                        minTargetSize = 48.dp,
                                        testTag = tag,
                                    )
                                }
                            }
                        },
                        footer = {
                            Column(
                                modifier = Modifier.fillMaxWidth().testTag("test_footer_block"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (state.hasNext) {
                                    Text(
                                        text = "Siguiente: Neon Lights",
                                        style = MichiTypography.metadata,
                                        color = Color(0xB3FFFFFF),
                                        modifier = Modifier.testTag("test_next_track"),
                                    )
                                    Spacer(Modifier.height(6.dp))
                                }
                                AeroSignalRouteStrip(
                                    signalLabel = "FLAC · 44,1 kHz · 16 bit",
                                    signalDescription = "PCM interno no observado; la salida física no está verificada.",
                                    destination = "Este teléfono",
                                    onSignalClick = { signalClicks++ },
                                    onDestinationClick = { routeClicks++ },
                                    modifier = Modifier.testTag("test_signal_strip"),
                                )
                                if (state.hasStatus) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Reproduciendo en local",
                                        style = MichiTypography.microLabel,
                                        color = Color(0xB3FFFFFF),
                                        modifier = Modifier.testTag("test_status_notice"),
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun requireBounds(tag: String): Rect {
        compose.onNodeWithTag(tag, useUnmergedTree = true).assertExists()
        return bounds(tag)
    }

    @Test fun referenceWindowsFitWithoutMandatoryScrollAndPreserveExactGaps() {
        var scenario by mutableStateOf(NowPlayingScenario(320, 640))
        val scrollState = ScrollState(0)
        compose.setContent {
            Host(scenario.width.dp, scenario.height.dp, scenario.fontScale,
                scenario.state, scrollState)
        }
        for (current in listOf(
            NowPlayingScenario(320, 640),
            NowPlayingScenario(360, 680),
            NowPlayingScenario(393, 740),
            NowPlayingScenario(393, 780),
            NowPlayingScenario(412, 840),
            NowPlayingScenario(480, 900),
        )) {
            compose.runOnIdle { scenario = current }
            compose.waitForIdle()

            val header = requireBounds("test_header")
            val artwork = requireBounds("now_playing_artwork_frame")
            val metadata = requireBounds("now_playing_metadata_block")
            val title = requireBounds("now_playing_title_slot")
            val artist = requireBounds("now_playing_artist_slot")
            val seekerBlock = requireBounds("test_seeker_block")
            val times = requireBounds("now_playing_times")
            val transport = requireBounds("test_transport_block")
            val actions = requireBounds("ui9_reach_actions")
            val footer = requireBounds("test_footer_block")
            val strip = requireBounds("test_signal_strip")
            assertEquals("No mandatory scroll at ${current.width}x${current.height}",
                0, scrollState.maxValue)
            assertEquals("Artwork must be square", artwork.width, artwork.height, 0.5f)
            assertTrue("Artwork centered", kotlin.math.abs(artwork.center.x - current.width / 2f) <= 1.5f)
            assertTrue("Artwork inside safe width", artwork.left >= 0f && artwork.right <= current.width + 0.5f)
            assertTrue("Footer fits safe height", strip.bottom <= current.height + 0.5f && footer.bottom <= current.height + 0.5f)
            assertTrue("Header at top margin", header.top >= 0f && header.bottom <= current.height)
            assertTrue("Header retains 48dp target", header.height >= 48f - 0.5f)

            val gapHeaderArt = artwork.top - header.bottom
            val gapArtMeta = metadata.top - artwork.bottom
            val gapMetaSeeker = seekerBlock.top - metadata.bottom
            val gapSeekerTransport = transport.top - seekerBlock.bottom
            val gapTransportActions = actions.top - transport.bottom
            val gapActionsFooter = footer.top - actions.bottom
            val usual = listOf(8f, 12f, 8f, 4f, 8f, 8f)
            val compact = listOf(6f, 8f, 6f, 4f, 4f, 4f)
            val observed = listOf(gapHeaderArt, gapArtMeta, gapMetaSeeker,
                gapSeekerTransport, gapTransportActions, gapActionsFooter)
            val matchesNormal = observed.zip(usual).all { (a, b) -> kotlin.math.abs(a - b) <= 1f }
            val matchesCompact = observed.zip(compact).all { (a, b) -> kotlin.math.abs(a - b) <= 1f }
            assertTrue("Gaps must match one canonical profile at $current: $observed",
                matchesNormal || matchesCompact)
            val expectedTopMargin = if (matchesCompact) 6f else 8f
            val expectedBottomMargin = expectedTopMargin
            assertEquals("Top margin", expectedTopMargin, header.top, 1f)
            assertEquals("Bottom margin", expectedBottomMargin,
                current.height - footer.bottom, 1f)

            assertEquals("Title→artist gap", 4f, artist.top - title.bottom, 1f)
            assertEquals("Times→transport gap", 4f, transport.top - times.bottom, 1f)
            assertTrue("Artwork→metadata gap uses real slot: $gapArtMeta",
                (gapArtMeta < 10f) == matchesCompact)
            assertEquals("No invisible metadata reserve", metadata.bottom, artist.bottom, 0.5f)

            val playBounds = requireBounds("now_playing_play_pause")
            assertTrue("Play/pause >=48dp", playBounds.width >= 48f - 0.5f && playBounds.height >= 48f - 0.5f)
            assertEquals("Play/pause centered", current.width / 2f, playBounds.center.x, 1.5f)
            val favorite = requireBounds("now_playing_favorite_button")
            assertTrue("Favorite >=48dp", favorite.width >= 48f && favorite.height >= 48f)
            listOf("now_playing_queue_button", "sleep_timer_button", "equalizer_button",
                "now_playing_more_button", "now_playing_reach_close").forEach { tag ->
                val action = requireBounds(tag)
                assertTrue("$tag >=48dp", action.width >= 48f && action.height >= 48f)
            }
            assertTrue("Header close target", requireBounds("now_playing_close_button").width >= 48f)
        }
    }

    @Test fun titleNoticeNextAndStatusAreMeasuredAndArtworkAbsorbsChanges() {
        var state by mutableStateOf(NowPlayingVisualState())
        val scrollState = ScrollState(0)
        compose.setContent {
            Host(393.dp, 740.dp, 1f, state, scrollState)
        }
        compose.waitForIdle()
        val shortArtwork = bounds("now_playing_artwork_frame").height
        val shortMetadata = bounds("now_playing_metadata_block").height
        val shortFooter = bounds("test_footer_block").height
        val footerBottom = bounds("test_footer_block").bottom
        val seekerTop = bounds("test_seeker_block").top
        val transportTop = bounds("test_transport_block").top
        val actionsTop = bounds("ui9_reach_actions").top
        assertEquals(0, scrollState.maxValue)

        compose.runOnIdle { state = state.copy(title = "Life's What You Make\nIt") }
        compose.waitForIdle()
        val longMetadata = bounds("now_playing_metadata_block").height
        val longArtwork = bounds("now_playing_artwork_frame").height
        assertTrue("Long title grows metadata", longMetadata > shortMetadata + 8f)
        assertTrue("Artwork absorbs title growth", longArtwork < shortArtwork - 8f)
        assertEquals("Seeker stays anchored", seekerTop, bounds("test_seeker_block").top, 1f)
        assertEquals("Transport stays anchored", transportTop, bounds("test_transport_block").top, 1f)
        assertEquals("Actions stay anchored", actionsTop, bounds("ui9_reach_actions").top, 1f)
        assertEquals(0, scrollState.maxValue)

        compose.runOnIdle { state = state.copy(showNotice = true) }
        compose.waitForIdle()
        compose.onNodeWithTag("now_playing_indexed_people_notice").assertIsDisplayed()
        assertTrue("Notice grows metadata", bounds("now_playing_metadata_block").height > longMetadata + 10f)
        assertEquals("Seeker remains anchored with notice",
            seekerTop, bounds("test_seeker_block").top, 1f)
        assertEquals(0, scrollState.maxValue)

        val artworkBeforeFooterChange = bounds("now_playing_artwork_frame").height
        compose.runOnIdle { state = state.copy(hasNext = false, hasStatus = true) }
        compose.waitForIdle()
        val nextGoneFooter = bounds("test_footer_block").height
        assertTrue("Next absence reduces measured footer", nextGoneFooter < shortFooter)
        compose.onNodeWithTag("test_status_notice").assertIsDisplayed()
        assertEquals("Artwork absorbs footer height delta",
            artworkBeforeFooterChange + (shortFooter - nextGoneFooter),
            bounds("now_playing_artwork_frame").height, 2f)
        assertEquals("Footer bottom remains anchored",
            footerBottom, bounds("test_footer_block").bottom, 1f)
        assertTrue("Footer remains inside safe height",
            bounds("test_footer_block").bottom <= 740f + 0.5f)
        assertEquals(0, scrollState.maxValue)

        val beforeTick = listOf("now_playing_artwork_frame", "now_playing_metadata_block",
            "test_seeker_block", "test_transport_block", "ui9_reach_actions", "test_footer_block")
            .map(::bounds)
        compose.runOnIdle { state = state.copy(position = 91f) }
        compose.waitForIdle()
        assertEquals("Progress ticks must not move layout", beforeTick,
            listOf("now_playing_artwork_frame", "now_playing_metadata_block",
                "test_seeker_block", "test_transport_block", "ui9_reach_actions", "test_footer_block")
                .map(::bounds))
    }

    @Test fun exceptionalLargeFontAndLandscapeUseAccessibleScrollFallback() {
        var scenario by mutableStateOf(NowPlayingScenario(393, 740, fontScale = 2f))
        val scrollState = ScrollState(0)
        compose.setContent {
            Host(scenario.width.dp, scenario.height.dp, scenario.fontScale,
                scenario.state, scrollState)
        }
        compose.waitForIdle()
        assertTrue("Large accessibility font enables scroll fallback", scrollState.maxValue > 0)
        compose.onNodeWithTag("test_header").assertIsDisplayed()
        val headerBeforeScroll = bounds("test_header")
        compose.onNodeWithTag("now_playing_artwork_frame").assertExists()
        compose.onNodeWithTag("now_playing_play_pause").assertExists()
        val play = bounds("now_playing_play_pause")
        assertTrue("Controls remain >=48dp at 200%", play.width >= 48f && play.height >= 48f)
        val favorite = bounds("now_playing_favorite_button")
        assertTrue("Favorite remains >=48dp at 200%", favorite.width >= 48f && favorite.height >= 48f)
        compose.onNodeWithTag("test_footer_block").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("test_header").assertIsDisplayed()
        assertEquals("Pinned header stays at same bounds after body scroll",
            headerBeforeScroll, bounds("test_header"))

        compose.runOnIdle {
            scenario = NowPlayingScenario(740, 360, fontScale = 1f)
            kotlinx.coroutines.runBlocking { scrollState.scrollTo(0) }
        }
        compose.waitForIdle()
        assertTrue("Short landscape enables scroll fallback", scrollState.maxValue > 0)
        compose.onNodeWithTag("test_header").assertIsDisplayed()
        val landscapeHeader = bounds("test_header")
        val art = bounds("now_playing_artwork_frame")
        assertTrue("Landscape artwork remains square", art.width > 0f && kotlin.math.abs(art.width - art.height) <= 0.5f)
        compose.onNodeWithTag("now_playing_play_pause").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("test_signal_strip").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("test_header").assertIsDisplayed()
        assertEquals("Landscape close/control header remains pinned",
            landscapeHeader, bounds("test_header"))
    }

    @Test fun productiveLayoutHasSingleInteractiveNodesAndDispatchesOnce() {
        favoriteClicks = 0; playClicks = 0; queueClicks = 0; signalClicks = 0; routeClicks = 0
        compose.setContent {
            Host(393.dp, 740.dp, 1f, NowPlayingVisualState(), ScrollState(0))
        }
        compose.waitForIdle()
        listOf("now_playing_play_pause", "now_playing_favorite_button", "now_playing_queue_button",
            "signal_truth_button", "audio_route_button").forEach { tag ->
            assertEquals("Exactly one interactive node for $tag", 1,
                compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size)
        }
        compose.onNodeWithTag("now_playing_play_pause").performClick()
        compose.onNodeWithTag("now_playing_favorite_button").performClick()
        compose.onNodeWithTag("now_playing_queue_button").performClick()
        compose.onNodeWithTag("signal_truth_button").performClick()
        compose.onNodeWithTag("audio_route_button").performClick()
        compose.runOnIdle {
            assertEquals(1, playClicks)
            assertEquals(1, favoriteClicks)
            assertEquals(1, queueClicks)
            assertEquals(1, signalClicks)
            assertEquals(1, routeClicks)
        }
    }
    @Test fun fractionalDensityUsesPixelAccurateBudgetWithoutTinyOverflow() {
        val scrollState = ScrollState(0)
        compose.setContent {
            Host(393.dp, 740.dp, 1f, NowPlayingVisualState(), scrollState, density = 2.625f)
        }
        compose.waitForIdle()
        assertEquals("Fractional density must not leave a rounding scroll range",
            0, scrollState.maxValue)
        val art = bounds("now_playing_artwork_frame")
        assertTrue("Artwork remains square at fractional density",
            art.width > 0f && kotlin.math.abs(art.width - art.height) <= 1f)
        val footer = bounds("test_footer_block")
        assertTrue("Footer stays inside fractional-density viewport",
            footer.bottom <= 740f * 2.625f + 1f)
    }

    @Test fun ambientBackgroundBehindLayoutDoesNotMoveControlsOrStealActions() {
        favoriteClicks = 0; playClicks = 0; queueClicks = 0
        val scrollState = ScrollState(0)
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                Host(393.dp, 740.dp, 1f, NowPlayingVisualState(), scrollState,
                    ambientBackground = true)
            }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("aero_dynamic_mesh_background", useUnmergedTree = true)
                .assertExists()
            val layoutTags = listOf(
                "test_header", "now_playing_artwork_frame", "now_playing_metadata_block",
                "test_seeker_block", "test_transport_block", "ui9_reach_actions",
                "test_footer_block",
            )
            val before = layoutTags.map(::bounds)
            assertEquals(0, scrollState.maxValue)
            compose.mainClock.advanceTimeBy(1_000)
            assertEquals("Ambient frames must not change layout bounds", before,
                layoutTags.map(::bounds))
            compose.onNodeWithTag("now_playing_play_pause")
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithTag("now_playing_favorite_button")
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithTag("now_playing_queue_button")
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle {
                assertEquals(1, playClicks)
                assertEquals(1, favoriteClicks)
                assertEquals(1, queueClicks)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

}
