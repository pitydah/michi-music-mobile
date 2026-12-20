package org.michimusic.data.repository

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * In-process opt-in registry for instrumentation tests that must temporarily
 * publish synthetic MediaStore rows inside one of Michi's dedicated staging
 * folders. Empty in production runs, so orphaned test artifacts left behind by
 * crashed/killed test runs are reversibly excluded from the user's library
 * without deleting any file on device.
 */
object MichiTestFixtureSession {
    private val allowedFolders = ConcurrentHashMap.newKeySet<String>()

    fun allowStagingFolder(relativeFolder: String) {
        normalizeFolder(relativeFolder)?.let(allowedFolders::add)
    }

    fun revokeStagingFolder(relativeFolder: String) {
        normalizeFolder(relativeFolder)?.let(allowedFolders::remove)
    }

    internal fun isAllowed(normalizedFolder: String): Boolean =
        allowedFolders.contains(normalizedFolder)

    internal fun normalizeFolder(raw: String?): String? = raw
        ?.replace('\\', '/')
        ?.trim()
        ?.trim('/')
        ?.lowercase(Locale.ROOT)
        ?.takeIf { it.isNotEmpty() }

    /**
     * Strict ownership guard before deleting any ledger-recorded MediaStore URI.
     * Returns true ONLY when the queried `RELATIVE_PATH` sits inside the exact
     * dedicated staging folder registered for that test.
     */
    fun matchesStagingFolder(relativePath: String?, expectedFolder: String): Boolean {
        val normalizedExpected = normalizeFolder(expectedFolder) ?: return false
        if (normalizedExpected !in TEST_FIXTURE_STAGING_FOLDERS) return false
        val normalizedPath = normalizeFolder(relativePath) ?: return false
        return normalizedPath == normalizedExpected || normalizedPath.startsWith("$normalizedExpected/")
    }
}

/**
 * Exact staging folder names used exclusively by Michi's androidTest suites
 * and the `metadata-fixture` test APK. Never matches ordinary user music
 * folders (e.g. `Music/`, `Music/Propaganda/`, `Download/`).
 */
private val TEST_FIXTURE_STAGING_FOLDERS = setOf(
    "music/mpxhost",
    "music/me13t48",
    "music/me13reconciler",
    "music/me13recovery",
    "music/me19flac",
    "music/me14kill",
    "music/me13fields",
    "music/me13races",
    "music/me13resilience",
    "music/michime08testonly",
    "music/michime13e2e",
    "music/michimefinale2e",
    "music/michimeaddtexte2e",
    "music/michiotheruid",
    "music/michitestsandbox",
)

private val TEST_FIXTURE_BUCKET_NAMES = TEST_FIXTURE_STAGING_FOLDERS
    .mapTo(hashSetOf()) { it.substringAfter('/') }

/**
 * Returns true when a MediaStore row sits inside a dedicated Michi test staging
 * folder and that folder is not currently opted in by an active in-process test.
 * Never classifies by title, artist, duration, silence, or artwork.
 */
internal fun isExcludedTestStagingPath(
    relativePath: String?,
    bucketDisplayName: String?,
): Boolean {
    val normalizedPath = MichiTestFixtureSession.normalizeFolder(relativePath)
    if (normalizedPath != null) {
        val matched = TEST_FIXTURE_STAGING_FOLDERS.firstOrNull { staging ->
            normalizedPath == staging || normalizedPath.startsWith("$staging/")
        }
        if (matched != null) {
            return !MichiTestFixtureSession.isAllowed(matched)
        }
        return false
    }
    val bucket = bucketDisplayName?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (bucket in TEST_FIXTURE_BUCKET_NAMES) {
        val staging = "music/$bucket"
        return !MichiTestFixtureSession.isAllowed(staging)
    }
    return false
}
