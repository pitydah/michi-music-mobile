package org.michimusic.mobile.devices.link

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.link.home.MichiIdentityHash
import org.michimusic.link.identity.MichiIdentityAuthority
import org.michimusic.link.identity.MichiSigner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class ClientPresencePublisherTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @org.junit.Before
    fun clearPresenceGeneration() {
        context.getSharedPreferences("michi_client_presence", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }
    private val signer = object : MichiSigner {
        private val key = Ed25519PrivateKeyParameters(ByteArray(32) { 0x44 }, 0)
        private val public = Ed25519PublicKeyParameters(key.generatePublicKey().encoded, 0)
        override val publicKeyBase64Url: String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(public.encoded)
        override val michiId: String = MichiIdentityHash.deriveMichiId(publicKeyBase64Url)!!
        override fun signCanonicalPayload(payload: ByteArray): String {
            val s = Ed25519Signer(); s.init(true, key); s.update(payload, 0, payload.size)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(s.generateSignature())
        }
    }

    private fun publisher() = ClientPresencePublisher(
        context = context,
        identityAuthority = io.mockk.mockk<MichiIdentityAuthority>(relaxed = true),
        signerProvider = { signer },
    )

    @Test
    fun `presence is absent before foreground and after background`() {
        val publisher = publisher()
        assertNull(publisher.payload())
        publisher.beginSession()
        assertNotNull(publisher.payload())
        publisher.endSession()
        assertNull(publisher.payload())
    }

    @Test
    fun `foreground generations increase and payload is serverless`() {
        val publisher = publisher()
        assertEquals(1L, publisher.beginSession())
        val first = Json.parseToJsonElement(publisher.payload()!!) as JsonObject
        assertEquals("client_presence", first["type"]!!.jsonPrimitive.content)
        assertEquals("serverless_client", first["presence_mode"]!!.jsonPrimitive.content)
        assertEquals("1", first["presence_generation"]!!.jsonPrimitive.content)
        assertEquals("michi-mobile", first["service"]!!.jsonPrimitive.content)
        assertFalse(first.containsKey("host"))
        assertFalse(first.containsKey("port"))
        assertFalse(first.containsKey("audio_receiver"))
        assertTrue(first["signature"]!!.jsonPrimitive.content.length == 86)

        publisher.endSession()
        assertEquals(2L, publisher.beginSession())
        val second = Json.parseToJsonElement(publisher.payload()!!) as JsonObject
        assertEquals("2", second["presence_generation"]!!.jsonPrimitive.content)
    }
}
