package org.michimusic.mobile.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.mobile.playback.ActivePlaybackPresentation
import org.michimusic.mobile.playback.EndpointType
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.playback.UI9OperationalGlyph
import org.michimusic.mobile.playback.UI9OperationalKind
import org.michimusic.mobile.playback.UI9OperationalState
import org.michimusic.mobile.playback.UI9TransportAction
import org.michimusic.mobile.ui.motion.AeroArtworkPaletteLoader
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.AeroAppearanceProfile
import org.michimusic.mobile.ui.theme.VisualPreferences

/**
 * MPX-01 R2 emulator visual matrix for the candidate build. Captures real
 * Compose pixels for the declared Aero Signature / Aero Pulse profiles, states
 * and preferences. The remote-destination fixture is explicitly simulated; this
 * matrix is emulator evidence and never substitutes the owner's physical QA.
 */
@RunWith(AndroidJUnit4::class)
class MpxVisualMatrixCaptureTest {
    @get:Rule val rule = createComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val outRoot by lazy { File(context.getExternalFilesDir(null), "mpx-r3-visual").apply { mkdirs() } }
    private val manifest by lazy {
        File(outRoot, "manifest.tsv").also { file ->
            if (!file.exists()) file.writeText(
                "scenario\tparentWidthDp\tfontScale\tdensity\tsurfaceWdp\tsurfaceHdp\tbarWpx\tbarHpx\tclickables\tminTargetPx\tdistinctColors\tnotes\n",
            )
        }
    }
    private val baseDensity by lazy { context.resources.displayMetrics.density }
    private val artworkSamples = java.util.concurrent.atomic.AtomicInteger(0)
    private lateinit var coverUri: String
    private lateinit var darkCoverUri: String
    private lateinit var lightCoverUri: String
    private var semanticAutofillWasEnabled = true
    private var contentCaptureWasEnabled = true

    @Before
    fun pausePlatformSemanticsBridges() {
        // Compose 1.8.1's semantic autofill/content-capture bridges can retain and
        // traverse the semantics tree from platform threads while a test advances
        // frames. These fixtures assert Compose pixels and semantics directly, so
        // pause those bridges to keep the matrix deterministic, then restore them.
        semanticAutofillWasEnabled = ComposePlatformSemanticsHooks.setSemanticAutofill(false)
        contentCaptureWasEnabled = ComposePlatformSemanticsHooks.setContentCapture(false)
    }

    @After
    fun tearDown() {
        AeroArtworkPaletteLoader.resolveVisibleBitmapSampleProbe = null
        ComposePlatformSemanticsHooks.setSemanticAutofill(semanticAutofillWasEnabled)
        ComposePlatformSemanticsHooks.setContentCapture(contentCaptureWasEnabled)
    }

    private fun writeCover(name: String, rgb: (Int) -> Int): String {
        val file = File(context.cacheDir, name)
        if (!file.exists()) {
            val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint()
            for (y in 0 until 96) {
                paint.color = rgb(y)
                canvas.drawRect(0f, y.toFloat(), 96f, (y + 1).toFloat(), paint)
            }
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return Uri.fromFile(file).toString()
    }

    private fun prepareArtwork() {
        coverUri = writeCover("mpx-r2-cover.png") { y -> Color.rgb(0x55 + y / 4, 0x18 + y / 8, 0x3A + y / 5) }
        darkCoverUri = writeCover("mpx-r2-cover-dark.png") { y -> Color.rgb(0x03 + y / 30, 0x05 + y / 24, 0x0C + y / 16) }
        lightCoverUri = writeCover("mpx-r2-cover-light.png") { y -> Color.rgb(0xE8 - y / 18, 0xB8 + y / 12, 0xD2 - y / 20) }
        AeroArtworkPaletteLoader.resolveVisibleBitmapSampleProbe = { artworkSamples.incrementAndGet() }
    }

    private val trackA = Track(
        id = "mpx-visual-a", title = "Aero Signature", artist = "Michi Artist",
        album = "Michi Visual Album", duration = 200_000L,
    )

    private fun presentation(
        track: Track = trackA,
        duration: Long = 200_000L,
        position: Long = 86_000L,
        playing: Boolean = true,
        endpoint: PlaybackEndpoint = PlaybackEndpoint.LocalPhone,
        remote: Boolean = false,
        loading: Boolean = false,
        operational: UI9OperationalState = UI9OperationalState(),
    ) = ActivePlaybackPresentation(
        currentTrack = track, isPlaying = playing, position = position, duration = duration,
        queue = listOf(track), queueIndex = 0, repeatMode = 0, shuffleMode = 0,
        endpoint = endpoint, isRemoteActive = remote, isStreamReceiver = false,
        endpointDescription = endpoint.name, transportLoading = loading,
        occurrenceId = "entry-a",
        operationalState = operational,
    )

    private data class Fixture(
        val parentWidthDp: Int = 360,
        val fontScale: Float = 1f,
        val preferences: VisualPreferences = VisualPreferences(reducedMotion = true),
        val presentation: ActivePlaybackPresentation = ActivePlaybackPresentation(
            currentTrack = null, isPlaying = false, position = 0, duration = 0,
            queue = emptyList(), queueIndex = -1, repeatMode = 0, shuffleMode = 0,
            endpoint = PlaybackEndpoint.LocalPhone, isRemoteActive = false,
            isStreamReceiver = false, endpointDescription = "Este teléfono",
        ),
        val rtl: Boolean = false,
    )

    private fun mount(initial: Fixture, onReady: (FixtureState) -> Unit) {
        lateinit var state: FixtureState
        rule.setContent {
            val fixtureState = remember { FixtureState(initial) }
            state = fixtureState
            val fixture = fixtureState.value
            MichiTheme(visualPreferences = fixture.preferences) {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity, fixture.fontScale),
                    LocalLayoutDirection provides if (fixture.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(SurfaceObsidian).testTag("mpx_visual_root"),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Box(
                            modifier = Modifier.width(fixture.parentWidthDp.dp).testTag("mpx_visual_host"),
                        ) {
                            MiniPlayerContent(presentation = fixture.presentation, onClick = {})
                        }
                    }
                }
            }
        }
        onReady(state)
    }

    private class FixtureState(initial: Fixture) {
        var value by mutableStateOf(initial)
    }

    private fun waitForArtwork(minimum: Int = 1) {
        val deadline = System.currentTimeMillis() + 15_000L
        while (artworkSamples.get() < minimum && System.currentTimeMillis() < deadline) {
            rule.waitForIdle()
            Thread.sleep(20L)
        }
        rule.waitForIdle()
    }

    private fun capture(
        scenario: String,
        fixture: Fixture,
        notes: String = "",
        assertNormalHeight: Boolean = true,
    ): Bitmap {
        rule.waitForIdle()
        val host = rule.onNodeWithTag("mini_player_occupancy", useUnmergedTree = true)
            .fetchSemanticsNode()
        val root = rule.onNodeWithTag("mpx_visual_host", useUnmergedTree = true).fetchSemanticsNode()
        val barNode = rule.onNodeWithTag("mini_player_bar", useUnmergedTree = true).fetchSemanticsNode()
        val density = baseDensity
        val scale = fixture.fontScale
        val targetPx = ceil(48.0 * density).toFloat()
        val clickables = rule.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("only open/play-pause/next are clickable in $scenario", 3, clickables.size)
        for (node in clickables) {
            assertTrue("$scenario target ${node.boundsInRoot} must reach $targetPx px",
                node.boundsInRoot.width >= targetPx - 0.5f && node.boundsInRoot.height >= targetPx - 0.5f)
        }
        val expectedSurfaceDp = when (fixture.parentWidthDp) {
            360 -> 328f
            312 -> 280f
            272 -> 240f
            else -> null
        }
        val barWdp = barNode.boundsInRoot.width / density
        val barHdp = barNode.boundsInRoot.height / density
        if (expectedSurfaceDp != null) {
            assertEquals("$scenario surface width", expectedSurfaceDp, barWdp, 1.5f)
        }
        if (assertNormalHeight && fixture.fontScale <= 1.01f) {
            assertEquals("$scenario surface height", 66f, barHdp, 2f)
            assertEquals("$scenario occupancy height", 74f, host.boundsInRoot.height / density, 2f)
        }
        if (fixture.fontScale >= 1.99f) {
            assertTrue("$scenario accessible height adaptive: $barHdp", barHdp > 66f)
        }
        // Opening/metadata context is never clipped outside the measured surface.
        for (tag in listOf("mini_player_title", "mini_player_artist", "mini_player_endpoint")) {
            val text = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val b = text.boundsInRoot
            val bar = barNode.boundsInRoot
            assertTrue("$scenario $tag outside surface: $b vs $bar",
                b.top >= bar.top - 0.5f && b.bottom <= bar.bottom + 0.5f)
        }
        val pulse = rule.onNodeWithTag("mini_player_pulse", useUnmergedTree = true).fetchSemanticsNode()
        val pulseBounds = pulse.boundsInRoot
        assertEquals("$scenario band bottom", barNode.boundsInRoot.bottom, pulseBounds.bottom, 1.5f)
        assertEquals("$scenario band height", 8f * density, pulseBounds.height, 1.5f)

        val bitmap = rule.onNodeWithTag("mini_player_occupancy", useUnmergedTree = true)
            .captureToImage().asAndroidBitmap()
        FileOutputStream(File(outRoot, "$scenario.png")).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val colors = distinctColors(bitmap)
        assertTrue("$scenario must render real pixels", bitmap.width > 0 && bitmap.height > 0 && colors >= 2)
        manifest.appendText(
            "$scenario\t${fixture.parentWidthDp}\t${fixture.fontScale}\t$density\t" +
                "${"%.2f".format(barWdp)}\t${"%.2f".format(barHdp)}\t" +
                "${barNode.boundsInRoot.width.toInt()}\t${barNode.boundsInRoot.height.toInt()}\t" +
                "${clickables.size}\t${targetPx.toInt()}\t$colors\t$notes\n",
        )
        return bitmap
    }

    private fun distinctColors(bitmap: Bitmap): Int {
        val colors = HashSet<Int>()
        val stepX = (bitmap.width / 24).coerceAtLeast(1)
        val stepY = (bitmap.height / 12).coerceAtLeast(1)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                colors.add(bitmap.getPixel(x, y))
                x += stepX
            }
            y += stepY
        }
        return colors.size
    }

    @Test
    fun captureProfilesStatesTransitionsAndSimulatedRemote() {
        prepareArtwork()
        val a = trackA.copy(coverId = coverUri)
        val b = a.copy(id = "mpx-visual-b", title = "Misma portada, siguiente pista")
        val remoteEndpoint = PlaybackEndpoint(
            id = "sim-remote", name = "Sala remota (simulado)", type = EndpointType.SERVER, isConnected = true,
        )
        mount(Fixture(presentation = presentation(a))) { state ->
            waitForArtwork()
            capture("normal_w328_playing", state.value, "43% local, artwork real")
            val afterNormal = artworkSamples.get()
            state.value = state.value.copy(
                presentation = presentation(a.copy(id = "mpx-visual-dark", coverId = darkCoverUri)),
            )
            waitForArtwork(afterNormal + 1)
            capture("palette_dark_w328", state.value, "portada oscura real, paleta propuesta")
            val afterDark = artworkSamples.get()
            state.value = state.value.copy(
                presentation = presentation(a.copy(id = "mpx-visual-light", coverId = lightCoverUri)),
            )
            waitForArtwork(afterDark + 1)
            capture("palette_light_w328", state.value, "portada clara real, contraste ajustado")
            state.value = state.value.copy(presentation = presentation(a))
            waitForArtwork()
            state.value = state.value.copy(parentWidthDp = 312)
            capture("compact_w280", state.value, "43% local")
            state.value = state.value.copy(parentWidthDp = 272)
            capture("narrow_w240", state.value, "43% local, sin portada")
            state.value = state.value.copy(
                parentWidthDp = 360,
                presentation = presentation(a, duration = 0L, position = 0L),
            )
            capture("unknown_duration_w328", state.value, "duración desconocida")
            rule.onNodeWithTag("mini_player_pulse", useUnmergedTree = true)
                .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
            state.value = state.value.copy(
                presentation = presentation(
                    a, loading = true,
                    operational = UI9OperationalState(
                        UI9OperationalKind.BUFFERING, UI9OperationalGlyph.CLOCK,
                    ),
                ),
            )
            capture("buffering_w328", state.value, "buffering con glifo reloj")
            state.value = state.value.copy(
                presentation = presentation(
                    a, position = 86_000L, duration = 200_000L,
                    operational = UI9OperationalState(
                        UI9OperationalKind.COMMAND_UNKNOWN, UI9OperationalGlyph.ALERT,
                        UI9TransportAction.NEXT, "fixture-unknown-next",
                    ),
                ),
            )
            capture("unconfirmed_next_w328", state.value, "resultado no confirmado")
            rule.onNodeWithTag("mini_player_transport_notice", useUnmergedTree = true).assertExists()
            state.value = state.value.copy(
                presentation = presentation(
                    a, position = 0L, duration = 100_000L, playing = false,
                ),
            )
            capture("paused_w328", state.value, "pausado 0%")
            rule.onNodeWithTag("mini_player_pulse", useUnmergedTree = true)
                .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0f, 0f..1f)))
            state.value = state.value.copy(
                presentation = presentation(a, position = 50_000L, duration = 100_000L),
            )
            capture("progress_50_w328", state.value, "50%")
            state.value = state.value.copy(
                presentation = presentation(a, position = 100_000L, duration = 100_000L),
            )
            capture("progress_100_w328", state.value, "100%")
            state.value = state.value.copy(
                presentation = presentation(
                    a, position = 43_000L, duration = 100_000L,
                    operational = UI9OperationalState(
                        UI9OperationalKind.COMMAND_REJECTED, UI9OperationalGlyph.ALERT,
                        UI9TransportAction.NEXT, "fixture-rejected-next",
                    ),
                ),
            )
            capture("rejected_next_w328", state.value, "resultado rechazado")
            state.value = state.value.copy(
                presentation = presentation(b, position = 0L, duration = 200_000L),
            )
            capture("same_album_transition_w328", state.value, "misma portada principal; título nuevo")
            rule.onNodeWithText("Misma portada, siguiente pista", useUnmergedTree = true).assertExists()
            state.value = state.value.copy(
                presentation = presentation(
                    b, endpoint = remoteEndpoint, remote = true, position = 86_000L, duration = 200_000L,
                ),
            )
            capture("remote_simulated_w328", state.value, "destino remoto simulado por fixture")
            rule.onNodeWithText("Sala remota (simulado)", useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun captureFontScaleHighContrastAndAbsentArtwork() {
        prepareArtwork()
        val a = trackA.copy(coverId = coverUri)
        mount(Fixture(presentation = presentation(a))) { state ->
            waitForArtwork()
            state.value = state.value.copy(fontScale = 2f)
            capture("fontscale2_w328", state.value, "fontScale 2.0 accesible")
            state.value = state.value.copy(
                fontScale = 1f,
                preferences = VisualPreferences(reducedMotion = true, highContrast = true),
            )
            capture("high_contrast_w328", state.value, "alto contraste, sin tinte ni grain")
            state.value = state.value.copy(
                preferences = VisualPreferences(
                    reducedMotion = true, appearanceProfile = AeroAppearanceProfile.DISCRETO,
                ),
            )
            capture("discreto_w328", state.value, "perfil Discreto")
            state.value = state.value.copy(
                preferences = VisualPreferences(
                    reducedMotion = true, appearanceProfile = AeroAppearanceProfile.CRISTALINO,
                ),
            )
            capture("cristalino_w328", state.value, "perfil Cristalino sin blur MPX")
            state.value = state.value.copy(
                preferences = VisualPreferences(reducedMotion = true, microtexturesEnabled = false),
            )
            capture("microtextures_off_w328", state.value, "textura desactivada")
            state.value = state.value.copy(
                preferences = VisualPreferences(reducedMotion = true),
                presentation = presentation(a.copy(coverId = "", filepath = "")),
            )
            capture("artwork_absent_w328", state.value, "portada ausente, paleta neutra")
            rule.onNodeWithTag("album_artwork_unavailable", useUnmergedTree = true).assertExists()
            state.value = state.value.copy(
                presentation = presentation(a, position = 0L, duration = 200_000L),
                rtl = true,
            )
            capture("rtl_zero_w328", state.value, "RTL, progreso 0%")
            rule.onNodeWithTag("mini_player_pulse", useUnmergedTree = true)
                .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0f, 0f..1f)))
        }
    }

    @Test
    fun pulseRendererPixelsMatchMarkerGeometryAcrossFractionsRtlStaleAndUnknown() {
        val a = trackA
        val basePres = presentation(a, position = 43_000L, duration = 100_000L)
        val key = miniPlayerStableModel(basePres).identityKey
        val sample = androidx.compose.runtime.mutableStateOf(mpxTemporalSample(key, 43_000L, 100_000L))
        var rtl by androidx.compose.runtime.mutableStateOf(false)
        var presentation by androidx.compose.runtime.mutableStateOf(basePres)
        rule.setContent {
            MichiTheme(visualPreferences = VisualPreferences(reducedMotion = true)) {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity, 1f),
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(SurfaceObsidian)
                            .testTag("mpx_pulse_audit_root"),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Box(Modifier.width(360.dp)) {
                            MiniPlayerContent(
                                presentation = presentation,
                                onClick = {},
                                temporalSample = sample,
                            )
                        }
                    }
                }
            }
        }
        rule.waitForIdle()

        fun bitmapBar(): Bitmap = rule.onNodeWithTag("mini_player_bar", useUnmergedTree = true)
            .captureToImage().asAndroidBitmap()

        fun markerCenterDp(): Float? = run {
            val bmp = bitmapBar()
            val d = baseDensity
            val y = (bmp.height - 7f * d).toInt().coerceIn(0, bmp.height - 1)
            var minX = Int.MAX_VALUE
            var maxX = -1
            for (x in 0 until bmp.width) {
                val c = bmp.getPixel(x, y)
                val lum = (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
                if (lum > 0.90f && Color.alpha(c) > 200) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                }
            }
            if (maxX < 0) null else ((minX + maxX) / 2f) / d
        }

        // 43% LTR -> marker center 143.595 dp; also reaches the lower band edge.
        val expected43 = mpxPulseGeometry(328f, 66f, 12f, 1f, 0.43f, rtl = false)
        val center43 = markerCenterDp()
        assertTrue("43% marker missing", center43 != null)
        assertEquals(expected43.markerLeftPx!! + 1.25f, center43!!, 1.5f)
        val bmp43 = bitmapBar()
        val bottomRow = bmp43.height - 3
        val markerX = (center43 * baseDensity).toInt().coerceIn(0, bmp43.width - 1)
        val bottomPixel = bmp43.getPixel(markerX, bottomRow)
        assertTrue("marker must remain visible at the bottom edge", Color.alpha(bottomPixel) > 200)

        // 0% and 100% keep the full marker inside the rail safety inset.
        sample.value = mpxTemporalSample(key, 0L, 100_000L)
        rule.waitForIdle()
        val expected0 = mpxPulseGeometry(328f, 66f, 12f, 1f, 0f, rtl = false)
        assertEquals(expected0.markerLeftPx!! + 1.25f, markerCenterDp()!!, 1.5f)
        sample.value = mpxTemporalSample(key, 100_000L, 100_000L)
        rule.waitForIdle()
        val expected100 = mpxPulseGeometry(328f, 66f, 12f, 1f, 1f, rtl = false)
        assertEquals(expected100.markerLeftPx!! + 1.25f, markerCenterDp()!!, 1.5f)

        // Unknown draws no marker at all (never a fake 0%).
        sample.value = mpxTemporalSample(key, 0L, 0L)
        rule.waitForIdle()
        assertEquals(null, markerCenterDp())
        rule.onNodeWithTag("mini_player_pulse", useUnmergedTree = true)
            .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))

        // Stale keeps the accredited position and reports stale semantics.
        sample.value = mpxTemporalSample(key, 50_000L, 100_000L, stale = true)
        rule.waitForIdle()
        val expected50 = mpxPulseGeometry(328f, 66f, 12f, 1f, 0.5f, rtl = false)
        assertEquals(expected50.markerLeftPx!! + 1.25f, markerCenterDp()!!, 1.5f)
        rule.onNodeWithTag("mini_player_pulse", useUnmergedTree = true)
            .assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription, "Última posición conocida"))

        // RTL mirrors the marker using the same temporal percentage.
        sample.value = mpxTemporalSample(key, 43_000L, 100_000L)
        rtl = true
        rule.waitForIdle()
        val expectedRtl = mpxPulseGeometry(328f, 66f, 12f, 1f, 0.43f, rtl = true)
        assertEquals(expectedRtl.markerLeftPx!! + 1.25f, markerCenterDp()!!, 1.5f)
    }

}

/**
 * Compose marks its semantic autofill/content-capture switches internal to the UI
 * library; they are only toggled here for deterministic emulator capture fixtures.
 */
private object ComposePlatformSemanticsHooks {
    fun setSemanticAutofill(enabled: Boolean): Boolean {
        val flags = Class.forName("androidx.compose.ui.ComposeUiFlags")
        val field = flags.getField("isSemanticAutofillEnabled")
        val previous = field.getBoolean(null)
        field.setBoolean(null, enabled)
        return previous
    }

    fun setContentCapture(enabled: Boolean): Boolean {
        val companion = Class.forName("androidx.compose.ui.contentcapture.ContentCaptureManager")
            .getField("Companion")
            .get(null)
        val getter = companion.javaClass.getMethod("isEnabled")
        val setter = companion.javaClass.getMethod("setEnabled", Boolean::class.javaPrimitiveType)
        val previous = getter.invoke(companion) as Boolean
        setter.invoke(companion, enabled)
        return previous
    }
}
