package org.michimusic.mobile.devices.home

import org.michimusic.link.home.HomeMembershipDto
import org.michimusic.link.home.MichiBase64Url
import java.security.MessageDigest

/**
 * Canonical identity of a signed Home membership certificate.
 *
 * Serial and role set are not unique: a Home can re-sign a certificate with the
 * same serial, roles and device while changing the issue time, the server
 * signature or any other signed field. A session token is only valid for the
 * exact certificate that authorized it, so every lease stores this fingerprint
 * and every reuse/publication compares it.
 *
 * Each field is length-prefixed so no two different certificates can produce
 * the same canonical byte stream by concatenation.
 */
internal fun membershipCertificateFingerprint(membership: HomeMembershipDto): String {
    val canonical = buildString {
        fun field(name: String, value: String) {
            append(name.length).append(':').append(name).append('=')
            append(value.length).append(':').append(value).append('\n')
        }
        field("version", membership.version.toString())
        field("home", membership.homeId)
        field("device", membership.deviceMichiId)
        field("key", membership.devicePublicKey)
        field("type", membership.deviceType)
        field("roles", membership.roles.joinToString("\u0000"))
        field("issued", membership.issuedAt)
        field("serial", membership.serial.toString())
        field("signature", membership.signature)
    }
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(canonical.toByteArray(Charsets.UTF_8))
    return MichiBase64Url.encode(digest)
}
