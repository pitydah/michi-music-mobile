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

    @Test
    fun legacyAlbumWithoutLastEnabledKeyMigratesAtomicallyOnOffAndRestoresOn() = runTest {
        val port = FakePort(
            SettingsReplayGainSnapshot(
                mode = ReplayGainMode.ALBUM,
                withTagsDb = -3.0f,
                withoutTagsDb = 0.5f,
                lastEnabledMode = ReplayGainMode.ALBUM,
                storedLastEnabledMode = null,
            ),
        )
        val tx = SettingsReplayGainTransaction(port)

        val off = tx.save(SettingsReplayGainEdit.Mode(ReplayGainMode.OFF))
        assertEquals(SettingsReplayGainSaveStatus.CONFIGURED, off.status)
        assertEquals(ReplayGainMode.OFF, port.state.mode)
        assertEquals(ReplayGainMode.ALBUM, port.state.storedLastEnabledMode)
        assertEquals(ReplayGainMode.ALBUM, port.state.lastEnabledMode)

        val backOn = tx.save(SettingsReplayGainEdit.Mode(port.state.lastEnabledMode))
        assertEquals(SettingsReplayGainSaveStatus.CONFIGURED, backOn.status)
        assertEquals(ReplayGainMode.ALBUM, port.state.mode)
        assertEquals(ReplayGainMode.ALBUM, port.state.storedLastEnabledMode)
    }

    @Test
    fun engineRejectionRollsBackBothModeAndLegacyNullLastEnabledMode() = runTest {
        val port = FakePort(
            SettingsReplayGainSnapshot(
                mode = ReplayGainMode.ALBUM,
                withTagsDb = 0f,
                withoutTagsDb = 0f,
                lastEnabledMode = ReplayGainMode.ALBUM,
                storedLastEnabledMode = null,
            ),
        )
        var calls = 0
        val rejectOncePort = object : SettingsReplayGainTransactionPort {
            override suspend fun read(): SettingsReplayGainSnapshot = port.state
            override suspend fun persist(edit: SettingsReplayGainEdit): Boolean {
                port.state = edit.applyTo(port.state)
                return true
            }
            override suspend fun configure(value: SettingsReplayGainSnapshot): Boolean? {
                calls++
                return if (calls == 1) false else true
            }
        }
        val tx = SettingsReplayGainTransaction(rejectOncePort)
        val receipt = tx.save(SettingsReplayGainEdit.Mode(ReplayGainMode.OFF))
        assertEquals(SettingsReplayGainSaveStatus.ROLLED_BACK, receipt.status)
        assertEquals(ReplayGainMode.ALBUM, port.state.mode)
        assertEquals(null, port.state.storedLastEnabledMode)
    }

    @Test
    fun remoteOwnerSavesForLocalAndPreservesLastEnabledMode() = runTest {
        val port = FakePort(SettingsReplayGainSnapshot(ReplayGainMode.ALBUM, -1f, 0f))
        port.configureResult = null
        val tx = SettingsReplayGainTransaction(port)
        val off = tx.save(SettingsReplayGainEdit.Mode(ReplayGainMode.OFF))
        assertEquals(SettingsReplayGainSaveStatus.SAVED_FOR_LOCAL, off.status)
        assertEquals(ReplayGainMode.OFF, port.state.mode)
        assertEquals(ReplayGainMode.ALBUM, port.state.storedLastEnabledMode)
    }
}
