package org.michimusic.core.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * MIM04 R1.6: public, zero-secret publisher diagnostics from
 * `GET /api/v1/discovery/status` (`discovery-diagnostics.schema.json`).
 *
 * Required schema fields have no defaults: a malformed/partial payload fails to
 * parse instead of being turned into a false empty/zero state. Optional fields
 * keep their absence as `null`.
 */
@Serializable
data class MichiDiscoveryStatus(
    val ready: Boolean,
    @SerialName("http_port") val httpPort: Int,
    @SerialName("tls_port") val tlsPort: Int? = null,
    @SerialName("tls_ready") val tlsReady: Boolean,
    @SerialName("deployment_platform") val deploymentPlatform: String? = null,
    @SerialName("bridge_isolation_detected") val bridgeIsolationDetected: Boolean? = null,
    val whisker: MichiWhiskerStatus,
    val mdns: MichiMdnsStatus,
    val interfaces: List<MichiDiscoveryInterface>,
    @SerialName("advertised_addresses") val advertisedAddresses: List<String>,
    val warnings: List<String>,
) {
    val selectedInterfaces: List<MichiDiscoveryInterface>
        get() = interfaces.filter { it.selected }

    /** TLS/Home is unavailable until the server actually has an HTTPS listener. */
    val homeTransportReady: Boolean get() = tlsReady && tlsPort != null
}

@Serializable
data class MichiWhiskerStatus(
    val enabled: Boolean,
    val announcing: Boolean,
    @SerialName("multicast_group") val multicastGroup: String,
    @SerialName("multicast_port") val multicastPort: Int,
    @SerialName("announce_interval_seconds") val announceIntervalSeconds: Int,
    @SerialName("offline_ttl_seconds") val offlineTtlSeconds: Int,
    @SerialName("announces_sent") val announcesSent: Long,
    @SerialName("last_announce_at") val lastAnnounceAt: String? = null,
    @SerialName("last_error") val lastError: String? = null,
) {
    val active: Boolean get() = enabled && announcing && lastError == null
}

@Serializable
data class MichiMdnsStatus(
    val enabled: Boolean,
    val publishing: Boolean,
    @SerialName("service_type") val serviceType: String,
    @SerialName("instance_name") val instanceName: String? = null,
    val hostname: String? = null,
    @SerialName("last_published_at") val lastPublishedAt: String? = null,
    @SerialName("last_error") val lastError: String? = null,
) {
    val active: Boolean get() = enabled && publishing && lastError == null
}

@Serializable
data class MichiDiscoveryInterface(
    val name: String,
    val ip: String,
    val kind: String,
    val selected: Boolean,
    val reason: String? = null,
)
