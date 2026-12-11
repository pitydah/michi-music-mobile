package org.michimusic.player

import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class Wave2SessionGateTest {
    private val gate = mockk<Wave2MediaSessionPlayGatePlayer>(relaxed = true)

    @Test fun directGateIsBound() {
        assertSame(gate, wave2SessionGate(gate))
    }

    @Test fun ui9SessionWrapperDeclaresItsExactGate() {
        val wrapper = mockk<UI9SessionPlayer>(relaxed = true)
        every { wrapper.boundGate } returns gate
        assertSame(gate, wave2SessionGate(wrapper))
    }

    @Test fun unrelatedPlayerIsNotAccepted() {
        assertNull(wave2SessionGate(mockk<Player>(relaxed = true)))
    }
}
