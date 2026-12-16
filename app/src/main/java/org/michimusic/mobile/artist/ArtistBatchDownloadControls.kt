package org.michimusic.mobile.artist

/** Release is code-owned; no setting, receipt or UI checkbox may bypass the real Room gate. */
internal object ArtistBatchDownloadRelease {
    const val certified = false
}
internal data class ArtistDownloadOptions(
    val mode: ArtistBatchMode = ArtistBatchMode.INTELLIGENT,
    val profiles: Boolean = true, val artwork: Boolean = true, val force: Boolean = false,
) {
    fun withMode(next: ArtistBatchMode) = copy(mode = next, force = false)
    fun withProfiles(next: Boolean) = copy(profiles = next, force = force && next)
    fun withForce(next: Boolean) = copy(force = next && profiles && mode == ArtistBatchMode.COMPLETE)
    fun grants() = ArtistBatchDownloadGrants(profiles, artwork, force)
}
internal data class ArtistDownloadControls(val next: ArtistBatchDownloadPage?, val retry: ArtistBatchDownloadPage?,
    val needsAudit: Boolean, val canStart: Boolean)
/** Never turn an interrupted write into a retry from the old audit. A new audit must be
 * explicitly completed by the host; historical coverage is never an admission input. */
internal fun artistDownloadControls(plan: ArtistBatchPlan?, audit: ArtistBatchState, previous: ArtistBatchState,
    options: ArtistDownloadOptions, current: Boolean, idle: Boolean, requiresNewAudit: Boolean,
    releaseCertified: Boolean, networkAllowed: Boolean, seriesOptions: ArtistDownloadOptions? = null,
    onlyRetry: ArtistBatchKey? = null): ArtistDownloadControls {
    val needsAudit = requiresNewAudit || artistDownloadRequiresAudit(previous) || audit.phase != ArtistBatchPhase.FINISHED ||
        previous.phase in setOf(ArtistBatchPhase.CANCELLED, ArtistBatchPhase.CONTEXT_CHANGED, ArtistBatchPhase.FAILED) ||
        (previous.rows.isNotEmpty() && seriesOptions != options)
    if (plan == null || !current || needsAudit || !idle) return ArtistDownloadControls(null, null, needsAudit, false)
    val next = if (onlyRetry == null) artistDownloadPage(plan, audit, previous, mode = options.mode, grants = options.grants()) else null
    val retry = artistDownloadPage(plan, audit, previous, true, options.mode, options.grants(), onlyRetry)
    return ArtistDownloadControls(next, retry, false,
        releaseCertified && networkAllowed && options.grants().valid(options.mode) && (next != null || retry != null))
}
