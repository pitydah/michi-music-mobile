package org.michimusic.player.wave2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2CueQueueMutationPolicyTest {
    private val first = "song/" + Wave2CueProgram.mediaIdFor(
        Wave2CueProgram.OwnedFile("album.flac", "", 120_000L), "album.flac", 1, 0L, 60_000L)
    private val second = "song/" + Wave2CueProgram.mediaIdFor(
        Wave2CueProgram.OwnedFile("album.flac", "", 120_000L), "album.flac", 2, 60_000L, 120_000L)
    @Test fun physicalAppendsNormally() = assertTrue(Wave2CueQueueMutationPolicy.mayAppend(listOf("song/a"), listOf("song/b")))
    @Test fun physicalAppendCannotExtendCueProgram() = assertFalse(Wave2CueQueueMutationPolicy.mayAppend(listOf(first), listOf("song/b")))
    @Test fun cueCannotBeAppendedToPhysicalQueue() = assertFalse(Wave2CueQueueMutationPolicy.mayAppend(listOf("song/a"), listOf(first)))
    @Test fun cannotAppendCueToCue() = assertFalse(Wave2CueQueueMutationPolicy.mayAppend(listOf(first), listOf(second)))
    @Test fun cannotAppendEmptyBatch() = assertFalse(Wave2CueQueueMutationPolicy.mayAppend(emptyList(), emptyList()))
    @Test fun freshPhysicalAppendAllowed() = assertTrue(Wave2CueQueueMutationPolicy.mayAppend(emptyList(), listOf("song/a")))
    @Test fun malformedCueNamespaceIsAlsoTransient() = assertFalse(Wave2CueQueueMutationPolicy.mayAppend(listOf("song/cue-v1-bad"), listOf("song/a")))
    @Test fun cueQueueCannotBeReordered() = assertFalse(Wave2CueQueueMutationPolicy.mayMutate(listOf(first, second)))
    @Test fun physicalQueueCanBeEdited() = assertTrue(Wave2CueQueueMutationPolicy.mayMutate(listOf("song/a", "song/b")))
    @Test fun wholeCueReplacementAllowed() = assertTrue(Wave2CueQueueMutationPolicy.mayReplace(listOf(first, second)))
    @Test fun mixedReplacementCannotMasqueradeAsCue() = assertFalse(Wave2CueQueueMutationPolicy.mayReplace(listOf(first, "song/a")))
    @Test fun malformedReplacementRejected() = assertFalse(Wave2CueQueueMutationPolicy.mayReplace(listOf("song/cue-v1-bad")))
    @Test fun duplicateCueReplacementRejected() = assertFalse(Wave2CueQueueMutationPolicy.mayReplace(listOf(first, first)))
    @Test fun normalReplacementPreserved() = assertTrue(Wave2CueQueueMutationPolicy.mayReplace(listOf("song/a", "song/b")))
}
