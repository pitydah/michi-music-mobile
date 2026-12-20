package org.michimusic.mobile.ui.components

import android.media.AudioDeviceInfo
import androidx.annotation.OptIn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.mobile.ui.theme.MichiTheme
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.UsbDacManager
import org.michimusic.player.Wave2Tier2UiControls
import org.michimusic.player.wave2.Wave2NativeGaplessTrimmer
import org.michimusic.player.wave2.Wave2PublicBluetoothProfileQuery

/**
 * MW-T13 R1.3 Tramo C API 31 runtime verification (non-mocked production owners):
 * - FMT10: Wave2NativeGaplessTrimmer exact delay/padding trim and flush reset.
 * - DIAG05/UI08: Tier2 controls stay fail-closed without independent MW2V provision.
 * - DIAG07: Public Bluetooth query safely returns null without hidden APIs/crashes.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class TramoCIntegrationVerificationTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun fmt10NativeGaplessTrimmerTrimsExactFramesAndResetsOnFlush() {
        val trimmer = Wave2NativeGaplessTrimmer()
        val format = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)
        trimmer.setTrimFrameCount(/* trimStartFrames= */ 2, /* trimEndFrames= */ 3)
        trimmer.configure(format)
        trimmer.flush()

        // 10 stereo PCM16 frames = 40 bytes; expect frames [2..6] (5 frames = 20 bytes).
        val input = ByteBuffer.allocateDirect(40).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 10) {
            input.putShort((100 + i).toShort())
            input.putShort((200 + i).toShort())
        }
        input.flip()
        trimmer.queueInput(input)
        trimmer.queueEndOfStream()

        val out = trimmer.output
        assertEquals(20, out.remaining())
        out.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(102.toShort(), out.short)
        assertEquals(202.toShort(), out.short)
        // Consume remainder through frame 6.
        for (i in 3..6) {
            assertEquals((100 + i).toShort(), out.short)
            assertEquals((200 + i).toShort(), out.short)
        }
        assertEquals(0, out.remaining())

        // Flush must clear state cleanly for subsequent streams.
        trimmer.flush()
        assertEquals(0, trimmer.output.remaining())
    }

    @Test
    fun ui08AndDiag05StayFailClosedWithoutIndependentMw2vProvision() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val snapshot = runBlocking { Wave2Tier2UiControls.snapshot() }
        assertNotEquals(
            "Tier2 must never self-report HAL_CONFIRMED without MW2V provision",
            Wave2Tier2UiControls.Status.HAL_CONFIRMED,
            snapshot.status,
        )
        assertTrue(
            "Unexpected Tier2 status: ${snapshot.status}",
            snapshot.status == Wave2Tier2UiControls.Status.UNAVAILABLE ||
                snapshot.status == Wave2Tier2UiControls.Status.IDLE,
        )
        val manager = UsbDacManager(ctx)
        rule.setContent {
            MichiTheme {
                UsbDacMixerControls(
                    manager = manager,
                    routeStatus = AudioRouteStatus.Unknown("test_no_route"),
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun diag07PublicBluetoothQueryFailsClosedWithoutCrashOrHiddenApis() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val query = Wave2PublicBluetoothProfileQuery(ctx)
        assertNull(query.inspect(routeId = 0, routeType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) { true })
        assertNull(query.inspect(routeId = 999, routeType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) { true })
        assertNull(query.inspect(routeId = 999, routeType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) { false })
    }
}
