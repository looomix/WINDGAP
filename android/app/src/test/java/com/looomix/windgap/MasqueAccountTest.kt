package com.looomix.windgap

import com.looomix.windgap.core.MasqueRegistrar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.interfaces.ECPrivateKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * The MASQUE enrolment talks to a real API, but the part that broke on device
 * is pure byte handling: Android hands out PKCS#8 while the core parses SEC1.
 * A wrong step here is a connection that never starts, so the unwrapping is
 * pinned against a key the JVM actually generates.
 */
class MasqueAccountTest {

    private fun pkcs8(): ByteArray {
        val gen = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }
        return gen.generateKeyPair().private.encoded
    }

    @Test
    fun unwrapsPkcs8IntoSec1() {
        val gen = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }
        val pair = gen.generateKeyPair()
        val sec1 = MasqueRegistrar.ecPrivateKeyToSec1(pair.private.encoded)

        // SEC1 ::= SEQUENCE { INTEGER 1, OCTET STRING privateKey, [0] parameters }
        // 3 + 2 + 32 + 2 + 10 = 49 bytes of body, so the whole blob is 51.
        assertEquals(51, sec1.size)
        assertEquals(0x30, sec1[0].toInt() and 0xFF)
        assertEquals(49, sec1[1].toInt())
        assertEquals(1, sec1[4].toInt())

        // The scalar must be the key the provider handed out, left-padded.
        val expected = (pair.private as ECPrivateKey).s.toByteArray().let {
            val trimmed = if (it.size > 32 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it
            ByteArray(32 - trimmed.size) + trimmed
        }
        assertEquals(expected.toList(), sec1.copyOfRange(7, 39).toList())

        // Go's x509.ParseECPrivateKey needs the curve named here: Conscrypt
        // leaves it out, which is what broke every MASQUE start on device.
        val oid = byteArrayOf(0x06, 0x08, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07)
        assertEquals(oid.toList(), sec1.copyOfRange(41, 51).toList())
    }

    @Test
    fun everyGeneratedKeyUnwraps() {
        repeat(20) {
            val sec1 = MasqueRegistrar.ecPrivateKeyToSec1(pkcs8())
            assertEquals(51, sec1.size)
            assertEquals(0x30, sec1[0].toInt() and 0xFF)
        }
    }

    @Test
    fun pemBecomesDer() {
        val der = byteArrayOf(0x30, 0x59, 0x30, 0x13, 0x06, 0x07)
        val pem = buildString {
            appendLine("-----BEGIN PUBLIC KEY-----")
            appendLine(Base64.getEncoder().encodeToString(der))
            appendLine("-----END PUBLIC KEY-----")
        }
        assertTrue(pem.trim().isNotEmpty())
        assertEquals(der.toList(), MasqueRegistrar.pemToDer(pem).toList())
    }
}
