package org.michimusic.mobile.ui.theme

/** User-selected ambient background for Now Playing. */
enum class AeroNowPlayingBackgroundMode {
    OBSIDIAN,
    STATIC,
    ANIMATED;

    val label: String
        get() = when (this) {
            OBSIDIAN -> "Obsidiana"
            STATIC -> "Estático"
            ANIMATED -> "Animado"
        }
}

/** Chromatic presence of the ambient mesh. Surface finishes stay in AeroAppearanceProfile. */
enum class AeroNowPlayingBackgroundIntensity {
    SUBTLE,
    BALANCED,
    VIVID;

    val label: String
        get() = when (this) {
            SUBTLE -> "Sutil"
            BALANCED -> "Equilibrada"
            VIVID -> "Intensa"
        }
}

/** Phase drift period. It never changes playback tempo or the 30 Hz draw limit. */
enum class AeroNowPlayingBackgroundSpeed(val periodMs: Long) {
    SLOW(24_000L),
    NORMAL(16_000L),
    FAST(10_000L);

    val label: String
        get() = when (this) {
            SLOW -> "Lenta"
            NORMAL -> "Normal"
            FAST -> "Rápida"
        }
}

/** Unknown/corrupt values fall back individually without discarding other preferences. */
fun savedAeroNowPlayingBackgroundMode(raw: String?): AeroNowPlayingBackgroundMode =
    AeroNowPlayingBackgroundMode.entries.firstOrNull { it.name == raw }
        ?: AeroNowPlayingBackgroundMode.ANIMATED

fun savedAeroNowPlayingBackgroundIntensity(raw: String?): AeroNowPlayingBackgroundIntensity =
    AeroNowPlayingBackgroundIntensity.entries.firstOrNull { it.name == raw }
        ?: AeroNowPlayingBackgroundIntensity.BALANCED

fun savedAeroNowPlayingBackgroundSpeed(raw: String?): AeroNowPlayingBackgroundSpeed =
    AeroNowPlayingBackgroundSpeed.entries.firstOrNull { it.name == raw }
        ?: AeroNowPlayingBackgroundSpeed.NORMAL
