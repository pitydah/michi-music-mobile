package org.michimusic.mobile.devices.link

import android.content.Context
import android.os.Build
import org.michimusic.link.identity.MichiIdentityAuthority
import org.michimusic.link.presence.MichiClientPresence
import org.michimusic.mobile.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ML-006 foreground-only presence session.
 *
 * It never starts a server and never invents `host`/`port`. The signed payload
 * is returned only while a Devices foreground session is active; backgrounding
 * simply stops emission, letting the receiver expire it by TTL.
 */
internal class ClientPresencePublisher(
    context: Context,
    private val identityAuthority: MichiIdentityAuthority,
    private val signerProvider: (() -> org.michimusic.link.identity.MichiSigner?)? = null,
) {
    private val prefs = context.applicationContext
        .getSharedPreferences("michi_client_presence", Context.MODE_PRIVATE)
    private val lock = Any()
    private val active = AtomicBoolean(false)
    @Volatile private var generation = 0L
    @Volatile private var deviceId = ""

    fun beginSession(): Long = synchronized(lock) {
        if (active.get() && generation > 0L) return generation
        val next = (prefs.getLong(KEY_GENERATION, 0L) + 1L).coerceAtLeast(1L)
        prefs.edit().putLong(KEY_GENERATION, next).commit()
        generation = next
        active.set(true)
        next
    }

    fun endSession() {
        active.set(false)
    }

    fun isActive(): Boolean = active.get()

    fun payload(nowMs: Long = System.currentTimeMillis()): String? {
        if (!active.get() || generation < 1L) return null
        val signer = signerProvider?.invoke() ?: identityAuthority.peek() ?: return null
        if (deviceId.isBlank()) {
            deviceId = "michi-mobile-${signer.michiId.take(20)}"
        }
        val profile = MichiClientPresence.Profile(
            deviceId = deviceId,
            name = "Michi Music Mobile (${Build.MODEL.orEmpty().ifBlank { "Android" }})"
                .take(128),
            version = BuildConfig.VERSION_NAME,
            generation = generation,
        )
        if (MichiClientPresence.refusal(profile) != null) return null
        val signed = runCatching {
            MichiClientPresence.buildSigned(
                profile = profile,
                signer = signer,
                timestampMs = nowMs,
                nonce = MichiClientPresence.nonce(),
            )
        }.getOrNull() ?: return null
        if (signed.wireJson.toByteArray(Charsets.UTF_8).size > MichiClientPresence.MAX_BYTES) {
            return null
        }
        return signed.wireJson
    }

    private companion object {
        const val KEY_GENERATION = "presence_generation"
    }
}
