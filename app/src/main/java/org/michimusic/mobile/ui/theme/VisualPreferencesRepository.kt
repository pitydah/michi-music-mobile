package org.michimusic.mobile.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VisualPreferences(
    val highContrast: Boolean = false,
    val reducedMotion: Boolean = false,
    val hapticsEnabled: Boolean = true,
    // UI5: defaults match the existing Aero appearance exactly.
    val appearanceProfile: AeroAppearanceProfile = AeroAppearanceProfile.EQUILIBRADO,
    val microtexturesEnabled: Boolean = true,
    val seekerStyle: AeroSeekerStyle = AeroSeekerStyle.ORIGINAL,
    val coverFlowReflection: AeroCoverFlowReflection = AeroCoverFlowReflection.NORMAL,
    val nowPlayingBackgroundMode: AeroNowPlayingBackgroundMode =
        AeroNowPlayingBackgroundMode.ANIMATED,
    val nowPlayingBackgroundIntensity: AeroNowPlayingBackgroundIntensity =
        AeroNowPlayingBackgroundIntensity.BALANCED,
    val nowPlayingBackgroundSpeed: AeroNowPlayingBackgroundSpeed =
        AeroNowPlayingBackgroundSpeed.NORMAL,
)

/**
 * Visual preferences live in SharedPreferences, which is disk. Reading them in the
 * constructor made every cold start touch the disk from the main thread while Compose
 * built the theme, and StrictMode flagged it on each launch.
 *
 * Construction is now pure: the flow starts with the deterministic defaults and [start]
 * loads the stored values on an injected dispatcher. [ready] lets the caller hold the
 * first frame until the stored theme arrives, so the app never flashes the wrong theme.
 */
class VisualPreferencesRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext: Context = context.applicationContext

    // Lazy so construction never opens the preferences file.
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences("michi_settings", Context.MODE_PRIVATE)
    }

    private val _preferences = MutableStateFlow(VisualPreferences())
    val preferences: StateFlow<VisualPreferences> = _preferences.asStateFlow()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val started = AtomicBoolean(false)
    // A slow IO read triggered by an older setter/external edit must never
    // overwrite a newer in-memory interaction. Each local mutation advances it.
    private val mutationRevision = AtomicLong(0L)

    @Volatile
    private var owner: CoroutineScope? = null

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "high_contrast" || key == "reduced_motion" || key == "haptics_enabled" ||
            key == "aero_appearance_profile" || key == "aero_microtextures_enabled" ||
            key == "aero_seeker_style" || key == "aero_coverflow_reflection" ||
            key == "aero_now_playing_background_mode" ||
            key == "aero_now_playing_background_intensity" ||
            key == "aero_now_playing_background_speed"
        ) {
            // The listener fires on the thread that committed, which can be the UI thread:
            // reading the file again has to happen on IO.
            val requestRevision = mutationRevision.get()
            owner?.launch {
                val updated = readFromStorage()
                if (updated != null && mutationRevision.get() == requestRevision) {
                    _preferences.value = updated
                }
            }
        }
    }

    /** Idempotent. The owner decides when the stored values are worth reading. */
    fun start(scope: CoroutineScope) {
        if (!started.compareAndSet(false, true)) return
        owner = scope
        scope.launch {
            val requestRevision = mutationRevision.get()
            val stored = readFromStorage()
            if (stored != null && mutationRevision.get() == requestRevision) {
                _preferences.value = stored
            }
            _ready.value = true
            runCatching { prefs.registerOnSharedPreferenceChangeListener(listener) }
        }
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        owner = null
        runCatching { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun readBoolean(key: String, default: Boolean): Boolean =
        runCatching { prefs.getBoolean(key, default) }.getOrDefault(default)

    private fun readString(key: String): String? =
        runCatching { prefs.getString(key, null) }.getOrNull()

    private suspend fun readFromStorage(): VisualPreferences? = withContext(ioDispatcher) {
        runCatching {
            // Every key is isolated: a wrong type or future enum value can never
            // invalidate the other valid preferences in the same file.
            val profile = runCatching {
                val raw = readString("aero_appearance_profile")
                AeroAppearanceProfile.entries.firstOrNull { it.name == raw }
                    ?: AeroAppearanceProfile.EQUILIBRADO
            }.getOrDefault(AeroAppearanceProfile.EQUILIBRADO)
            val seekerStyle = savedAeroSeekerStyle(readString("aero_seeker_style"))
            val coverFlowReflection =
                savedAeroCoverFlowReflection(readString("aero_coverflow_reflection"))
            val mode = savedAeroNowPlayingBackgroundMode(
                readString("aero_now_playing_background_mode"),
            )
            val intensity = savedAeroNowPlayingBackgroundIntensity(
                readString("aero_now_playing_background_intensity"),
            )
            val speed = savedAeroNowPlayingBackgroundSpeed(
                readString("aero_now_playing_background_speed"),
            )
            VisualPreferences(
                highContrast = readBoolean("high_contrast", false),
                reducedMotion = readBoolean("reduced_motion", false),
                hapticsEnabled = readBoolean("haptics_enabled", true),
                appearanceProfile = profile,
                microtexturesEnabled = readBoolean("aero_microtextures_enabled", true),
                seekerStyle = seekerStyle,
                coverFlowReflection = coverFlowReflection,
                nowPlayingBackgroundMode = mode,
                nowPlayingBackgroundIntensity = intensity,
                nowPlayingBackgroundSpeed = speed,
            )
        }.getOrNull()
    }

    private fun commit(update: (VisualPreferences) -> VisualPreferences, write: () -> Unit) {
        mutationRevision.incrementAndGet()
        _preferences.value = update(_preferences.value)
        write()
    }

    fun setHighContrast(enabled: Boolean) = commit(
        { it.copy(highContrast = enabled) },
    ) {
        // apply() writes asynchronously; the in-memory value above is what the UI reads.
        prefs.edit { putBoolean("high_contrast", enabled) }
    }

    fun setReducedMotion(enabled: Boolean) = commit(
        { it.copy(reducedMotion = enabled) },
    ) {
        prefs.edit { putBoolean("reduced_motion", enabled) }
    }

    fun setHapticsEnabled(enabled: Boolean) = commit(
        { it.copy(hapticsEnabled = enabled) },
    ) {
        prefs.edit { putBoolean("haptics_enabled", enabled) }
    }

    /** Reuses the single michi_settings store and its existing in-memory flow. */
    fun setAppearanceProfile(profile: AeroAppearanceProfile) = commit(
        { it.copy(appearanceProfile = profile) },
    ) {
        prefs.edit { putString("aero_appearance_profile", profile.name) }
    }

    fun setMicrotexturesEnabled(enabled: Boolean) = commit(
        { it.copy(microtexturesEnabled = enabled) },
    ) {
        prefs.edit { putBoolean("aero_microtextures_enabled", enabled) }
    }

    /** The existing StateFlow drives Now Playing without synchronous reads in Compose. */
    fun setSeekerStyle(style: AeroSeekerStyle) = commit(
        { it.copy(seekerStyle = style) },
    ) {
        prefs.edit { putString("aero_seeker_style", style.name) }
    }

    fun setCoverFlowReflection(mode: AeroCoverFlowReflection) = commit(
        { it.copy(coverFlowReflection = mode) },
    ) {
        prefs.edit { putString("aero_coverflow_reflection", mode.name) }
    }

    fun setNowPlayingBackgroundMode(mode: AeroNowPlayingBackgroundMode) = commit(
        { it.copy(nowPlayingBackgroundMode = mode) },
    ) {
        prefs.edit { putString("aero_now_playing_background_mode", mode.name) }
    }

    fun setNowPlayingBackgroundIntensity(intensity: AeroNowPlayingBackgroundIntensity) = commit(
        { it.copy(nowPlayingBackgroundIntensity = intensity) },
    ) {
        prefs.edit { putString("aero_now_playing_background_intensity", intensity.name) }
    }

    fun setNowPlayingBackgroundSpeed(speed: AeroNowPlayingBackgroundSpeed) = commit(
        { it.copy(nowPlayingBackgroundSpeed = speed) },
    ) {
        prefs.edit { putString("aero_now_playing_background_speed", speed.name) }
    }

    /** Atomic visual reset; contrast, reduced motion and haptics are NOT modified. */
    fun resetAppearance() {
        commit(
            {
                it.copy(
                    appearanceProfile = AeroAppearanceProfile.EQUILIBRADO,
                    microtexturesEnabled = true,
                    seekerStyle = AeroSeekerStyle.ORIGINAL,
                    coverFlowReflection = AeroCoverFlowReflection.NORMAL,
                    nowPlayingBackgroundMode = AeroNowPlayingBackgroundMode.ANIMATED,
                    nowPlayingBackgroundIntensity = AeroNowPlayingBackgroundIntensity.BALANCED,
                    nowPlayingBackgroundSpeed = AeroNowPlayingBackgroundSpeed.NORMAL,
                )
            },
        ) {
            prefs.edit {
                putString("aero_appearance_profile", AeroAppearanceProfile.EQUILIBRADO.name)
                putBoolean("aero_microtextures_enabled", true)
                putString("aero_seeker_style", AeroSeekerStyle.ORIGINAL.name)
                putString("aero_coverflow_reflection", AeroCoverFlowReflection.NORMAL.name)
                putString("aero_now_playing_background_mode",
                    AeroNowPlayingBackgroundMode.ANIMATED.name)
                putString("aero_now_playing_background_intensity",
                    AeroNowPlayingBackgroundIntensity.BALANCED.name)
                putString("aero_now_playing_background_speed",
                    AeroNowPlayingBackgroundSpeed.NORMAL.name)
            }
        }
    }
}
