package org.michimusic.player

import android.view.KeyEvent
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class Wave2MediaSessionPlayGatePlayerTest {
    private val items = ui9SelectionItems(
        ui9SelectionEntries(listOf(Track(id = "legacy-a", title = "A", filepath = "content://ui9/a"))),
    )

    private class DeclaredPlayer(
        delegate: Player,
        override val boundGate: Wave2MediaSessionPlayGatePlayer,
    ) : ForwardingPlayer(delegate), Wave2SessionPlayerBinding

    private fun engine(): Player {
        val p = mockk<Player>(relaxed = true)
        var index = 0
        every { p.mediaItemCount } returns items.size
        every { p.currentMediaItemIndex } answers { index }
        every { p.currentMediaItem } answers { items.getOrNull(index) }
        every { p.getMediaItemAt(any()) } answers { items[firstArg<Int>()] }
        every { p.isCommandAvailable(any()) } returns true
        every { p.isPlaying } returns false
        every { p.playWhenReady } returns false
        every { p.setMediaItems(any<List<MediaItem>>(), any(), any()) } answers { index = secondArg() }
        return p
    }

    private data class Fixture(
        val gate: Wave2MediaSessionPlayGatePlayer,
        val session: MediaSession,
        val caller: MediaSession.ControllerInfo,
        val event: KeyEvent,
        val delegate: Player,
    )

    private fun fixture(
        onPerformSensitivePlay: (() -> Unit)? = null,
    ): Fixture {
        val delegate = engine()
        val gate = Wave2MediaSessionPlayGatePlayer(
            delegate = delegate,
            appPackageName = "org.michimusic.mobile",
            isUsbRecoveryRequired = { true },
            isLocalPhoneOwner = { true },
            hasPendingHandoff = { false },
            onAuthorizeSpeakerRecovery = { false },
            onPerformSensitivePlay = { onPerformSensitivePlay?.invoke() },
        )
        val session = mockk<MediaSession>(relaxed = true)
        val caller = mockk<MediaSession.ControllerInfo>(relaxed = true)
        every { session.player } returns DeclaredPlayer(gate, gate)
        every { session.isMediaNotificationController(caller) } returns false
        every { caller.isTrusted } returns true
        every { caller.packageName } returns "android"
        gate.sessionSupplier = { session }
        val event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)
        return Fixture(gate, session, caller, event, delegate)
    }

    @Test fun deniedLegacyAdmissionNeverStartsRecoveryOrDelegatesPlay() {
        val f = fixture(onPerformSensitivePlay = { error("recovery must not run") })
        f.gate.legacyPlayAdmission = { false }
        f.gate.legacyPlayCurrent = { true }

        assertTrue(f.gate.onLegacyMediaKey(f.session, f.caller, f.event))

        verify(exactly = 0) { f.delegate.play() }
    }

    @Test fun allowedLegacyAdmissionStartsExactlyOneRecoveryAndNoSecondPlay() {
        var recoveries = 0
        val f = fixture(onPerformSensitivePlay = { recoveries++ })
        f.gate.legacyPlayAdmission = { true }
        f.gate.legacyPlayCurrent = { true }

        assertTrue(f.gate.onLegacyMediaKey(f.session, f.caller, f.event))

        assertEquals(1, recoveries)
        verify(exactly = 0) { f.delegate.play() }
    }

    @Test fun legacyAdmissionIsBoundToTheRealUI9ExternalQueueAuthority() {
        var recoveries = 0
        val f = fixture(onPerformSensitivePlay = { recoveries++ })
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch)
        f.gate.legacyPlayAdmission = { authority.admitExplicitPlay(f.gate) }
        f.gate.legacyPlayCurrent = { authority.mayPlay(f.gate) }

        assertTrue(authority.mayPlay(f.gate))
        assertTrue(f.gate.onLegacyMediaKey(f.session, f.caller, f.event))
        assertEquals(1, recoveries)
        verify(exactly = 0) { f.delegate.play() }

        // A revoked generation cannot admit a later legacy Play.
        epoch.beginReplacement()
        assertTrue(f.gate.onLegacyMediaKey(f.session, f.caller, f.event))
        assertEquals(1, recoveries)
    }

    @Test fun duplicateLegacyPlayKeyConsumesWithoutASecondAdmission() {
        var admissions = 0
        val f = fixture()
        f.gate.legacyPlayAdmission = { admissions++; true }
        f.gate.legacyPlayCurrent = { true }

        assertTrue(f.gate.onLegacyMediaKey(f.session, f.caller, f.event))
        assertTrue(f.gate.onLegacyMediaKey(f.session, f.caller, f.event))

        assertEquals(1, admissions)
        verify(exactly = 0) { f.delegate.play() }
    }

    @Test fun admissionRevokedBeforeExecutionNeverStartsRecovery() {
        val f = fixture(onPerformSensitivePlay = { error("recovery must not run") })
        f.gate.legacyPlayAdmission = { true }
        f.gate.legacyPlayCurrent = { false }

        assertTrue(f.gate.onLegacyMediaKey(f.session, f.caller, f.event))

        verify(exactly = 0) { f.delegate.play() }
    }

    @Test fun composedSessionWithoutAuthorityBindingsFailsClosed() {
        var recoveries = 0
        val f = fixture(onPerformSensitivePlay = { recoveries++ })
        // No legacyPlayAdmission / legacyPlayCurrent: a composed MediaSession
        // must not fall back to an isolated gate policy that could start
        // sensitive recovery without UI9 musical authority.

        assertTrue(f.gate.onLegacyMediaKey(f.session, f.caller, f.event))

        assertEquals(0, recoveries)
        verify(exactly = 0) { f.delegate.play() }
    }

    @Test fun isolatedDirectGateKeepsItsExplicitTestPolicy() {
        var recoveries = 0
        val delegate = engine()
        val gate = Wave2MediaSessionPlayGatePlayer(
            delegate = delegate,
            appPackageName = "org.michimusic.mobile",
            isUsbRecoveryRequired = { true },
            isLocalPhoneOwner = { true },
            hasPendingHandoff = { false },
            onAuthorizeSpeakerRecovery = { false },
            onPerformSensitivePlay = { recoveries++ },
        )
        val session = mockk<MediaSession>(relaxed = true)
        val caller = mockk<MediaSession.ControllerInfo>(relaxed = true)
        every { session.player } returns gate
        every { session.isMediaNotificationController(caller) } returns false
        every { caller.isTrusted } returns true
        every { caller.packageName } returns "android"
        gate.sessionSupplier = { session }

        assertTrue(gate.onLegacyMediaKey(session, caller,
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)))
        assertEquals(1, recoveries)
    }

    @Test fun untrustedPlayKeyNeverReachesAdmission() {
        var admissions = 0
        val f = fixture()
        every { f.caller.isTrusted } returns false
        f.gate.legacyPlayAdmission = { admissions++; true }
        f.gate.legacyPlayCurrent = { true }

        assertTrue(f.gate.onLegacyMediaKey(f.session, f.caller, f.event))
        assertEquals(0, admissions)
    }
}
