package com.looomix.windgap

import com.looomix.windgap.core.MasqueRegistrar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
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
        val pkcs8 = pkcs8()
        val sec1 = MasqueRegistrar.ecPrivateKeyToSec1(pkcs8)

        // SEC1 ::= SEQUENCE { INTEGER 1, OCTET STRING privateKey, ... }
        assertEquals(0x30, sec1[0].toInt() and 0xFF)
        assertEquals(0x02, sec1[2].toInt() and 0xFF)
        assertEquals(1, sec1[4].toInt())
        // 32-byte P-256 scalar somewhere inside; the blob is ~120 bytes.
        assertTrue("sec1 too short: ${sec1.size}", sec1.size in 100..140)
        assertTrue("sec1 must be shorter than its PKCS#8 wrapper", sec1.size < pkcs8.size)
    }

    @Test
    fun everyGeneratedKeyUnwraps() {
        repeat(20) {
            val pkcs8 = pkcs8()
            val sec1 = MasqueRegistrar.ecPrivateKeyToSec1(pkcs8)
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
