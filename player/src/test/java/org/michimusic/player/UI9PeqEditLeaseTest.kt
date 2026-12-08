package org.michimusic.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UI9PeqEditLeaseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences("michi_headphone_profiles_v1", Context.MODE_PRIVATE)
    private fun fresh(): HeadphoneProfileStore {
        prefs.edit().clear().commit()
        return HeadphoneProfileStore(context)
    }
    private fun lease(store: HeadphoneProfileStore, index: Int = 0) =
        store.beginBandEdit(store.state.value.editRevision, index)

    @Test fun interleavedFieldsPreserveLatestBandAndOtherBands() {
        val store = fresh()
        val a = lease(store)
        val b = lease(store)
        val other = store.state.value.bands[1]
        assertTrue(a.edit(UI9PeqField.GAIN, 4f))
        assertTrue(b.edit(UI9PeqField.FREQUENCY, 90f))
        assertTrue(a.edit(UI9PeqField.Q, 2f))
        assertEquals(PeqBand(90f, 4f, 2f), store.state.value.bands[0])
        assertEquals(other, store.state.value.bands[1])
        assertEquals("Custom", store.state.value.preset)
    }

    @Test fun liveEditsAreNotPersistedUntilFinishAndDuplicateFinishIsInert() {
        val store = fresh()
        val editor = lease(store)
        val original = store.state.value.bands[0]
        assertTrue(editor.edit(UI9PeqField.GAIN, 2f))
        assertTrue(editor.edit(UI9PeqField.GAIN, 5f))
        assertEquals(original, HeadphoneProfileStore(context).state.value.bands[0])
        assertTrue(editor.finish())
        assertFalse(editor.finish())
        assertEquals(5f, HeadphoneProfileStore(context).state.value.bands[0].gainDb, 0f)
    }

    @Test fun closeRetainsLastLiveValueAndRejectsLaterEvents() {
        val store = fresh()
        val editor = lease(store, 5)
        assertTrue(editor.edit(UI9PeqField.Q, 2.5f))
        editor.close()
        assertFalse(editor.edit(UI9PeqField.Q, 7f))
        assertFalse(editor.finish())
        assertEquals(2.5f, HeadphoneProfileStore(context).state.value.bands[5].q, 0f)
    }

    @Test fun profileReplacementIncludingSamePresetInvalidatesOldEditsAndFinish() {
        val store = fresh()
        val editor = lease(store)
        assertTrue(editor.edit(UI9PeqField.GAIN, 7f))
        store.selectPreset("Warm")
        store.selectPreset("Neutral")
        assertFalse(editor.edit(UI9PeqField.GAIN, 9f))
        assertFalse(editor.finish())
        editor.close()
        assertEquals(defaultPeqBands(), store.state.value.bands)
        assertEquals(defaultPeqBands(), HeadphoneProfileStore(context).state.value.bands)
    }

    @Test fun savedProfileReplacementInvalidatesPreviousEditor() {
        val store = fresh()
        store.rename("Saved UI9")
        store.saveNamedProfile()
        val editor = lease(store)
        assertTrue(editor.edit(UI9PeqField.GAIN, 6f))
        store.loadNamedProfile("Saved UI9")
        assertFalse(editor.edit(UI9PeqField.GAIN, 10f))
        editor.close()
        assertEquals(defaultPeqBands(), HeadphoneProfileStore(context).state.value.bands)
    }

    @Test fun routeOptInPreservesLatestValuesButInvalidatesOldLease() {
        val store = fresh()
        val editor = lease(store)
        assertTrue(editor.edit(UI9PeqField.Q, 3f))
        store.selectRoute(17, 123L)
        assertFalse(editor.edit(UI9PeqField.Q, 4f))
        assertFalse(editor.finish())
        assertEquals(3f, HeadphoneProfileStore(context).state.value.bands[0].q, 0f)
        assertEquals(17, store.state.value.selectedRouteId)
        assertEquals(null, HeadphoneProfileStore(context).state.value.selectedRouteId)
    }

    @Test fun invalidBandAndNonFiniteValuesDoNotMutateOrPersist() {
        val store = fresh()
        val editor = lease(store)
        val before = store.state.value
        assertFalse(editor.edit(UI9PeqField.GAIN, Float.NaN))
        assertFalse(editor.edit(UI9PeqField.Q, Float.POSITIVE_INFINITY))
        assertFalse(lease(store, -1).edit(UI9PeqField.GAIN, 2f))
        assertFalse(lease(store, 6).edit(UI9PeqField.GAIN, 2f))
        assertFalse(editor.finish())
        assertEquals(before, store.state.value)
        assertEquals(null, prefs.getString("profile_v2", null))
    }

    @Test fun fieldsRespectBoundsAndUnchangedValuesDoNotDirty() {
        val store = fresh()
        val editor = lease(store)
        assertFalse(editor.edit(UI9PeqField.GAIN, 0f))
        assertFalse(editor.finish())
        assertTrue(editor.edit(UI9PeqField.FREQUENCY, 25_000f))
        assertTrue(editor.edit(UI9PeqField.GAIN, -20f))
        assertTrue(editor.edit(UI9PeqField.Q, 0.1f))
        assertEquals(PeqBand(20_000f, -12f, 0.3f), store.state.value.bands[0])
    }

    @Test fun malformedLegacySnapshotCannotBeRepairedByDragRenameOrPersist() {
        prefs.edit().clear().putString("profile_v2", "2|true|Neutral|invalid").commit()
        val store = HeadphoneProfileStore(context)
        assertTrue(store.state.value.legacyBandsTruncated)
        assertFalse(lease(store).edit(UI9PeqField.GAIN, 5f))
        store.rename("Legacy")
        store.persistCurrent()
        store.enable(true)
        assertTrue(store.state.value.legacyBandsTruncated)
        assertFalse(store.state.value.enabled)
        assertEquals("2|true|Neutral|invalid", prefs.getString("profile_v2", null))
        store.selectPreset("Neutral")
        assertTrue(lease(store).edit(UI9PeqField.GAIN, 5f))
    }

    @Test fun legacyFourBandBankRemainsDisabledUntilExplicitReplacement() {
        prefs.edit().clear().putBoolean("enabled", true)
            .putString("bands", "60,0,1;180,0,1;800,0,1;2400,0,1").commit()
        val store = HeadphoneProfileStore(context)
        assertTrue(store.state.value.legacyBandsTruncated)
        assertFalse(store.state.value.enabled)
        assertFalse(lease(store).edit(UI9PeqField.GAIN, 2f))
        assertEquals(4, store.state.value.bands.size)
    }
}
