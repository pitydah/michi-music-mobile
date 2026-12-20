package org.michimusic.mobile.artist

/** Audit results are observations, never consent to download or mutate a profile. */
internal data class ArtistAuditTotals(
    val total: Int, val processed: Int, val identities: Int, val biographies: Int,
    val portraits: Int, val covers: Int, val bothPhotos: Int,
    val complete: Int, val partial: Int, val review: Int, val failed: Int, val notExecuted: Int,
)

internal fun ArtistBatchState.auditTotals(): ArtistAuditTotals = ArtistAuditTotals(
    total, processed, rows.count { it.coverage?.identity == true },
    rows.count { it.coverage?.biography == true }, rows.count { it.coverage?.thumb == true },
    rows.count { it.coverage?.hero == true }, rows.count { it.coverage?.let { c -> c.thumb && c.hero } == true },
    rows.count { it.status == ArtistBatchRowStatus.COMPLETE }, rows.count { it.status == ArtistBatchRowStatus.PARTIAL },
    rows.count { it.status == ArtistBatchRowStatus.REVIEW }, rows.count { it.status == ArtistBatchRowStatus.FAILED },
    rows.count { it.status == ArtistBatchRowStatus.NOT_EXECUTED },
)

/** A retry is a new bounded session. Only an unchanged full plan can authorize it. */
internal fun artistAuditRetryPlan(original: ArtistBatchPlan, current: ArtistBatchPlan, result: ArtistBatchState): ArtistBatchPlan? {
    if (original != current || !current.valid() || result.phase !in setOf(
            ArtistBatchPhase.FINISHED, ArtistBatchPhase.CANCELLED, ArtistBatchPhase.FAILED) ||
        result.rows.map { it.key } != original.tasks.map { it.key }) return null
    val keys = result.rows.filter { it.status in setOf(ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) }
        .map { it.key }.toSet()
    return original.copy(tasks = original.tasks.filter { it.key in keys }).takeIf { it.tasks.isNotEmpty() }?.frozen()
}

/** Merge retry results only into the exact rows that were selected for retry. */
internal fun mergeArtistAuditRetry(previous: ArtistBatchState, retryPlan: ArtistBatchPlan, retry: ArtistBatchState): ArtistBatchState? {
    if (retry.phase == ArtistBatchPhase.IDLE || retry.rows.map { it.key } != retryPlan.tasks.map { it.key } ||
        previous.rows.map { it.key }.distinct().size != previous.rows.size) return null
    val eligible = previous.rows.filter { it.status in setOf(ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) }
        .map { it.key }.toSet()
    if (retry.rows.any { it.key !in eligible }) return null
    val byKey = retry.rows.associateBy { it.key }
    return ArtistBatchState(retry.phase, previous.rows.map { byKey[it.key] ?: it })
}

internal enum class ArtistAuditFilter { ALL, PENDING, REVIEW, ERROR, COMPLETE, PARTIAL }

/** Filtering changes only the visible rows; never the frozen session or denominator. */
internal fun artistAuditVisibleRows(
    state: ArtistBatchState, filter: ArtistAuditFilter, query: String,
    libraryNames: Map<String, String>,
): List<ArtistBatchRow> {
    val needle = query.trim().lowercase(java.util.Locale.ROOT)
    return state.rows.filter { row ->
        val matches = when (filter) {
            ArtistAuditFilter.ALL -> true
            ArtistAuditFilter.PENDING -> row.status in setOf(ArtistBatchRowStatus.QUEUED, ArtistBatchRowStatus.ACTIVE, ArtistBatchRowStatus.NOT_EXECUTED)
            ArtistAuditFilter.REVIEW -> row.status == ArtistBatchRowStatus.REVIEW
            ArtistAuditFilter.ERROR -> row.status == ArtistBatchRowStatus.FAILED
            ArtistAuditFilter.COMPLETE -> row.status == ArtistBatchRowStatus.COMPLETE ||
                (row.status == ArtistBatchRowStatus.SKIPPED && row.coverage?.complete == true)
            ArtistAuditFilter.PARTIAL -> row.status == ArtistBatchRowStatus.PARTIAL
        }
        matches && (needle.isEmpty() || row.key.credit.lowercase(java.util.Locale.ROOT).contains(needle) ||
            row.key.libraryId?.let { libraryNames[it] }?.lowercase(java.util.Locale.ROOT)?.contains(needle) == true)
    }
}

/** Human explanation, never expose a raw storage/provider exception. */
internal fun artistAuditReason(reason: String?): String? = when (reason) {
    null -> null
    "NO_DESTINATION" -> "No hay destino verificable para este artista en el alcance actual."
    "NO_MEMBERSHIP" -> "Canciones locales sin registro canónico de propietario; usa Reconciliar biblioteca local."
    "PARTIAL_ALBUM" -> "Álbum incompleto o con pistas de distintos propietarios; revisa las ocurrencias."
    "PARTIAL_CREDIT" -> "Crédito parcial o compartido; revisa la atribución antes de escribir."
    "ALBUM_BUDGET" -> "Demasiados álbumes para una comprobación segura."
    "RESEARCH_IDENTITY_CHANGED" -> "Existe evidencia de identidad local; vuelve a comprobar la ficha."
    "RESEARCH_MEMBERSHIP_CHANGED" -> "La pertenencia cambió antes de publicar candidatos."
    "RESEARCH_NETWORK_UNAVAILABLE" -> "La conexión autorizada no está disponible. Reintenta explícitamente."
    "RESEARCH_PROVIDER_ERROR" -> "La consulta no devolvió candidatos verificables."
    "IDENTITY_NOT_CONFIRMED", "INCOMPLETE_BINDING" -> "Falta confirmar la identidad y sus álbumes."
    "AMBIGUOUS_ASSOCIATION", "MIXED_ALBUM_BINDINGS" -> "Existen asociaciones incompatibles; revisa la identidad."
    "INVALID_ANCHOR", "INCONSISTENT_ARTWORK" -> "La imagen no coincide con la identidad verificada."
    "IDENTITY_CHANGED_DURING_READ", "CACHE_CHANGED_DURING_READ" -> "La información cambió durante la comprobación; vuelve a revisarla."
    "MISSING_LOCAL_FIELDS" -> "Faltan datos o imágenes válidas en la caché local."
    "LOCAL_READ_ERROR", "RECHECK_PERSISTED_STATE" -> "No se pudo leer la información guardada."
    "INTERRUPTED_RECHECK_PERSISTENCE" -> "La comprobación se interrumpió antes de verificar el resultado."
    "POST_DOWNLOAD_DESTINATION_CHANGED" -> "La pertenencia cambió después de la descarga."
    "POST_DOWNLOAD_READ_REQUIRED", "POST_DOWNLOAD_INVALID_OBSERVATION", "POST_DOWNLOAD_READ_TIMEOUT" -> "No se pudo verificar el último bloque. Vuelve a comprobar cobertura."
    "ARTWORK_NO_MATCH" -> "No se encontraron fotografías en las fuentes consultadas."
    "ARTWORK_QUALITY_INSUFFICIENT" -> "Las imágenes disponibles no alcanzan la resolución o proporción del destino."
    "ARTWORK_REJECTED" -> "No se pudo verificar la identidad, licencia o procedencia de las fotografías."
    "ARTWORK_PROVIDER_FAILURE" -> "La fuente no pudo completar la consulta; revisa el caso antes de repetirla."
    "ARTWORK_PROVIDER_RETRYABLE" -> "Fallo temporal del proveedor. Puedes reintentar explícitamente."
    "ARTWORK_DOWNLOAD_ERROR" -> "No se pudieron obtener bytes válidos de la imagen. Puedes reintentar."
    "ARTWORK_CACHE_ERROR" -> "Falló la lectura o escritura de la caché fotográfica."
    "ARTWORK_READBACK_UNVERIFIED" -> "No se pudo confirmar la fotografía tras la descarga; vuelve a comprobar cobertura."
    "PROFILE_REPAIR_PENDING" -> "El perfil conserva un fallo conocido; queda pendiente de reparación."
    "PROFILE_NO_BIOGRAPHY" -> "La fuente no ofrece biografía verificable; se conserva el resultado hasta que caduque."
    "PROFILE_PROVIDER_RETRYABLE" -> "Fallo temporal de perfil; puedes reintentar explícitamente."
    "PROFILE_AND_ARTWORK_RETRYABLE" -> "Fallos recuperables de perfil y fotografías; puedes reintentar explícitamente."
    "PROFILE_RESPONSE_REJECTED" -> "Respuesta de perfil incompatible o incompleta; se conservó la información anterior."
    "PROFILE_REFRESH_FAILED" -> "No se pudo actualizar el perfil; comprueba el contexto nuevamente."
    "PROFILE_COMMIT_UNCERTAIN" -> "No se pudo verificar el commit del perfil; realiza una nueva auditoría."
    "ARTWORK_OPERATION_FAILED" -> "No se pudo verificar la operación fotográfica; realiza una nueva auditoría."
    "PROVIDER_OR_PERSISTENCE_ERROR" -> "Falló una consulta o persistencia; comprueba el estado antes de reintentar."
    "MISSING_OR_PROTECTED_FIELDS", "NO_REPAIRABLE_FIELDS" -> "Quedan campos ausentes o protegidos; no se modificaron las elecciones manuales."
    "WORK_NOT_AUTHORIZED" -> "Los campos pendientes no están autorizados en esta serie."
    "CURRENT_CACHE" -> "La información comprobada no requiere cambios."
    "NOT_STARTED" -> "No se inició esta comprobación."
    else -> "Requiere una nueva comprobación local."
}
