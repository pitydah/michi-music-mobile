package org.michimusic.player

import android.content.Context
import android.media.AudioDeviceInfo
import org.michimusic.core.models.AudioProcessingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.michimusic.player.wave2.Wave2FilterKind
import org.michimusic.player.wave2.Wave2FilterBand
import kotlin.math.log10
import kotlin.math.sqrt
import java.util.concurrent.atomic.AtomicLong

private val headphoneProfileWriteSequence = AtomicLong(0L)

/** The label is user-supplied. No passive headphone model is auto-detected through USB. */
const val MICHI_PEQ_BAND_COUNT = 6 // legacy preset size; do not reinterpret six-band snapshots
const val MICHI_PEQ_MAX_BAND_COUNT = 16

private fun isCompletePeqBank(bands: List<PeqBand>) =
    bands.size in MICHI_PEQ_BAND_COUNT..MICHI_PEQ_MAX_BAND_COUNT

data class PeqBand(val frequencyHz: Float, val gainDb: Float, val q: Float,
    val kind: Wave2FilterKind = Wave2FilterKind.PEAK) {
    fun toOracleBand(id: String = "peq") = Wave2FilterBand(id, kind, frequencyHz.toDouble(), gainDb.toDouble(), q.toDouble())
    fun safe() = PeqBand(
        frequencyHz.takeIf(Float::isFinite)?.coerceIn(20f, 20_000f) ?: 1000f,
        gainDb.takeIf(Float::isFinite)?.coerceIn(-12f, 12f) ?: 0f,
        q.takeIf(Float::isFinite)?.coerceIn(0.3f, 8f) ?: 1f,
        kind,
    )
}

data class HeadphoneProfileState(
    val enabled: Boolean = false,
    val headphoneName: String = "Mis auriculares",
    val preset: String = "Neutral",
    val bands: List<PeqBand> = defaultPeqBands(),
    /** Deliberately scoped to the selected Android route; never a USB hardware identity. */
    val selectedRouteId: Int? = null,
    /** Observed route fingerprint at explicit opt-in; ephemeral, never persisted. */
    val selectedObservedAtMs: Long? = null,
    /** Legacy R5 could silently truncate six filters to three. Inform the user without fabricating the missing bands. */
    val legacyBandsTruncated: Boolean = false,
    /** In-memory edit authority, never serialized or used to authorize DSP output. */
    val editRevision: Long = 0L,
    /** Opt-in appended for source/binary call-site compatibility; requires confirmed personal route. */
    val crossfeedEnabled: Boolean = false,
    val crossfeedAmount: Float = 0.15f, // 0..0.30; defaults to safe, reversible personal mix
    val requestedPreampDb: Float = 0f,
    val opraCredit: HeadphoneOpraCredit? = null,
    // Process-local identity: never persisted or inferred from profile names/content hashes.
    val processingWriteRevision: Long = 0L,
    val committedProcessingWriteRevision: Long = 0L,
    val tpdfEnabled: Boolean = false, // explicit local DSP quantization opt-in
    val localDspWriteRevision: Long = 0L, // separate from PEQ filter-bank identity
    val transientProtectionEnabled: Boolean = false, // opt-in induced L1 PEQ reserve
    val srcTargetHz: Int = 0, // 0 = native, explicit software resampling on next negotiated sink
)

fun defaultPeqBands() = listOf(
    PeqBand(60f, 0f, 0.8f), PeqBand(180f, 0f, 0.8f), PeqBand(800f, 0f, 1f),
    PeqBand(2400f, 0f, 1f), PeqBand(6500f, 0f, 1f), PeqBand(12000f, 0f, 1f),
)

/** These are listening preferences, not measured headphone frequency-response correction. */
fun peqPresetBands(preset: String): List<PeqBand> = when (preset) {
    "Warm" -> listOf(PeqBand(60f, 1f, 0.7f), PeqBand(180f, 1.5f, 0.75f), PeqBand(800f, 0f, 1f),
        PeqBand(2400f, -0.5f, 1f), PeqBand(6500f, -1f, 1f), PeqBand(12000f, 0f, 1f))
    "Voice" -> listOf(PeqBand(60f, -0.8f, 0.9f), PeqBand(180f, -0.5f, 0.9f), PeqBand(800f, 0f, 1f),
        PeqBand(2400f, 1.5f, 0.9f), PeqBand(6500f, 0.5f, 1f), PeqBand(12000f, 0f, 1f))
    else -> defaultPeqBands()
}

/** A disconnected/merely requested route must NEVER apply personal EQ to the phone speaker. */
fun headphonePeqEligible(config: HeadphoneProfileState, route: AudioRouteStatus?, mode: AudioProcessingMode): Boolean {
    if (!config.enabled || config.legacyBandsTruncated || !isCompletePeqBank(config.bands) ||
        mode != AudioProcessingMode.DSP) return false
    val device = (route as? AudioRouteStatus.Confirmed)?.device ?: return false
    if (config.selectedRouteId != device.androidDeviceId ||
        config.selectedObservedAtMs != route.observedAtMs) return false
    return device.androidType in setOf(
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    )
}

/**
 * ST-R04: Crossfeed depends on DSP mode, confirmed personal route, and its own opt-in,
 * NOT on whether the personal PEQ filter bank is enabled.
 */
fun crossfeedEligible(config: HeadphoneProfileState, route: AudioRouteStatus?, mode: AudioProcessingMode): Boolean {
    if (!config.crossfeedEnabled || !config.crossfeedAmount.isFinite() ||
        config.crossfeedAmount <= 0f || mode != AudioProcessingMode.DSP) return false
    val device = (route as? AudioRouteStatus.Confirmed)?.device ?: return false
    if (config.selectedRouteId != device.androidDeviceId ||
        config.selectedObservedAtMs != route.observedAtMs) return false
    return device.androidType in setOf(
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    )
}

/**
 * Whether the Headphone Studio switch may be operated right now.
 *
 * Turning the profile off must always be possible: an enabled profile has to be
 * switchable even while the headset is unplugged, otherwise the only way to
 * disable it would be to plug the headset back in.
 */
fun headphoneSwitchEnabled(
    config: HeadphoneProfileState,
    mode: AudioProcessingMode,
    legacyBandsTruncated: Boolean,
    hasHeadphone: Boolean,
): Boolean = config.enabled ||
    (hasHeadphone && mode == AudioProcessingMode.DSP && !legacyBandsTruncated)

/** Conservative frequency-domain boost bound, not a transient/true-peak guarantee.
 * For shelves with Q > 1/sqrt(2), reducing the squared damping term by r=(Q0/Q)^2
 * can increase the squared response by at most 1/r relative to the monotonic shelf.
 * Thus add 20*log10(Q/Q0) even for a cut. Do not cap the sum at 192 dB for shelves.
 */
fun peqHeadroomDb(bands: List<PeqBand>): Float = bands.sumOf { raw ->
    val b = raw.safe()
    val resonance = if (b.kind != Wave2FilterKind.PEAK && b.gainDb != 0f)
        20.0 * log10((b.q.toDouble() * sqrt(2.0)).coerceAtLeast(1.0)) else 0.0
    b.gainDb.coerceAtLeast(0f).toDouble() + resonance
}.toFloat()

/** Apply the more conservative attenuation, not the sum (avoid double-attenuating OPRA preamp).
 * Positive requested preamp remains visible but is not applied above unity.
 */
fun peqEffectiveHeadroomDb(bands: List<PeqBand>, requestedPreampDb: Float): Float =
    maxOf(peqHeadroomDb(bands), -(requestedPreampDb.takeIf { it.isFinite() && it in -30f..12f } ?: 0f))

class HeadphoneProfileStore(context: Context) {
    companion object { val SRC_RATES = setOf(0, 44100, 48000, 88200, 96000, 176400, 192000) }
    private val prefs = context.getSharedPreferences("michi_headphone_profiles_v1", Context.MODE_PRIVATE)
    private val _savedProfiles = MutableStateFlow(prefs.getStringSet("saved_profiles", emptySet()).orEmpty().sorted())
    val savedProfiles: StateFlow<List<String>> = _savedProfiles.asStateFlow()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<HeadphoneProfileState> = _state.asStateFlow()

    private fun decodeBands(value: String?, typed: Boolean = false): List<PeqBand>? {
        if (value.isNullOrBlank() || value.length > 4096) return null
        val rows = value.split(';')
        if (rows.size !in 3..MICHI_PEQ_MAX_BAND_COUNT) return null
        return rows.map { row ->
            val tokens = row.split(',')
            if (tokens.size != (if (typed) 4 else 3)) return null
            val frequency = tokens[0].toFloatOrNull()?.takeIf(Float::isFinite) ?: return null
            val gain = tokens[1].toFloatOrNull()?.takeIf(Float::isFinite) ?: return null
            val q = tokens[2].toFloatOrNull()?.takeIf(Float::isFinite) ?: return null
            val kind = if (typed) Wave2FilterKind.values().firstOrNull { it.name == tokens[3] } ?: return null
                else Wave2FilterKind.PEAK
            val band = PeqBand(frequency, gain, q, kind)
            if (typed && band.safe() != band) return null
            band.safe()
        }
    }

    private fun encodeBands(bands: List<PeqBand>, typed: Boolean = false): String =
        bands.joinToString(";") { "${it.frequencyHz},${it.gainDb},${it.q}" + if (typed) ",${it.kind.name}" else "" }

    private data class TypedSnapshot(val enabled: Boolean, val preset: String, val bands: List<PeqBand>,
        val preamp: Float, val credit: HeadphoneOpraCredit?)

    private fun decodeTyped(raw: String): TypedSnapshot? {
        if (raw.length > 10000) return null
        val f = raw.split('|', limit = 6)
        if (f.size != 6 || f[0] != "4" || f[1] !in setOf("true", "false") ||
            f[2] !in setOf("Neutral", "Warm", "Voice", "Custom")) return null
        val preamp = f[3].toFloatOrNull()?.takeIf { it.isFinite() && it in -30f..12f } ?: return null
        val credit = if (f[4] == "-") null else HeadphoneOpraCredit.decode(f[4]) ?: return null
        val bands = decodeBands(f[5], typed = true)?.takeIf(::isCompletePeqBank) ?: return null
        return TypedSnapshot(f[1] == "true", f[2], bands, preamp, credit)
    }

    private fun encodeTyped(s: HeadphoneProfileState): String =
        "4|${s.enabled}|${s.preset}|${s.requestedPreampDb}|${s.opraCredit?.encode() ?: "-"}|${encodeBands(s.bands, true)}"

    private fun load(): HeadphoneProfileState {
        val preset = prefs.getString("preset", "Neutral")?.takeIf {
            it in setOf("Neutral", "Warm", "Voice", "Custom")
        } ?: "Neutral"
        // A versioned snapshot takes precedence even when invalid. Never silently
        // fall back to an older active profile after corruption of a newer one.
        val v4 = prefs.getString("profile_v4", null)
        val typed = v4?.let(::decodeTyped)
        val v3 = prefs.getString("profile_v3", null)
        val v2 = prefs.getString("profile_v2", null)
        // A versioned snapshot takes precedence even when invalid. Never silently
        // fall back to an older active profile after corruption of a newer one.
        val raw = v3 ?: v2
        val expectedVersion = if (v3 != null) "3" else "2"
        val snapshot = raw?.split('|', limit = 4)?.takeIf {
            it.size == 4 && it[0] == expectedVersion && it[1] in setOf("true", "false")
        }
        val decoded = if (v4 != null) typed?.bands else if (raw != null) snapshot?.let { decodeBands(it[3]) }
            else decodeBands(prefs.getString("bands", null))
        // UI9 legacy compatibility: a v2/v1 snapshot without the full six-band bank
        // is incomplete and must stay disabled with an explicit explanation. v3/v4
        // snapshots support the extended 6..16 typed bank.
        val valid = decoded?.let {
            if (v4 != null || v3 != null) isCompletePeqBank(it) else it.size == MICHI_PEQ_BAND_COUNT
        } == true
        val stored = v4 != null || raw != null || prefs.getString("bands", null) != null
        val legacyTruncated = stored && !valid
        val revision = headphoneProfileWriteSequence.incrementAndGet()
        return HeadphoneProfileState(
            processingWriteRevision = revision,
            committedProcessingWriteRevision = revision,
            enabled = !legacyTruncated && if (v4 != null) typed?.enabled == true else if (raw != null) snapshot?.get(1) == "true"
                else prefs.getBoolean("enabled", false),
            crossfeedEnabled = prefs.getBoolean("wave2_crossfeed_enabled", false),
            tpdfEnabled = prefs.getBoolean("wave2_tpdf_enabled", false),
            transientProtectionEnabled = prefs.getBoolean("wave2_transient_protection", false),
            srcTargetHz = prefs.getString("wave2_src_rate", "0")?.toIntOrNull()?.takeIf { it in SRC_RATES } ?: 0,
            localDspWriteRevision = revision,
            crossfeedAmount = prefs.getFloat("wave2_crossfeed_amount", 0.15f)
                .takeIf(Float::isFinite)?.coerceIn(0f, 0.30f) ?: 0.15f,
            headphoneName = (prefs.getString("headphone", "Mis auriculares") ?: "Mis auriculares").take(80),
            requestedPreampDb = typed?.preamp ?: 0f,
            opraCredit = typed?.credit,
            preset = typed?.preset ?: snapshot?.get(2)?.takeIf { it in setOf("Neutral", "Warm", "Voice", "Custom") } ?: preset,
            bands = decoded ?: peqPresetBands(preset),
            selectedRouteId = null, // Android route IDs are ephemeral: always explicitly reconfirm.
            legacyBandsTruncated = legacyTruncated,
        )
    }

    private fun commit(next: HeadphoneProfileState, persist: Boolean = true) {
        // Never truncate an edited or saved profile. A partial legacy payload
        // remains disabled until the user deliberately chooses a complete preset.
        require(isCompletePeqBank(next.bands)) {
            "Incomplete PEQ profile: expected 6..16 bands, got ${next.bands.size}"
        }
        val previous = _state.value
        val normalized = next.copy(bands = next.bands.map(PeqBand::safe), legacyBandsTruncated = false)
        val changed = normalized.bands != previous.bands || normalized.enabled != previous.enabled ||
            normalized.requestedPreampDb != previous.requestedPreampDb || normalized.opraCredit != previous.opraCredit ||
            normalized.transientProtectionEnabled != previous.transientProtectionEnabled ||
            normalized.selectedRouteId != previous.selectedRouteId || normalized.selectedObservedAtMs != previous.selectedObservedAtMs ||
            normalized.legacyBandsTruncated != previous.legacyBandsTruncated
        val revision = if (changed) headphoneProfileWriteSequence.incrementAndGet() else previous.processingWriteRevision
        val localChanged = changed || normalized.crossfeedEnabled != previous.crossfeedEnabled ||
            normalized.crossfeedAmount != previous.crossfeedAmount || normalized.tpdfEnabled != previous.tpdfEnabled ||
            normalized.srcTargetHz != previous.srcTargetHz
        val localRevision = if (localChanged) headphoneProfileWriteSequence.incrementAndGet() else previous.localDspWriteRevision
        val safe = normalized.copy(processingWriteRevision = revision, localDspWriteRevision = localRevision,
            committedProcessingWriteRevision = if (persist) revision else previous.committedProcessingWriteRevision)
        if (persist) {
            val encoded = encodeBands(safe.bands)
            val snapshot = "3|${safe.enabled}|${safe.preset}|$encoded"
            val legacyCompatible = safe.opraCredit == null && safe.requestedPreampDb == 0f &&
                safe.bands.all { it.kind == Wave2FilterKind.PEAK }
            val editor = prefs.edit()
            // Only use v4 for typed/preamp/credited profiles. Ordinary peaking profiles retain v3 semantics.
            if (legacyCompatible) editor.remove("profile_v4").putString("profile_v3", snapshot)
            else editor.putString("profile_v4", encodeTyped(safe)).remove("profile_v3")
            editor
                .putBoolean("wave2_crossfeed_enabled", safe.crossfeedEnabled)
                .putBoolean("wave2_tpdf_enabled", safe.tpdfEnabled)
                .putString("wave2_src_rate", safe.srcTargetHz.toString())
                .putBoolean("wave2_transient_protection", safe.transientProtectionEnabled)
                .putFloat("wave2_crossfeed_amount", safe.crossfeedAmount)
                .putString("headphone", safe.headphoneName.take(80))
                .putString("preset", safe.preset)
            if (legacyCompatible && safe.bands.size == MICHI_PEQ_BAND_COUNT) {
                editor.putString("profile_v2", "2|${safe.enabled}|${safe.preset}|$encoded")
                    .putBoolean("enabled", safe.enabled).putString("bands", encoded)
            } else {
                // An old binary must not restore a stale or silently truncated active bank.
                editor.remove("profile_v2").remove("bands").putBoolean("enabled", false)
            }
            editor.apply()
        }
        _state.value = safe
    }


    private fun editable(state: HeadphoneProfileState): Boolean =
        !state.legacyBandsTruncated && isCompletePeqBank(state.bands)

    private fun canEditBank(): Boolean = editable(_state.value)

    /** A lease captures the displayed profile revision and band, not a copy of its values. */
    fun beginBandEdit(expectedRevision: Long, index: Int): UI9PeqEditLease = UI9PeqEditLease(
        editField = { field, value -> editBandField(expectedRevision, index, field, value) },
        persist = { persistBandEdits(expectedRevision) },
    )

    @Synchronized
    private fun editBandField(revision: Long, index: Int, field: UI9PeqField, value: Float): Boolean {
        val current = _state.value
        if (current.editRevision != revision || !editable(current) || index !in current.bands.indices) return false
        val previous = current.bands[index]
        val edited = ui9EditPeqField(previous, field, value) ?: return false
        if (edited == previous) return false
        // Read/modify/write under the same lock as profile replacement and persistence.
        commit(current.copy(preset = "Custom", bands = current.bands.toMutableList().apply {
            this[index] = edited
        }), persist = false)
        return true
    }

    @Synchronized
    private fun persistBandEdits(revision: Long): Boolean {
        val current = _state.value
        if (current.editRevision != revision || !editable(current)) return false
        commit(current)
        return true
    }

    /** Explicit expansion: append a neutral filter, preserving all existing settings and route consent. */
    fun addPeqBand() {
        val current = _state.value
        if (!canEditBank() || current.bands.size >= MICHI_PEQ_MAX_BAND_COUNT) return
        commit(current.copy(preset = "Custom", opraCredit = current.opraCredit?.copy(modified = true), bands = current.bands + PeqBand(1000f, 0f, 1f)))
    }

    /** Remove only a user-selected filter; keep the original six-band editor minimum. */
    fun removePeqBand(index: Int) {
        val current = _state.value
        if (!canEditBank() || current.bands.size <= MICHI_PEQ_BAND_COUNT || index !in current.bands.indices) return
        commit(current.copy(preset = "Custom", opraCredit = current.opraCredit?.copy(modified = true), bands = current.bands.filterIndexed { i, _ -> i != index }))
    }

    /** Enabled state requires an explicit route selection on every new USB enumeration. */
    @Synchronized
    fun selectRoute(id: Int?, observedAtMs: Long? = null) {
        // A reconnected DAC can reuse an Android integer ID. Only a currently confirmed
        // observation explicitly chosen by the user authorizes the personal profile.
        val current = _state.value
        if (!editable(current)) return
        commit(current.copy(selectedRouteId = id, selectedObservedAtMs = observedAtMs,
            enabled = id != null && observedAtMs != null, editRevision = current.editRevision + 1L))
    }
    @Synchronized
    fun enable(enabled: Boolean) {
        val current = _state.value
        if (editable(current)) commit(current.copy(enabled = enabled, editRevision = current.editRevision + 1L))
    }
    /** Persist user intent without claiming the DSP is active on an unconfirmed route. */
    fun setCrossfeedEnabled(enabled: Boolean) {
        if (canEditBank()) {
            commit(_state.value.copy(crossfeedEnabled = enabled))
        }
    }
    fun setTransientProtection(enabled: Boolean) {
        if (canEditBank()) commit(_state.value.copy(transientProtectionEnabled = enabled))
    }
    fun setSrcTargetHz(rate: Int) {
        if (rate in SRC_RATES && canEditBank()) commit(_state.value.copy(srcTargetHz = rate))
    }
    fun setTpdfEnabled(enabled: Boolean) {
        if (canEditBank()) commit(_state.value.copy(tpdfEnabled = enabled))
    }
    /** Live slider updates are in memory; persistence occurs on gesture completion. */
    fun setCrossfeedAmount(amount: Float, persist: Boolean = false) {
        if (amount.isFinite() && canEditBank()) {
            commit(_state.value.copy(crossfeedAmount = amount.coerceIn(0f, 0.30f)), persist)
        }
    }
    @Synchronized
    fun rename(name: String) {
        val fixed = name.trim().take(80).ifEmpty { "Mis auriculares" }
        val current = _state.value
        if (editable(current)) commit(current.copy(headphoneName = fixed))
        else _state.value = current.copy(headphoneName = fixed)
    }
    @Synchronized
    fun selectPreset(preset: String) {
        if (preset !in setOf("Neutral", "Warm", "Voice")) return
        val current = _state.value
        commit(current.copy(preset = preset, bands = peqPresetBands(preset), editRevision = current.editRevision + 1L,
            requestedPreampDb = 0f, opraCredit = null))
    }
    /** Compatibility entry point for whole-band replacements, not slider updates. */
    @Synchronized
    fun editBand(index: Int, band: PeqBand, persist: Boolean = false) {
        val current = _state.value
        if (!editable(current) || index !in current.bands.indices) return
        commit(current.copy(preset = "Custom", editRevision = current.editRevision + 1L,
            opraCredit = current.opraCredit?.copy(modified = true),
            bands = current.bands.toMutableList().apply { this[index] = band.safe() }), persist)
    }

    /** User confirmation imports a whole profile but never inherits consent from the previous profile. */
    fun importOpraProfile(record: org.michimusic.player.wave2.OpraEqProfileRecord, productName: String): Boolean {
        val imported = prepareHeadphoneOpraImport(record, productName) ?: return false
        commit(_state.value.copy(enabled = false, selectedRouteId = null, selectedObservedAtMs = null,
            headphoneName = imported.credit.productName.take(80), preset = "Custom", bands = imported.bands,
            requestedPreampDb = imported.requestedPreampDb, opraCredit = imported.credit))
        return true
    }

    @Synchronized
    fun persistCurrent() {
        if (editable(_state.value)) commit(_state.value)
    }

    /** Model names are user-entered; no claim of measured correction. */
    @Synchronized
    fun saveNamedProfile() {
        val name = _state.value.headphoneName.trim().take(80)
            .replace('|', '_').replace(';', '_').replace(',', '_')
        if (name.isEmpty() || !editable(_state.value)) return
        val names = (_savedProfiles.value + name).distinct().take(20)
        val current = _state.value
        val editor = prefs.edit().putStringSet("saved_profiles", names.toSet())
        if (current.opraCredit == null && current.requestedPreampDb == 0f && current.bands.all { it.kind == Wave2FilterKind.PEAK })
            editor.remove("named_v4_$name").putString("named_$name", encodeBands(current.bands))
        else editor.putString("named_v4_$name", encodeTyped(current)).remove("named_$name")
        editor.apply()
        _savedProfiles.value = names.sorted()
    }

    @Synchronized
    fun loadNamedProfile(name: String) {
        if (name !in _savedProfiles.value) return
        val rawV4 = prefs.getString("named_v4_$name", null)
        if (rawV4 != null) {
            val typed = decodeTyped(rawV4) ?: return
            commit(_state.value.copy(enabled = false, selectedRouteId = null, selectedObservedAtMs = null,
                headphoneName = name, preset = "Custom", bands = typed.bands, requestedPreampDb = typed.preamp,
                opraCredit = typed.credit, editRevision = _state.value.editRevision + 1L))
            return
        }
        val bands = decodeBands(prefs.getString("named_$name", null))
            ?.takeIf(::isCompletePeqBank) ?: return
        val current = _state.value
        commit(current.copy(headphoneName = name, preset = "Custom", bands = bands,
            editRevision = current.editRevision + 1L, requestedPreampDb = 0f, opraCredit = null))
    }
}
