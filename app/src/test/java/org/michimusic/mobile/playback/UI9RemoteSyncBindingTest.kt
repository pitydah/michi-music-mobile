package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9RemoteSyncBindingTest {
    @Test fun restartedSubscriptionRejectsOldCallback() {
        val binding = UI9RemoteSyncBinding()
        val a = binding.begin()
        val b = binding.begin()
        assertFalse(binding.current(a))
        assertTrue(binding.current(b))
    }
    @Test fun stoppedSubscriptionCannotBeginReadLater() {
        val binding = UI9RemoteSyncBinding()
        val a = binding.begin()
        binding.retire()
        assertFalse(binding.current(a))
        assertTrue(binding.current(binding.begin()))
    }
}
