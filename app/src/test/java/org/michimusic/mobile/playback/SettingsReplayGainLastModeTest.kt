package org.michimusic.mobile.playback

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.michimusic.player.ReplayGainMode

class SettingsReplayGainLastModeTest {

    private class FakePort(initial: SettingsReplayGainSnapshot) : SettingsReplayGainTransactionPort {
        var state = initial
        var failPersist = false
        var configureResult: Boolean? = true
        override suspend fun read(): SettingsReplayGainSnapshot = state
        override suspend fun persist(edit: SettingsReplayGainEdit): Boolean {
            if (failPersist) return false
            state = edit.applyTo(state)
            return true
        }
        override suspend fun configure(value: SettingsReplayGainSnapshot): Boolean? = configureResult
    }

    @Test
    fun albumOffOnPreservesAlbumModeAndPreamps() = runTest {
        val port = FakePort(SettingsReplayGainSnapshot(ReplayGainMode.ALBUM, -2.5f, 1.0f))
        val tx = SettingsReplayGainTransaction(port)

        val off = tx.save(SettingsReplayGainEdit.Mode(ReplayGainMode.OFF))
        assertEquals(SettingsReplayGainSaveStatus.CONFIGURED, off.status)
        assertEquals(ReplayGainMode.OFF, port.state.mode)
        assertEquals(ReplayGainMode.ALBUM, port.state.lastEnabledMode)
        assertEquals(-2.5f, port.state.withTagsDb, 0.001f)
        assertEquals(1.0f, port.state.withoutTagsDb, 0.001f)

        val restoreMode = port.state.lastEnabledMode
        val backOn = tx.save(SettingsReplayGainEdit.Mode(restoreMode))
        assertEquals(SettingsReplayGainSaveStatus.CONFIGURED, backOn.status)
        assertEquals(ReplayGainMode.ALBUM, port.state.mode)
        assertEquals(ReplayGainMode.ALBUM, port.state.lastEnabledMode)
    }

    @Test
    fun trackOffOnPreservesTrackModeAndFailedPersistDoesNotMutate() = runTest {
        val port = FakePort(SettingsReplayGainSnapshot(ReplayGainMode.TRACK, 0f, 0f))
        val tx = SettingsReplayGainTransaction(port)

        tx.save(SettingsReplayGainEdit.Mode(ReplayGainMode.OFF))
        assertEquals(ReplayGainMode.TRACK, port.state.lastEnabledMode)

        port.failPersist = true
        val failed = tx.save(SettingsReplayGainEdit.Mode(ReplayGainMode.ALBUM))
        assertEquals(SettingsReplayGainSaveStatus.REJECTED, failed.status)
        assertEquals(ReplayGainMode.OFF, port.state.mode)
        assertEquals(ReplayGainMode.TRACK, port.state.lastEnabledMode)
    }
}
