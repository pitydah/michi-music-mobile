package org.michimusic.player
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SignalTruthQueueMetadataBridgeTest {
    private val t = Track(id="same-song", title="Song", source=TrackSource.LOCAL, sourceId="lib-a")
    @Test fun twoOccurrencesOfSameTrackHaveIndependentTokens() {
        val a=PlaybackMediaMetadata.build(t,queueEntryId="uuid-a").extras!!
        val b=PlaybackMediaMetadata.build(t,queueEntryId="uuid-b").extras!!
        assertEquals("uuid-a",SignalTruthQueueEntryPolicy.verifiedEntryId("same-song",
            a.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID),a.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID),
            a.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)))
        assertEquals("uuid-b",SignalTruthQueueEntryPolicy.verifiedEntryId("same-song",
            b.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID),b.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID),
            b.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)))
    }
    @Test fun localLibraryUsesEmptySourceIdRatherThanUnknownNull() {
        val e=PlaybackMediaMetadata.build(t.copy(sourceId=""),queueEntryId="local-1").extras!!
        assertEquals("local-1",SignalTruthQueueEntryPolicy.verifiedEntryId("same-song",
            e.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID),e.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID),
            e.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)))
    }
    @Test fun legacyMediaItemWithoutOccurrenceNeverCreatesReceipt() {
        val e=PlaybackMediaMetadata.build(t).extras!!
        assertEquals(null,SignalTruthQueueEntryPolicy.verifiedEntryId("same-song",
            e.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID),e.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID),
            e.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)))
    }
    @Test fun mediaIdAndMetadataDisagreementFails() {
        val e=PlaybackMediaMetadata.build(t,queueEntryId="uuid-a").extras!!
        assertEquals(null,SignalTruthQueueEntryPolicy.verifiedEntryId("other-song",
            e.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID),e.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID),
            e.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)))
    }
    @Test fun metadataOwnerSourceRemainsVisibleToService() {
        val e=PlaybackMediaMetadata.build(t,queueEntryId="uuid-a").extras!!
        assertEquals("lib-a",e.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID))
        assertEquals("same-song",e.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID))
    }
}
