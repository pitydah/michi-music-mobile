package org.michimusic.mobile.ui.screens.devices

import org.michimusic.core.models.DeviceAuthorization
import org.michimusic.core.models.DeviceIdentityEvidence
import org.michimusic.core.models.DeviceAvailability
import org.michimusic.core.models.UnifiedDevice
import org.michimusic.mobile.devices.home.HomeEnrollmentSurfacePhase
import org.michimusic.mobile.sync.DeviceAction

enum class DeviceDiscoveryStatus {
    NOT_SEEN,
    DISCOVERED,
    STALE
}

enum class DeviceTrustStatus {
    UNKNOWN,
    PENDING,
    TRUSTED,
    HOME_ENROLLED,
    HOME_AUTHENTICATED,
    REVOKED,
    IDENTITY_MISMATCH
}

enum class DeviceConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    OFFLINE,
    ERROR
}

/** MIM04-05: honest, orthogonal discovery → trust → session phases. */
enum class MichiDevicePhase {
    SEARCHING,
    DETECTED,
    VERIFYING,
    AVAILABLE,
    NOT_LINKED,
    PENDING,
    MEMBER,
    AUTHENTICATING,
    CONNECTED,
    RECONNECTING,
    OFFLINE,
    REVOKED,
    IDENTITY_CHANGED,
    TLS_ERROR,
    TLS_NOT_CONFIGURED,
    PROTOCOL_ERROR,
}

data class DeviceUiItem(
    val id: String,
    val name: String,
    val ip: String,
    val port: Int,
    val deviceType: String,
    val discoveryStatus: DeviceDiscoveryStatus = DeviceDiscoveryStatus.DISCOVERED,
    val trustStatus: DeviceTrustStatus = DeviceTrustStatus.UNKNOWN,
    val connectionStatus: DeviceConnectionStatus = DeviceConnectionStatus.DISCONNECTED,
    val phase: MichiDevicePhase = MichiDevicePhase.DETECTED,
    val capabilities: Set<String> = emptySet(),
    val availability: DeviceAvailability = DeviceAvailability.UNKNOWN,
    val identityEvidence: DeviceIdentityEvidence = DeviceIdentityEvidence.NONE,
    val homeEnrollment: HomeEnrollmentSurfacePhase? = null,
    val homeAuthorized: Boolean = false,
    val authenticated: Boolean = false,
    val capabilitiesVerified: Boolean = false,
    val primaryAction: DeviceAction? = null,
    val secondaryActions: List<DeviceAction> = emptyList(),
    val underlyingDevice: UnifiedDevice? = null,
) {
    /** MIM05-08: the exact Home action still missing, if the projection has one. */
    val enrollmentAction: String? get() = homeEnrollment?.nextAction

    /** The phase a Home projection is allowed to refine; never invents trust. */
    val displayPhase: MichiDevicePhase
        get() = when (homeEnrollment) {
            HomeEnrollmentSurfacePhase.REVOKED -> MichiDevicePhase.REVOKED
            HomeEnrollmentSurfacePhase.IDENTITY_CHANGED -> MichiDevicePhase.IDENTITY_CHANGED
            HomeEnrollmentSurfacePhase.PENDING_APPROVAL -> MichiDevicePhase.PENDING
            HomeEnrollmentSurfacePhase.AUTHENTICATING -> MichiDevicePhase.AUTHENTICATING
            HomeEnrollmentSurfacePhase.RECONNECTING -> MichiDevicePhase.RECONNECTING
            HomeEnrollmentSurfacePhase.ERROR,
            HomeEnrollmentSurfacePhase.STORE_CORRUPT -> MichiDevicePhase.PROTOCOL_ERROR
            HomeEnrollmentSurfacePhase.TLS_NOT_CONFIGURED -> MichiDevicePhase.TLS_NOT_CONFIGURED
            HomeEnrollmentSurfacePhase.NOT_LINKED,
            HomeEnrollmentSurfacePhase.IDENTITY_UNKNOWN,
            HomeEnrollmentSurfacePhase.ANCHORED,
            HomeEnrollmentSurfacePhase.STALE,
            HomeEnrollmentSurfacePhase.REJECTED -> MichiDevicePhase.NOT_LINKED
            HomeEnrollmentSurfacePhase.ENROLLED -> MichiDevicePhase.MEMBER
            HomeEnrollmentSurfacePhase.AUTHENTICATED, null -> phase
        }

    val phaseLabel: String
        get() = when (displayPhase) {
            MichiDevicePhase.SEARCHING -> "Buscando"
            MichiDevicePhase.DETECTED -> "Detectado"
            MichiDevicePhase.VERIFYING -> "Verificando"
            MichiDevicePhase.AVAILABLE -> "Disponible"
            MichiDevicePhase.NOT_LINKED -> "No vinculado"
            MichiDevicePhase.PENDING -> "Pendiente"
            MichiDevicePhase.MEMBER -> "Miembro"
            MichiDevicePhase.AUTHENTICATING -> "Autenticando"
            MichiDevicePhase.CONNECTED -> "Conectado"
            MichiDevicePhase.RECONNECTING -> "Reconectando"
            MichiDevicePhase.OFFLINE -> "Offline"
            MichiDevicePhase.REVOKED -> "Revocado"
            MichiDevicePhase.IDENTITY_CHANGED -> "Identidad cambiada"
            MichiDevicePhase.TLS_ERROR -> "Error TLS"
            MichiDevicePhase.TLS_NOT_CONFIGURED -> "TLS no configurado"
            MichiDevicePhase.PROTOCOL_ERROR -> "Protocolo incompatible"
        }

    companion object {
        fun fromUnifiedDevice(
            device: UnifiedDevice,
            isConnecting: Boolean = false,
            isDiscovered: Boolean = true,
            homeEnrollment: HomeEnrollmentSurfacePhase? = null,
        ): DeviceUiItem {
            val actions = org.michimusic.mobile.sync.DeviceActionResolver.resolveActions(device, isConnecting)
            val primary = actions.firstOrNull { it.isPrimary }
            val secondaries = actions.filterNot { it.isPrimary }

            val connStatus = when {
                !isDiscovered && device.connectionState !in setOf(
                    org.michimusic.core.models.SyncConnectionState.CONNECTED,
                    org.michimusic.core.models.SyncConnectionState.CONNECTING,
                    org.michimusic.core.models.SyncConnectionState.PAIRING,
                ) -> DeviceConnectionStatus.OFFLINE
                else -> when (device.connectionState) {
                org.michimusic.core.models.SyncConnectionState.CONNECTED -> DeviceConnectionStatus.CONNECTED
                org.michimusic.core.models.SyncConnectionState.CONNECTING,
                org.michimusic.core.models.SyncConnectionState.DISCOVERING,
                org.michimusic.core.models.SyncConnectionState.PAIRING -> DeviceConnectionStatus.CONNECTING
                org.michimusic.core.models.SyncConnectionState.OFFLINE -> DeviceConnectionStatus.OFFLINE
                org.michimusic.core.models.SyncConnectionState.ERROR -> DeviceConnectionStatus.ERROR
                else -> DeviceConnectionStatus.DISCONNECTED
                }
            }

            // MIM05-08: a Home-enrolled source whose lease is pending,
            // unauthenticated, reconnecting or unknown is not a connected
            // endpoint, even if a raw /server/info read succeeded.
            val effectiveConnStatus = if (
                homeEnrollment != null &&
                homeEnrollment != HomeEnrollmentSurfacePhase.AUTHENTICATED &&
                connStatus == DeviceConnectionStatus.CONNECTED
            ) DeviceConnectionStatus.DISCONNECTED else connStatus

            val trust = when (device.accessState.authorization) {
                DeviceAuthorization.REVOKED -> DeviceTrustStatus.REVOKED
                DeviceAuthorization.HOME_AUTHENTICATED -> DeviceTrustStatus.HOME_AUTHENTICATED
                DeviceAuthorization.HOME_ENROLLED -> DeviceTrustStatus.HOME_ENROLLED
                DeviceAuthorization.LEGACY_PAIRED -> DeviceTrustStatus.TRUSTED
                DeviceAuthorization.DISCOVERED_IDENTITY ->
                    if (device.identityVerifiedForUi()) DeviceTrustStatus.PENDING
                    else DeviceTrustStatus.IDENTITY_MISMATCH
                DeviceAuthorization.NONE -> when {
                    device.isRevoked -> DeviceTrustStatus.REVOKED
                    device.isPaired -> DeviceTrustStatus.TRUSTED
                    device.connectionState == org.michimusic.core.models.SyncConnectionState.PAIRING ->
                        DeviceTrustStatus.PENDING
                    else -> DeviceTrustStatus.UNKNOWN
                }
            }

            val caps = mutableSetOf<String>()
            val resolvedCaps = org.michimusic.link.capability.CapabilityResolver.resolve(device.roles, device.features)
            if (resolvedCaps.isLibraryHost) caps.add("Biblioteca")
            if (resolvedCaps.isSyncHost) caps.add("Sincronización")
            if (org.michimusic.mobile.sync.DeviceActionResolver.supportsAirCat(device)) caps.add("AirCat")
            if (resolvedCaps.isPlaybackHost) caps.add("Control Remoto")
            if (resolvedCaps.isAudioReceiver) caps.add("Receptor Stream")

            val phase = when {
                device.accessState.authorization == DeviceAuthorization.REVOKED ||
                    device.isRevoked -> MichiDevicePhase.REVOKED
                device.discoveryTrust in setOf("IDENTITY_MISMATCH", "MDNS_MISMATCH") ->
                    MichiDevicePhase.IDENTITY_CHANGED
                homeEnrollment == HomeEnrollmentSurfacePhase.REVOKED ->
                    MichiDevicePhase.REVOKED
                homeEnrollment == HomeEnrollmentSurfacePhase.IDENTITY_CHANGED ->
                    MichiDevicePhase.IDENTITY_CHANGED
                homeEnrollment == HomeEnrollmentSurfacePhase.PENDING_APPROVAL ->
                    MichiDevicePhase.PENDING
                homeEnrollment == HomeEnrollmentSurfacePhase.AUTHENTICATING ->
                    MichiDevicePhase.AUTHENTICATING
                homeEnrollment == HomeEnrollmentSurfacePhase.RECONNECTING ->
                    MichiDevicePhase.RECONNECTING
                homeEnrollment == HomeEnrollmentSurfacePhase.ERROR ||
                    homeEnrollment == HomeEnrollmentSurfacePhase.STORE_CORRUPT ->
                    MichiDevicePhase.PROTOCOL_ERROR
                homeEnrollment == HomeEnrollmentSurfacePhase.TLS_NOT_CONFIGURED ->
                    MichiDevicePhase.TLS_NOT_CONFIGURED
                homeEnrollment == HomeEnrollmentSurfacePhase.NOT_LINKED ||
                    homeEnrollment == HomeEnrollmentSurfacePhase.IDENTITY_UNKNOWN ||
                    homeEnrollment == HomeEnrollmentSurfacePhase.ANCHORED ->
                    MichiDevicePhase.NOT_LINKED
                device.serverTlsReady == false && (
                    device.accessState.capabilitiesVerified || device.isPaired ||
                        device.accessState.homeAuthorized
                    ) -> MichiDevicePhase.TLS_NOT_CONFIGURED
                device.serverReady == false -> MichiDevicePhase.OFFLINE
                !device.isPaired && device.accessState.capabilitiesVerified ->
                    MichiDevicePhase.AVAILABLE
                !device.isPaired && device.accessState.identityVerified ->
                    MichiDevicePhase.VERIFYING
                !device.isPaired && device.ip.isNotBlank() -> MichiDevicePhase.DETECTED
                device.accessState.homeAuthorized && !device.accessState.authenticated -> MichiDevicePhase.MEMBER
                device.connectionState == org.michimusic.core.models.SyncConnectionState.CONNECTED ->
                    MichiDevicePhase.CONNECTED
                device.connectionState == org.michimusic.core.models.SyncConnectionState.CONNECTING ->
                    MichiDevicePhase.RECONNECTING
                device.connectionState == org.michimusic.core.models.SyncConnectionState.OFFLINE ->
                    MichiDevicePhase.OFFLINE
                device.connectionState == org.michimusic.core.models.SyncConnectionState.AUTH_ERROR ->
                    MichiDevicePhase.AUTHENTICATING
                device.connectionState == org.michimusic.core.models.SyncConnectionState.ERROR ->
                    MichiDevicePhase.PROTOCOL_ERROR
                device.accessState.authenticated -> MichiDevicePhase.AUTHENTICATING
                else -> MichiDevicePhase.NOT_LINKED
            }

            return DeviceUiItem(
                id = device.id,
                name = device.name.ifEmpty { "Michi Node" },
                ip = device.ip,
                port = device.port,
                deviceType = device.deviceType,
                discoveryStatus = if (isDiscovered) DeviceDiscoveryStatus.DISCOVERED else DeviceDiscoveryStatus.NOT_SEEN,
                trustStatus = trust,
                connectionStatus = effectiveConnStatus,
                phase = phase,
                capabilities = caps,
                availability = device.accessState.availability,
                identityEvidence = device.accessState.identityEvidence,
                homeEnrollment = homeEnrollment,
                homeAuthorized = device.accessState.homeAuthorized,
                authenticated = device.accessState.authenticated,
                capabilitiesVerified = device.accessState.capabilitiesVerified,
                primaryAction = primary,
                secondaryActions = secondaries,
                underlyingDevice = device,
            )
        }

        private fun UnifiedDevice.identityVerifiedForUi(): Boolean =
            accessState.identityVerified || !canonicalMichiId.isNullOrBlank()
    }
}
