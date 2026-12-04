package org.michimusic.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbHotplugRendererRecoveryTest {
    @Test fun staleAudioTrackIsStoppedAfterSafeSpeakerIsRequested() {
        val log = mutableListOf<String>()
        val ok = UsbHotplugRendererRecovery.reinitialize(
            4, 2, 73432L,
            requestSpeaker = { log += "speaker" },
            resetRenderer = { log += "stop" },
            restorePosition = { index, position -> log += "seek:$index:$position" },
            prepare = { log += "prepare" },
        )
        assertTrue(ok)
        assertEquals(listOf("speaker", "stop", "seek:2:73432", "prepare"), log)
    }

    @Test fun emptyQueueNeverStartsOrRequestsAudio() {
        val log = mutableListOf<String>()
        val result = UsbHotplugRendererRecovery.reinitialize(0, 0, 12,
            { log += "speaker" }, { log += "stop" }, { _, _ -> log += "seek" }, { log += "prepare" })
        assertFalse(result)
        assertTrue(log.isEmpty())
    }

    @Test fun invalidIndexNeverRestartsAnotherTrack() {
        val log = mutableListOf<String>()
        for (index in listOf(-1, 4, 999)) {
            assertFalse(UsbHotplugRendererRecovery.reinitialize(4, index, 345,
                { log += "speaker" }, { log += "stop" }, { _, _ -> log += "seek" }, { log += "prepare" }))
        }
        assertTrue(log.isEmpty())
    }

    @Test fun unknownPositionResumesAtZeroOfExactQueueIndex() {
        val log = mutableListOf<String>()
        assertTrue(UsbHotplugRendererRecovery.reinitialize(2, 1, -9223372036854775807L,
            { log += "speaker" }, { log += "stop" },
            { i, position -> log += "seek:$i:$position" }, { log += "prepare" }))
        assertEquals(listOf("speaker", "stop", "seek:1:0", "prepare"), log)
    }

    @Test fun exceptionDuringSinkRebuildStopsTransactionBeforePrepare() {
        val log = mutableListOf<String>()
        val exception = runCatching {
            UsbHotplugRendererRecovery.reinitialize(5, 3, 123,
                { log += "speaker" }, { log += "stop"; error("AudioTrack failure") },
                { _, _ -> log += "seek" }, { log += "prepare" })
        }.exceptionOrNull()
        assertTrue(exception is IllegalStateException)
        assertEquals(listOf("speaker", "stop"), log)
    }

    @Test fun sameTrackRepeatUsesQueueIndexAndDoesNotResetToFirstMatch() {
        val calls = mutableListOf<Pair<Int,Long>>()
        assertTrue(UsbHotplugRendererRecovery.reinitialize(50000, 39012, 991L,
            {}, {}, { i, position -> calls += i to position }, {}))
        assertEquals(listOf(39012 to 991L), calls)
    }

    @Test fun gestureRevokedBeforeSpeakerRequestHasNoSideEffects() {
        val log = mutableListOf<String>()
        val ok = UsbHotplugRendererRecovery.reinitialize(1, 0, 50,
            { log += "speaker" }, { log += "stop" }, { _, _ -> log += "seek" },
            { log += "prepare" }, stillAuthorized = { false })
        assertFalse(ok)
        assertTrue(log.isEmpty())
    }

    @Test fun unplugDuringSpeakerRequestCannotStopRenderer() {
        val log = mutableListOf<String>()
        var allowed = true
        val ok = UsbHotplugRendererRecovery.reinitialize(2, 1, 50,
            { log += "speaker"; allowed = false }, { log += "stop" },
            { _, _ -> log += "seek" }, { log += "prepare" }, stillAuthorized = { allowed })
        assertFalse(ok)
        assertEquals(listOf("speaker"), log)
    }

    @Test fun queueChangeDuringStopCannotSeekIntoDifferentQueue() {
        val log = mutableListOf<String>()
        var allowed = true
        val ok = UsbHotplugRendererRecovery.reinitialize(3, 1, 50,
            { log += "speaker" }, { log += "stop"; allowed = false },
            { _, _ -> log += "seek" }, { log += "prepare" }, stillAuthorized = { allowed })
        assertFalse(ok)
        assertEquals(listOf("speaker", "stop"), log)
    }

    @Test fun revokedBeforePrepareCannotStartOutput() {
        val log = mutableListOf<String>()
        var allowed = true
        val ok = UsbHotplugRendererRecovery.reinitialize(3, 2, 600,
            { log += "speaker" }, { log += "stop" },
            { i, ms -> log += "seek:$i:$ms"; allowed = false },
            { log += "prepare" }, stillAuthorized = { allowed })
        assertFalse(ok)
        assertEquals(listOf("speaker", "stop", "seek:2:600"), log)
    }

    @Test fun revokeAfterPrepareNeverReportsSuccessfulRecovery() {
        val log = mutableListOf<String>()
        var allowed = true
        val ok = UsbHotplugRendererRecovery.reinitialize(2, 0, 150,
            { log += "speaker" }, { log += "stop" }, { _, _ -> log += "seek" },
            { log += "prepare"; allowed = false }, stillAuthorized = { allowed })
        assertFalse(ok)
        assertEquals(listOf("speaker", "stop", "seek", "prepare"), log)
    }

    @Test fun usbRecoveryPausesBeforeSpeakerRequestAndPrepare() {
        val log = mutableListOf<String>()
        var armed = true
        assertTrue(UsbHotplugRendererRecovery.reinitializePaused(4, 2, 73432L,
            pausePlayback = { log += "pause"; armed = false }, isPlayRequested = { armed },
            requestSpeaker = { log += "speaker" }, resetRenderer = { log += "stop" },
            restorePosition = { i, ms -> log += "seek:$i:$ms" },
            prepare = { log += "prepare" }, stillAuthorized = { true }))
        assertEquals(listOf("pause", "speaker", "stop", "seek:2:73432", "prepare"), log)
    }

    @Test fun usbRecoveryStopsAtEveryRevocationOrRearmBoundary() {
        val steps = listOf("pause", "speaker", "stop", "seek", "prepare")
        for (rearm in listOf(false, true)) for (cut in steps.indices) {
            val log = mutableListOf<String>()
            var armed = true
            var allowed = true
            fun step(name: String) {
                log += name
                if (name == steps[cut]) {
                    if (rearm) armed = true else allowed = false
                }
            }
            assertFalse(UsbHotplugRendererRecovery.reinitializePaused(4, 2, 73432L,
                pausePlayback = { armed = false; step("pause") }, isPlayRequested = { armed },
                requestSpeaker = { step("speaker") }, resetRenderer = { step("stop") },
                restorePosition = { _, _ -> step("seek") }, prepare = { step("prepare") },
                stillAuthorized = { allowed }))
            assertEquals(steps.take(cut + 1), log)
        }
    }
}
