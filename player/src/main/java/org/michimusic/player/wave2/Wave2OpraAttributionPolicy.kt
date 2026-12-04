package org.michimusic.player.wave2

/**
 * R27.6 (Responde R27.1-CRIT #10 — DT-AUD-025/033):
 * Genera atribución dinámica en 2 niveles por perfil OPRA activo (autoría más prominente
 * que el proyecto OPRA, enlace exacto y verificación de artefactos legales CC BY-SA 4.0).
 */
data class OpraDynamicAttribution(
    val primaryAuthorCredit: String,
    val secondaryProjectCredit: String,
    val licenseSpdxId: String,
    val datasetUrl: String,
    val sourceProfileUrl: String?,
    val requiredAssetPaths: List<String>,
)

object Wave2OpraAttributionPolicy {
    const val OPRA_DATASET_LICENSE_SPDX = "CC-BY-SA-4.0"
    const val OPRA_REPO_URL = "https://github.com/opra-project/OPRA"
    val REQUIRED_LICENSE_ASSETS = listOf(
        "licenses/OPRA-ATTRIBUTION.txt",
        "licenses/CC-BY-SA-4.0-LICENSE.txt",
    )

    fun buildForProfile(
        productName: String,
        author: String,
        details: String?,
        sourceLink: String?,
    ): OpraDynamicAttribution? {
        val cleanProduct = productName.trim()
        val cleanAuthor = author.trim()
        if (cleanProduct.isEmpty() || cleanAuthor.isEmpty()) return null
        val targetSuffix = details?.trim()?.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
        return OpraDynamicAttribution(
            primaryAuthorCredit = "$cleanProduct — Perfil por $cleanAuthor$targetSuffix",
            secondaryProjectCredit = "Catálogo adaptado de OPRA ($OPRA_DATASET_LICENSE_SPDX) · $OPRA_REPO_URL",
            licenseSpdxId = OPRA_DATASET_LICENSE_SPDX,
            datasetUrl = OPRA_REPO_URL,
            sourceProfileUrl = sourceLink?.trim()?.takeIf { it.startsWith("https://") },
            requiredAssetPaths = REQUIRED_LICENSE_ASSETS,
        )
    }

    fun hasRequiredLicenseAssets(availableAssets: Set<String>): Boolean =
        REQUIRED_LICENSE_ASSETS.all { it in availableAssets }
}
