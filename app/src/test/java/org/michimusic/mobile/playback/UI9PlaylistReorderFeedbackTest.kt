package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.data.repository.PlaylistReorderResult

class UI9PlaylistReorderFeedbackTest {
    @Test fun onlyAppliedConfirms() {
        assertEquals(UI9ResultFeedback.CONFIRMED, ui9PlaylistReorderFeedback(PlaylistReorderResult.Applied))
        assertEquals(UI9ResultFeedback.REJECTED, ui9PlaylistReorderFeedback(PlaylistReorderResult.Conflict))
        assertEquals(null, ui9PlaylistReorderFeedback(PlaylistReorderResult.Unchanged))
        assertEquals(null, ui9PlaylistReorderFeedback(null))
    }
    @Test fun everyOutcomeHasDistinctNotice() {
        val results = listOf(PlaylistReorderResult.Applied, PlaylistReorderResult.Conflict, PlaylistReorderResult.Unchanged, null)
        assertEquals(4, results.map(::ui9PlaylistReorderNotice).toSet().size)
        assertTrue(ui9PlaylistReorderNotice(null).contains("verificar"))
    }
}
