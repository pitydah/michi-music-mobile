package org.michimusic.mobile.ui.motion

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.core.models.TrackSource

class UI9ArtworkModelTest {
    @Test fun mediaStoreNumericOnlyForPhoneOwner() {
        assertEquals("42", ui9ArtworkModel(TrackSource.LOCAL, "42", ""))
        assertEquals("42", ui9ArtworkModel(TrackSource.LOCAL, "42", "mediastore:external"))
        assertNull(ui9ArtworkModel(TrackSource.LOCAL, "42", "saf-root"))
        assertNull(ui9ArtworkModel(TrackSource.SYNCED, "42", "peer-a"))
        assertNull(ui9ArtworkModel(TrackSource.STREAMING, "42", "peer-a"))
    }
    @Test fun invalidNumericIdDoesNotLoad() {
        assertNull(ui9ArtworkModel(TrackSource.LOCAL, "0", ""))
        assertNull(ui9ArtworkModel(TrackSource.LOCAL, "99999999999999999999999999999", ""))
    }
    @Test fun remoteCannotBorrowLocalUriOrPath() {
        listOf("content://media/42", "file:///music/a.jpg", "/music/a.jpg").forEach {
            assertNull(ui9ArtworkModel(TrackSource.STREAMING, it, "peer-a"))
        }
    }
    @Test fun authorizedLocalAndSyncedUrisRemainEligible() {
        assertEquals("content://root/a", ui9ArtworkModel(TrackSource.LOCAL, "content://root/a", "saf-root"))
        assertEquals("file:///music/a.jpg", ui9ArtworkModel(TrackSource.SYNCED, "file:///music/a.jpg", "peer-a"))
    }
    @Test fun remoteHttpModelsRemainEligible() {
        assertEquals("https://host/cover/42", ui9ArtworkModel(TrackSource.STREAMING, "https://host/cover/42", "peer-a"))
    }
    @Test fun blankAndUnsupportedModelDoNotLoad() {
        assertNull(ui9ArtworkModel(TrackSource.LOCAL, " ", ""))
        assertNull(ui9ArtworkModel(TrackSource.LOCAL, "javascript:example", ""))
    }
}
