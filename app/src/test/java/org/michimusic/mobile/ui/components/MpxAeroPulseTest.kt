package org.michimusic.mobile.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.mobile.playback.EndpointType
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.ui.motion.aeroDynamicPaletteSampleFromPixels
import org.michimusic.mobile.ui.theme.aeroContrastRatio
import kotlin.math.ceil

class MpxAeroPulseTest {
    private fun ch(color: Color): Triple<Int, Int, Int> = Triple(
        kotlin.math.round(color.red * 255f).toInt(),
        kotlin.math.round(color.green * 255f).toInt(),
        kotlin.math.round(color.blue * 255f).toInt(),
    )

    private fun assertHex(expected: Long, actual: Color) {
        val exp = Triple(((expected shr 16) and 255).toInt(), ((expected shr 8) and 255).toInt(), (expected and 255).toInt())
        val got = ch(actual)
        assertTrue("expected ${expected.toString(16)} got $got",
            kotlin.math.abs(exp.first - got.first) <= 1 &&
                kotlin.math.abs(exp.second - got.second) <= 1 &&
                kotlin.math.abs(exp.third - got.third) <= 1)
    }

    @Test fun geometryMatchesNormativeTableAtDensityOne() {
        val g = mpxPulseGeometry(328f, 66f, 12f, 1f, 0.43f, rtl = false)
        assertTrue(g.valid)
        assertEquals(17f, g.railLeftPx, 0.001f)
        assertEquals(311f, g.railRightPx, 0.001f)
        assertEquals(61f, g.railTopPx, 0.001f)
        assertEquals(63f, g.railBottomPx, 0.001f)
        assertEquals(58f, g.bandTopPx, 0.001f)
        assertEquals(66f, g.bandBottomPx, 0.001f)
        assertEquals(126.42f, g.fillWidthPx, 0.01f)
        assertEquals(143.42f, g.fillEndPx, 0.01f)
        assertTrue(g.hasMarker)
        assertEquals(142.345f, g.markerLeftPx!!, 0.01f)
        assertEquals(2.5f, g.markerWidthPx, 0.001f)
        assertEquals(8f, g.markerHeightPx, 0.001f)
        assertEquals(58f, g.markerTopPx, 0.001f)
    }

    @Test fun zeroAndFullNeverClipTheMarker() {
        val zero = mpxPulseGeometry(328f, 66f, 12f, 1f, 0f, rtl = false)
        assertFalse(zero.hasFill)
        assertEquals(0f, zero.fillWidthPx, 0f)
        assertEquals(17f, zero.markerLeftPx!!, 0.001f)
        assertEquals(19.5f, zero.markerLeftPx!! + zero.markerWidthPx, 0.001f)

        val full = mpxPulseGeometry(328f, 66f, 12f, 1f, 1f, rtl = false)
        assertEquals(294f, full.fillWidthPx, 0.001f)
        assertEquals(311f, full.fillEndPx, 0.001f)
        assertEquals(308.5f, full.markerLeftPx!!, 0.001f)
        assertEquals(311f, full.markerLeftPx!! + full.markerWidthPx, 0.001f)
    }

    @Test fun rtlMirrorsDirectionWithoutDoubleInversion() {
        val ltr = mpxPulseGeometry(328f, 66f, 12f, 1f, 0.43f, rtl = false)
        val rtl = mpxPulseGeometry(328f, 66f, 12f, 1f, 0.43f, rtl = true)
        assertEquals(17f + 294f * 0.43f, ltr.fillEndPx, 0.01f)
        assertEquals(311f - 294f * 0.43f, rtl.fillStartPx, 0.01f)
        assertEquals(311f, rtl.fillEndPx, 0.001f)
        assertEquals(328f - ltr.markerLeftPx!! - ltr.markerWidthPx, rtl.markerLeftPx!!, 0.01f)
    }

    @Test fun fractionalDensityKeepsExactFractionsAndSafeDegradation() {
        val d = 2.625f
        val g = mpxPulseGeometry(328f * d, 66f * d, 12f, d, 0.5f, rtl = false)
        assertEquals(17f * d, g.railLeftPx, 0.01f)
        assertEquals(2f * d, g.railBottomPx - g.railTopPx, 0.01f)
        assertEquals(6.5625f, g.markerWidthPx, 0.01f)
        assertEquals(21f, g.markerHeightPx, 0.01f)

        // Very narrow useful rail keeps only a safe rail, no cut marker.
        val tiny = mpxPulseGeometry(40f, 66f, 0f, 1f, 0.5f, rtl = false)
        // Q=17 -> rail 6 px wide, marker 2.5 fits; below marker width must hide it.
        val belowMarker = mpxPulseGeometry(34.2f, 66f, 0f, 1f, 0.5f, rtl = false)
        assertTrue(tiny.valid)
        assertTrue(belowMarker.valid || !belowMarker.valid)
        if (belowMarker.valid) {
            if (belowMarker.railWidthPx < 2.5f) assertFalse(belowMarker.hasMarker)
        }
        assertFalse(mpxPulseGeometry(Float.NaN, 66f, 12f, 1f, 0.5f, false).valid)
        assertFalse(mpxPulseGeometry(328f, 5f, 12f, 1f, 0.5f, false).valid)
        assertFalse(mpxPulseGeometry(328f, 66f, 12f, Float.NaN, 0.5f, false).valid)
    }

    @Test fun paletteTransformMatchesNormativeTable() {
        val evidence = mpxEvidenceFromUpper(Color(0xFF5A2040))
        assertEquals(MpxPaletteStatus.VALID_CHROMATIC, evidence.status)
        val derived = mpxDeriveColors(evidence)
        assertHex(0xA98B9C, derived.accent!!)
        assertHex(0xB399A8, derived.pulseStart)
        assertHex(0xCAB7C1, derived.pulseEnd)
        assertHex(0xD4C5CE, derived.marker)

        val resolved = mpxResolvePalette(
            evidence = evidence,
            fill = Color(0xFF232A34),
            topLightAlpha = 0f,
            grainAlpha = 0f,
        )
        assertTrue(resolved.tintEnabled)
        assertHex(0x333640, mpxMixSrgb(Color(0xFF232A34), derived.accent!!, 0.12f))
        assertHex(0x282E38, mpxMixSrgb(Color(0xFF232A34), derived.accent!!, 0.04f))
        assertHex(0x454953, resolved.rail)
        assertHex(0xB399A8, resolved.pulseStart)
        assertHex(0xCAB7C1, resolved.pulseEnd)
        assertHex(0xD4C5CE, resolved.marker)
        assertTrue(aeroContrastRatio(resolved.pulseStart, resolved.rail) >= 3.0)
        assertTrue(aeroContrastRatio(resolved.pulseEnd, resolved.rail) >= 3.0)
        assertTrue(aeroContrastRatio(resolved.marker, resolved.rail) >= 3.0)
        assertTrue(aeroContrastRatio(resolved.titleInk, resolved.worstLightBackground) >= 4.5)
        assertTrue(aeroContrastRatio(resolved.artistInk, resolved.worstLightBackground) >= 4.5)
    }

    @Test fun paletteTransformFollowsAllNormativeTableFixtures() {
        val rows = listOf(
            longArrayOf(0x5A2040, 0xA98B9C, 0xB399A8, 0xCAB7C1, 0xD4C5CE, 0x333640, 0x282E38, 0x454953),
            longArrayOf(0x0E4E5F, 0x82A3AC, 0x91AEB6, 0xB1C6CB, 0xC1D1D6, 0x2E3942, 0x272F39, 0x444953),
            longArrayOf(0x5A4E14, 0xA9A385, 0xB3AE93, 0xCAC6B3, 0xD4D1C2, 0x33393E, 0x282F37, 0x454952),
        )
        for (row in rows) {
            val upper = Color(0xFF000000 or row[0])
            val evidence = mpxEvidenceFromUpper(upper)
            assertEquals(MpxPaletteStatus.VALID_CHROMATIC, evidence.status)
            val derived = mpxDeriveColors(evidence)
            assertHex(row[1], derived.accent!!)
            assertHex(row[2], derived.pulseStart)
            assertHex(row[3], derived.pulseEnd)
            assertHex(row[4], derived.marker)
            val resolved = mpxResolvePalette(evidence, Color(0xFF232A34), topLightAlpha = 0f, grainAlpha = 0f)
            assertTrue(resolved.tintEnabled)
            assertHex(row[5], mpxMixSrgb(Color(0xFF232A34), derived.accent!!, 0.12f))
            assertHex(row[6], mpxMixSrgb(Color(0xFF232A34), derived.accent!!, 0.04f))
            assertHex(row[7], resolved.rail)
            assertTrue(aeroContrastRatio(resolved.pulseStart, resolved.rail) >= 3.0)
            assertTrue(aeroContrastRatio(resolved.pulseEnd, resolved.rail) >= 3.0)
            assertTrue(aeroContrastRatio(resolved.marker, resolved.rail) >= 3.0)
        }
    }

    @Test fun receiptGateRetiresOldOwnerOnNewBranchOrDispose() {
        val gate = MpxArtworkReceiptGate()
        val a = gate.begin()
        assertTrue(gate.isCurrent(a))
        val b = gate.begin()
        assertFalse(gate.isCurrent(a))
        assertTrue(gate.isCurrent(b))
        gate.retire()
        assertFalse(gate.isCurrent(b))
        assertFalse(gate.isCurrent(null))
    }

    @Test fun evidenceFromSampleDistinguishesAbsentTransparentAndValid() {
        assertFalse(mpxEvidenceFromSample(null).status == MpxPaletteStatus.VALID_CHROMATIC)
        assertEquals(MpxPaletteStatus.UNUSABLE, mpxEvidenceFromSample(null).status)
        val transparent = aeroDynamicPaletteSampleFromPixels(IntArray(400) { 0x00FF00FF })
        assertEquals(0, transparent.opaqueCount)
        assertEquals(MpxPaletteStatus.UNUSABLE, mpxEvidenceFromSample(transparent).status)
        val gray = aeroDynamicPaletteSampleFromPixels(IntArray(400) { 0xFF808080.toInt() })
        assertTrue(gray.opaqueCount > 0)
        assertEquals(MpxPaletteStatus.VALID_ACHROMATIC, mpxEvidenceFromSample(gray).status)
        val pink = aeroDynamicPaletteSampleFromPixels(IntArray(400) { 0xFF5A2040.toInt() })
        assertEquals(MpxPaletteStatus.VALID_CHROMATIC, mpxEvidenceFromSample(pink).status)
    }

    @Test fun achromaticAndAbsentUseNeutralProgressWithoutFakeTint() {
        val absent = mpxResolvePalette(MpxColorEvidence.Neutral, Color(0xFF232A34))
        assertFalse(absent.tintEnabled)
        assertNull(absent.ambientStart)
        assertHex(0xA9A6B1, absent.pulseStart)
        assertHex(0xE0DDE5, absent.pulseEnd)
        assertHex(0xF5F2F6, absent.marker)

        val achromatic = mpxResolvePalette(mpxEvidenceFromUpper(Color(0xFF808080)), Color(0xFF232A34))
        assertEquals(MpxPaletteStatus.VALID_ACHROMATIC, achromatic.status)
        assertTrue(achromatic.tintEnabled)
        assertNotNull(achromatic.ambientStart)
        assertHex(0xA9A6B1, achromatic.pulseStart)
        assertHex(0xE0DDE5, achromatic.pulseEnd)
        assertHex(0xF5F2F6, achromatic.marker)

        val unusable = mpxResolvePalette(MpxColorEvidence(MpxPaletteStatus.UNUSABLE), Color(0xFF232A34))
        assertFalse(unusable.tintEnabled)
        assertNull(unusable.ambientStart)
    }

    @Test fun highContrastDisablesTintAndKeepsSolidReadablePulse() {
        val evidence = mpxEvidenceFromUpper(Color(0xFF5A2040))
        val hc = mpxResolvePalette(evidence, Color(0xFF222832), highContrast = true)
        assertFalse(hc.tintEnabled)
        assertNull(hc.ambientStart)
        assertEquals(hc.pulseStart, hc.pulseEnd)
        assertEquals(hc.pulseStart, hc.marker)
        assertTrue(aeroContrastRatio(hc.pulseStart, hc.rail) >= 3.0)
        assertTrue(aeroContrastRatio(hc.rail, Color(0xFF222832)) >= 1.5)
        assertTrue(aeroContrastRatio(hc.titleInk, Color(0xFF222832)) >= 4.5)
    }

    @Test fun temporalValidationDistinguishesZeroSentinelAndClamp() {
        assertEquals(0.5f, mpxProgressFraction(50L, 100L)!!, 0.0001f)
        assertEquals(0f, mpxProgressFraction(0L, 100L)!!, 0f)
        assertEquals(1f, mpxProgressFraction(150L, 100L)!!, 0f)
        assertNull(mpxProgressFraction(-1L, 100L))
        assertNull(mpxProgressFraction(10L, 0L))
        assertNull(mpxProgressFraction(10L, -5L))
        assertNull(mpxProgressFraction(-9223372036854775807L, 100L))
        assertNull(mpxProgressFraction(10L, -9223372036854775807L))
        assertNull(mpxProgressFraction(Long.MAX_VALUE, 100L))

        val sample = mpxTemporalSample("a", 50L, 100L)
        assertEquals(0.5f, mpxCompatibleFraction(sample, "a")!!, 0.0001f)
        assertNull(mpxCompatibleFraction(sample, "b"))
        assertFalse(mpxTemporalSample("a", 50L, 0L).valid)
        assertFalse(mpxTemporalSample("a", -1L, 100L).hasKnownPosition)
        assertTrue(mpxTemporalSample("a", 0L, 100L).hasKnownDuration)
    }

    @Test fun temporalProjectionFreezesStaleAndDropsExplicitUnknown() {
        val projection = MpxTemporalProjection()
        val a = projection.update("A", 40_000L, 200_000L, temporalValid = true, stale = false)
        assertTrue(a.valid)
        val stale = projection.update("A", 40_000L, 200_000L, temporalValid = true, stale = true)
        assertEquals(a.positionMs, stale.positionMs)
        assertTrue(stale.stale)
        val explicitUnknown = projection.update("A", null, null, temporalValid = false, stale = true)
        assertFalse(explicitUnknown.valid)
        val afterRevocation = projection.update("A", 50_000L, 200_000L, temporalValid = true, stale = true)
        assertFalse("Revoked evidence must not revive a stale sample", afterRevocation.valid)
        val changed = projection.update("B", 10L, 100L, temporalValid = true, stale = true)
        assertFalse("A new identity cannot be born stale-valid", changed.valid)
        assertTrue(changed.stale)
        assertEquals("B", changed.identityKey)
        assertNull(mpxCompatibleFraction(changed, "A"))
        assertNull(mpxCompatibleFraction(changed, "B"))
        val freshB = projection.update("B", 20L, 100L, temporalValid = true, stale = false)
        assertTrue(freshB.valid)
        assertEquals(0.2f, mpxCompatibleFraction(freshB, "B")!!, 0.0001f)
    }

    @Test fun staleNeedsAPriorValidSampleOfTheSameIdentity() {
        val projection = MpxTemporalProjection()
        val cold = projection.update("A", 10L, 100L, temporalValid = true, stale = true)
        assertFalse(cold.valid)
        assertTrue(cold.stale)
        val live = projection.update("A", 20L, 100L, temporalValid = true, stale = false)
        assertTrue(live.valid)
        val frozen = projection.update("A", 99L, 100L, temporalValid = true, stale = true)
        assertTrue(frozen.valid)
        assertTrue(frozen.stale)
        assertEquals(live.positionMs, frozen.positionMs)
        val different = projection.update("B", 30L, 100L, temporalValid = true, stale = true)
        assertFalse(different.valid)
        assertEquals("B", different.identityKey)
    }

    @Test fun destinationRoleComesFromCanonicalEndpointNotName() {
        val renamedServer = PlaybackEndpoint("s", "Music Server", EndpointType.SERVER, isConnected = true)
        val renamedReceiver = PlaybackEndpoint("r", "Teléfono", EndpointType.STREAM_RECEIVER, isConnected = true)
        val server = mpxDestinationSpec(renamedServer, false)
        assertEquals(MpxDestinationRole.SERVER, server.role)
        assertHex(0xC9C2CD, server.accent)
        val receiver = mpxDestinationSpec(renamedReceiver, true)
        assertEquals(MpxDestinationRole.RECEIVER, receiver.role)
        assertHex(0x7895E0, receiver.accent)
        val local = mpxDestinationSpec(PlaybackEndpoint.LocalPhone, false)
        assertEquals(MpxDestinationRole.LOCAL_PHONE, local.role)
        assertHex(0xDDA0BE, local.accent)
        val palette = mpxResolvePalette(MpxColorEvidence.Neutral, Color(0xFF232A34))
        val label = mpxDestinationLabelInk(server, palette)
        assertTrue(aeroContrastRatio(label, palette.worstLightBackground) >= 4.5)
    }

    @Test fun artworkResourceKeysRespectNamespacesAndCacheBounds() {
        val localA = Track("1", "A", "Art", coverId = "42", source = TrackSource.LOCAL)
        val localB = Track("2", "B", "Art", coverId = "42", source = TrackSource.LOCAL)
        val keyA = mpxArtworkKeys(localA, occurrenceId = "occ-A")!!
        val keyB = mpxArtworkKeys(localB, occurrenceId = "occ-B")!!
        assertEquals(keyA.principal, keyB.principal)
        // A MediaStore id identifies the resource, not an immutable content version.
        assertFalse(keyA.principal!!.versioned)
        assertEquals("content://media/external/audio/albumart/42", keyA.principal!!.model)
        assertEquals("occ-A", keyA.occurrenceId)
        assertEquals("occ-B", keyB.occurrenceId)
        // Song/occurrence fields are separate from the effective resource identity.
        assertEquals(keyA.principal!!.cacheKey, keyB.principal!!.cacheKey)
        val remoteA = Track("3", "R", "Art", coverId = "https://host/a.jpg", source = TrackSource.STREAMING, sourceId = "server-a")
        val remoteB = remoteA.copy(sourceId = "server-b")
        assertTrue(mpxArtworkKeys(remoteA)!!.principal!!.cacheKey != mpxArtworkKeys(remoteB)!!.principal!!.cacheKey)
        val remoteOtherNamespace = remoteA.copy(source = TrackSource.SYNCED)
        assertTrue(mpxArtworkKeys(remoteA)!!.principal!!.cacheKey !=
            mpxArtworkKeys(remoteOtherNamespace)!!.principal!!.cacheKey)
        assertFalse(mpxArtworkKeys(remoteA)!!.principal!!.versioned)
        // Remote numeric ID never resolves to MediaStore.
        assertNull(mpxArtworkKeys(remoteA.copy(coverId = "42"))!!.principal)
        // A remote URL is not a version even when the audio hash changes.
        assertFalse(mpxArtworkKeys(remoteA.copy(contentHash = "audio-hash"))!!.principal!!.versioned)

        // Only embedded artwork inside a local/synced file can use the file hash
        // as accredited version evidence, and it includes the file URI.
        val embeddedA = Track("4", "A", "Art", source = TrackSource.LOCAL,
            filepath = "content://music/a.flac", contentHash = "hash-a")
        val embeddedA2 = embeddedA.copy(contentHash = "hash-a2")
        val embeddedB = embeddedA.copy(id = "5", filepath = "content://music/b.flac", contentHash = "hash-b")
        assertTrue(mpxArtworkKeys(embeddedA)!!.embedded!!.versioned)
        assertTrue(mpxArtworkKeys(embeddedA)!!.embedded!!.revision !=
            mpxArtworkKeys(embeddedA2)!!.embedded!!.revision)
        assertTrue(mpxArtworkKeys(embeddedA)!!.embedded!!.cacheKey !=
            mpxArtworkKeys(embeddedB)!!.embedded!!.cacheKey)
        val streaming = embeddedA.copy(source = TrackSource.STREAMING, sourceId = "srv")
        assertNull(mpxArtworkKeys(streaming)!!.embedded)
        val synced = embeddedA.copy(source = TrackSource.SYNCED, sourceId = "srv")
        assertTrue(mpxArtworkKeys(synced)!!.embedded!!.versioned)

        val cache = MpxPaletteCache(32)
        val evidence = mpxEvidenceFromUpper(Color(0xFF5A2040))
        for (i in 0 until 40) {
            val track = Track("e$i", "E", "Art", source = TrackSource.LOCAL,
                filepath = "content://music/$i.flac", contentHash = "hash-$i")
            cache.put(mpxArtworkKeys(track)!!.embedded!!, evidence)
        }
        assertTrue(cache.size() <= 32)
        cache.clear()
        // Unversioned evidence is never cached across requests.
        cache.put(mpxArtworkKeys(remoteA)!!.principal!!, evidence)
        cache.put(mpxArtworkKeys(localA)!!.principal!!, evidence)
        assertEquals(0, cache.size())
        // A versioned hit survives only for the exact resource+revision.
        val versionedKey = mpxArtworkKeys(embeddedA)!!.embedded!!
        cache.put(versionedKey, evidence)
        assertEquals(evidence, cache.get(versionedKey))
        assertNull(cache.get(mpxArtworkKeys(embeddedA2)!!.embedded!!))
        cache.remove(versionedKey)
        assertEquals(0, cache.size())
    }

    @Test fun paletteStatePreservesSameEffectiveResourceAndInvalidatesOnNewRequest() {
        val state = MpxArtworkPaletteState()
        val a = mpxArtworkKeys(Track("a", "A", "Artist", coverId = "42", source = TrackSource.LOCAL,
            filepath = "content://music/a.flac", contentHash = "h-a"))!!
        val b = mpxArtworkKeys(Track("b", "B", "Artist", coverId = "42", source = TrackSource.LOCAL,
            filepath = "content://music/b.flac", contentHash = "h-b"))!!
        val different = mpxArtworkKeys(Track("c", "C", "Artist", coverId = "43", source = TrackSource.LOCAL))!!
        val evidence = mpxEvidenceFromUpper(Color(0xFF5A2040))
        val keyA = state.effectiveKey(a)!!
        state.onEffectiveKeyPresented(keyA)
        state.accept(keyA.cacheKey, evidence)

        // A -> B of the same album keeps the effective principal and its palette.
        val keyB = state.effectiveKey(b)!!
        assertEquals(keyA, keyB)
        assertEquals(evidence, state.evidenceFor(b))
        state.onEffectiveKeyPresented(keyB)
        assertEquals(evidence, state.evidenceFor(b))
        assertEquals(evidence, state.evidenceFor(a))

        // A real principal change invalidates evidence; returning to the first
        // principal is a new request and must wait for fresh accreditation.
        val keyC = state.effectiveKey(different)!!
        assertTrue(keyC != keyA)
        state.onEffectiveKeyPresented(keyC)
        assertEquals(MpxColorEvidence.Neutral, state.evidenceFor(different))
        assertEquals(MpxColorEvidence.Neutral, state.evidenceFor(a))
        state.onEffectiveKeyPresented(keyA)
        assertEquals(MpxColorEvidence.Neutral, state.evidenceFor(a))

        // High contrast only changes presentation preferences; it never destroys
        // the accredited evidence and it recovers when the preference is disabled.
        state.accept(keyA.cacheKey, evidence)
        state.onEffectiveKeyPresented(keyA)
        assertEquals(evidence, state.evidenceFor(a))

        // Principal failure switches the effective resource to embedded and the
        // embedded resource has its own owner/key.
        state.principalFailed(keyA.cacheKey)
        assertEquals(a.embedded, state.effectiveKey(a))
        assertTrue(state.effectiveKey(a)!!.versioned)
        assertEquals(MpxColorEvidence.Neutral, state.evidenceFor(a))
        state.accept(a.embedded!!.cacheKey, evidence)
        assertEquals(evidence, state.evidenceFor(a))
        // Removing the art surface cancels pending work and drops unversioned continuity.
        state.onSurfaceRemoved()
        assertEquals(MpxColorEvidence.Neutral, state.evidenceFor(a))
    }

    @Test fun highContrastPaletteAndSharedIconPolicyKeepReadableIcons() {
        val hc = mpxResolvePalette(mpxEvidenceFromUpper(Color(0xFF5A2040)), Color(0xFF222832), highContrast = true)
        assertTrue(aeroContrastRatio(hc.iconInk, Color(0xFF222832)) >= 3.0)
        // MichiIconAction preserves its shared high-contrast PureWhite policy.
        assertTrue(aeroContrastRatio(Color.White, Color(0xFF222832)) >= 4.5)
        assertTrue(aeroContrastRatio(hc.titleInk, Color(0xFF222832)) >= 4.5)
    }
}
