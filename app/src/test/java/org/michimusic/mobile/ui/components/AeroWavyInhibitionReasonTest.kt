package org.michimusic.mobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.michimusic.mobile.ui.theme.AeroSeekerStyle

class AeroWavyInhibitionReasonTest {

    @Test
    fun returnsStyleNotWavyWhenStyleIsNotWavy() {
        assertEquals(
            "style_not_wavy",
            aeroWavyInhibitionReason(
                style = AeroSeekerStyle.ORIGINAL,
                playing = true,
                reducedMotion = false,
                dragging = false,
                buffering = false,
                systemAnimEnabled = true,
            ),
        )
    }

    @Test
    fun returnsReducedMotionWhenUserPrefersReducedMotion() {
        assertEquals(
            "reduced_motion",
            aeroWavyInhibitionReason(
                style = AeroSeekerStyle.WAVY,
                playing = true,
                reducedMotion = true,
                dragging = false,
                buffering = false,
                systemAnimEnabled = true,
            ),
        )
    }

    @Test
    fun returnsSystemAnimatorsDisabledWhenSystemAnimationsOff() {
        assertEquals(
            "system_animators_disabled",
            aeroWavyInhibitionReason(
                style = AeroSeekerStyle.WAVY,
                playing = true,
                reducedMotion = false,
                dragging = false,
                buffering = false,
                systemAnimEnabled = false,
            ),
        )
    }

    @Test
    fun returnsDraggingWhenUserIsScrubbing() {
        assertEquals(
            "dragging",
            aeroWavyInhibitionReason(
                style = AeroSeekerStyle.WAVY,
                playing = true,
                reducedMotion = false,
                dragging = true,
                buffering = false,
                systemAnimEnabled = true,
            ),
        )
    }

    @Test
    fun returnsBufferingWhenPlaybackIsBuffering() {
        assertEquals(
            "buffering",
            aeroWavyInhibitionReason(
                style = AeroSeekerStyle.WAVY,
                playing = true,
                reducedMotion = false,
                dragging = false,
                buffering = true,
                systemAnimEnabled = true,
            ),
        )
    }

    @Test
    fun returnsPausedWhenPlaybackIsNotPlaying() {
        assertEquals(
            "paused",
            aeroWavyInhibitionReason(
                style = AeroSeekerStyle.WAVY,
                playing = false,
                reducedMotion = false,
                dragging = false,
                buffering = false,
                systemAnimEnabled = true,
            ),
        )
    }

    @Test
    fun returnsNullWhenAllMotionGatesPass() {
        assertNull(
            aeroWavyInhibitionReason(
                style = AeroSeekerStyle.WAVY,
                playing = true,
                reducedMotion = false,
                dragging = false,
                buffering = false,
                systemAnimEnabled = true,
            ),
        )
    }
}
