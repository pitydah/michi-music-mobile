package org.michimusic.mobile.navigation

/**
 * Root-screen identity and chrome presentation are explicit UI policy, not
 * inferred from a flat NavGraph or an active audio session.
 * The argument form returned by Navigation Compose can be a route template.
 */
enum class MichiScreenLevel { PRIMARY, DETAIL, IMMERSIVE }

data class MichiNavigationPresentation(
    val level: MichiScreenLevel,
    val selectedPrimaryTab: String?,
    val showDock: Boolean,
    val showMiniPlayer: Boolean,
)

fun navigationPresentationFor(route: String?): MichiNavigationPresentation {
    val primary = when (route) {
        "home" -> "home"
        "library" -> "library"
        "playlist" -> "playlist"
        "search" -> "search"
        "devices" -> "devices"
        else -> null
    }
    val immersive = route == "nowplaying" || route == "metadata-editor" ||
        route == "sync_wizard/{deviceId}" || route?.startsWith("sync_wizard/") == true
    val section = when {
        primary != null -> primary
        route == "settings" || route == "diagnostics" -> null
        route == "playlist/{playlistId}" || route?.startsWith("playlist/") == true -> "playlist"
        route == "queue" || route == "album/{albumId}" || route?.startsWith("album/") == true ||
            route == "artist/{artistKey}" || route?.startsWith("artist/") == true ||
            route == "artist-review/{ticketId}" || route?.startsWith("artist-review/") == true -> "library"
        route == "synced" || route == "remote" || route == "sync" ||
            route == "audio-route" || route == "sync_wizard/{deviceId}" ||
            route?.startsWith("sync_wizard/") == true -> "devices"
        else -> null
    }
    return MichiNavigationPresentation(
        level = if (immersive) MichiScreenLevel.IMMERSIVE else if (primary != null) MichiScreenLevel.PRIMARY else MichiScreenLevel.DETAIL,
        selectedPrimaryTab = section,
        showDock = !immersive,
        showMiniPlayer = !immersive,
    )
}

/** The queue owns Track IDs, never a specific playlist provenance. */
fun queuePlaylistsDestination(): String = "playlist"

/** A second tap from a previous entry may not push another player destination. */
internal fun ui9MayOpenNowPlaying(expectedEntry: Any?, currentEntry: Any?, route: String?, hasTrack: Boolean): Boolean =
    expectedEntry != null && expectedEntry === currentEntry && route != null && hasTrack &&
        navigationPresentationFor(route).showMiniPlayer
