package dev.simplepbx

import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.WebAuthnAssertionCredential
import dev.simplepbx.domain.WebAuthnAssertionResponseDto
import dev.simplepbx.domain.WebAuthnRegistrationCredential
import dev.simplepbx.domain.WebAuthnRegistrationResponseDto
import dev.simplepbx.security.StoredPasskeyMaterial
import dev.simplepbx.security.WebAuthnService
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.interfaces.EdECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECGenParameterSpec
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebAuthnServiceTest {
    private val service = WebAuthnService()
    private val rpId = "pbx.example.com"
    private val origin = "https://pbx.example.com"

    @Test
    fun `verifies ES256 passkey registration, login, and enforces replay and clone checks`() {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val credId = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
        val cose = encodeEs256Cose(kp.public as ECPublicKey)

        val regChallenge = service.createRegistrationChallenge(1, rpId, origin)
        val regCred = buildRegistrationCredential(credId, cose, regChallenge.challengeBase64Url, rpId, origin, flags = 0x45, signCount = 1L)
        val verifiedReg = service.verifyRegistration(regChallenge.challengeId, 1, regCred)

        assertEquals(WebAuthnService.ALG_ES256, verifiedReg.algorithm)
        assertEquals(1L, verifiedReg.signCount)

        // Challenge replay is rejected
        assertThrows<ApiException> {
            service.verifyRegistration(regChallenge.challengeId, 1, regCred)
        }

        val stored = StoredPasskeyMaterial(
            credentialId = verifiedReg.credentialId,
            publicKeyCborBase64Url = verifiedReg.publicKeyCborBase64Url,
            algorithm = verifiedReg.algorithm,
            signCount = verifiedReg.signCount,
        )

        // Valid login with incremented signCount
        val authChallenge = service.createAuthenticationChallenge(1, rpId, origin, requireUserVerification = true)
        val assertion = buildAssertion(credId, kp, "SHA256withECDSA", authChallenge.challengeBase64Url, rpId, origin, flags = 0x05, signCount = 2L)
        val verifiedAuth = service.verifyAssertion(authChallenge.challengeId, 1, stored, assertion)
        assertEquals(2L, verifiedAuth.newSignCount)

        // Clone check: equal or lower signCount rejected when stored > 0
        val cloneChallenge = service.createAuthenticationChallenge(1, rpId, origin, requireUserVerification = true)
        val cloneAssertion = buildAssertion(credId, kp, "SHA256withECDSA", cloneChallenge.challengeBase64Url, rpId, origin, flags = 0x05, signCount = 2L)
        assertThrows<ApiException> {
            service.verifyAssertion(cloneChallenge.challengeId, 1, stored.copy(signCount = 2L), cloneAssertion)
        }

        // Missing UV rejected for passwordless sign-in
        val noUvChallenge = service.createAuthenticationChallenge(null, rpId, origin, requireUserVerification = true)
        val noUvAssertion = buildAssertion(credId, kp, "SHA256withECDSA", noUvChallenge.challengeBase64Url, rpId, origin, flags = 0x01, signCount = 5L)
        assertThrows<ApiException> {
            service.verifyAssertion(noUvChallenge.challengeId, 1, stored.copy(signCount = 2L), noUvAssertion)
        }
    }

    @Test
    fun `verifies RS256 and EdDSA passkeys and rejects wrong origin or rpId`() {
        // Ed25519 (EdDSA) with synced passkey signCount == 0
        val edKp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val edCredId = byteArrayOf(21, 22, 23, 24, 25, 26, 27, 28)
        val edCose = encodeEd25519Cose(edKp.public as EdECPublicKey)

        val edRegCh = service.createRegistrationChallenge(1, rpId, origin)
        val edReg = service.verifyRegistration(
            edRegCh.challengeId,
            1,
            buildRegistrationCredential(edCredId, edCose, edRegCh.challengeBase64Url, rpId, origin, flags = 0x5D, signCount = 0L),
        )
        assertEquals(WebAuthnService.ALG_EDDSA, edReg.algorithm)
        assertTrue(edReg.backupEligible && edReg.backedUp)

        val edStored = StoredPasskeyMaterial(edReg.credentialId, edReg.publicKeyCborBase64Url, edReg.algorithm, 0L)
        val edAuthCh = service.createAuthenticationChallenge(null, rpId, origin, requireUserVerification = true)
        val edAssertion = buildAssertion(edCredId, edKp, "Ed25519", edAuthCh.challengeBase64Url, rpId, origin, flags = 0x15, signCount = 0L)
        assertEquals(0L, service.verifyAssertion(edAuthCh.challengeId, 1, edStored, edAssertion).newSignCount)

        // RSA-2048 (RS256)
        val rsaKp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val rsaCredId = byteArrayOf(31, 32, 33, 34, 35, 36, 37, 38)
        val rsaCose = encodeRsaCose(rsaKp.public as RSAPublicKey)
        val rsaRegCh = service.createRegistrationChallenge(1, rpId, origin)
        val rsaReg = service.verifyRegistration(
            rsaRegCh.challengeId,
            1,
            buildRegistrationCredential(rsaCredId, rsaCose, rsaRegCh.challengeBase64Url, rpId, origin, flags = 0x45, signCount = 0L),
        )
        assertEquals(WebAuthnService.ALG_RS256, rsaReg.algorithm)

        val rsaStored = StoredPasskeyMaterial(rsaReg.credentialId, rsaReg.publicKeyCborBase64Url, rsaReg.algorithm, 0L)
        val rsaAuthCh = service.createAuthenticationChallenge(1, rpId, origin, requireUserVerification = false)
        val rsaAssertion = buildAssertion(rsaCredId, rsaKp, "SHA256withRSA", rsaAuthCh.challengeBase64Url, rpId, origin, flags = 0x01, signCount = 1L)
        assertEquals(1L, service.verifyAssertion(rsaAuthCh.challengeId, 1, rsaStored, rsaAssertion).newSignCount)

        // Wrong origin rejected
        val badOriginCh = service.createRegistrationChallenge(1, rpId, origin)
        assertThrows<ApiException> {
            service.verifyRegistration(
                badOriginCh.challengeId,
                1,
                buildRegistrationCredential(edCredId, edCose, badOriginCh.challengeBase64Url, rpId, "https://evil.example.com", flags = 0x45, signCount = 0L),
            )
        }

        // Wrong rpIdHash rejected
        val badRpCh = service.createRegistrationChallenge(1, rpId, origin)
        assertThrows<ApiException> {
            service.verifyRegistration(
                badRpCh.challengeId,
                1,
                buildRegistrationCredential(edCredId, edCose, badRpCh.challengeBase64Url, "other.example.com", origin, flags = 0x45, signCount = 0L),
            )
        }
    }

    companion object {
        fun buildRegistrationCredential(
            credId: ByteArray,
            coseKey: ByteArray,
            challenge: String,
            rpId: String,
            origin: String,
            flags: Int,
            signCount: Long,
        ): WebAuthnRegistrationCredential {
            val rpHash = MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray(Charsets.UTF_8))
            val authData = ByteArrayOutputStream().apply {
                write(rpHash)
                write(flags)
                write(ByteBuffer.allocate(4).putInt(signCount.toInt()).array())
                write(ByteArray(16)) // zero AAGUID
                write((credId.size ushr 8) and 0xFF)
                write(credId.size and 0xFF)
                write(credId)
                write(coseKey)
            }.toByteArray()

            val attestationObject = CborEncoder().apply {
                writeMapHeader(3)
                writeText("fmt"); writeText("none")
                writeText("attStmt"); writeMapHeader(0)
                writeText("authData"); writeBytes(authData)
            }.toByteArray()

            val clientData = """{"type":"webauthn.create","challenge":"$challenge","origin":"$origin"}"""
            val credIdB64 = WebAuthnService.b64UrlEncode(credId)
            return WebAuthnRegistrationCredential(
                id = credIdB64,
                rawId = credIdB64,
                response = WebAuthnRegistrationResponseDto(
                    clientDataJSON = WebAuthnService.b64UrlEncode(clientData.toByteArray(Charsets.UTF_8)),
                    attestationObject = WebAuthnService.b64UrlEncode(attestationObject),
                    transports = listOf("internal"),
                ),
            )
        }

        fun buildAssertion(
            credId: ByteArray,
            kp: KeyPair,
            jcaAlg: String,
            challenge: String,
            rpId: String,
            origin: String,
            flags: Int,
            signCount: Long,
        ): WebAuthnAssertionCredential {
            val rpHash = MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray(Charsets.UTF_8))
            val authData = ByteArrayOutputStream().apply {
                write(rpHash)
                write(flags)
                write(ByteBuffer.allocate(4).putInt(signCount.toInt()).array())
            }.toByteArray()
            val clientDataBytes = """{"type":"webauthn.get","challenge":"$challenge","origin":"$origin"}""".toByteArray(Charsets.UTF_8)
            val clientDataHash = MessageDigest.getInstance("SHA-256").digest(clientDataBytes)
            val signed = authData + clientDataHash
            val sig = Signature.getInstance(jcaAlg).apply {
                initSign(kp.private)
                update(signed)
            }.sign()

            val credIdB64 = WebAuthnService.b64UrlEncode(credId)
            return WebAuthnAssertionCredential(
                id = credIdB64,
                rawId = credIdB64,
                response = WebAuthnAssertionResponseDto(
                    clientDataJSON = WebAuthnService.b64UrlEncode(clientDataBytes),
                    authenticatorData = WebAuthnService.b64UrlEncode(authData),
                    signature = WebAuthnService.b64UrlEncode(sig),
                ),
            )
        }

        fun encodeEs256Cose(pub: ECPublicKey): ByteArray {
            val x = toFixedUnsigned(pub.w.affineX, 32)
            val y = toFixedUnsigned(pub.w.affineY, 32)
            return CborEncoder().apply {
                writeMapHeader(5)
                writeInt(1); writeInt(2)
                writeInt(3); writeInt(-7)
                writeInt(-1); writeInt(1)
                writeInt(-2); writeBytes(x)
                writeInt(-3); writeBytes(y)
            }.toByteArray()
        }

        fun encodeEd25519Cose(pub: EdECPublicKey): ByteArray {
            val yBe = toFixedUnsigned(pub.point.y, 32)
            val raw = yBe.reversedArray()
            if (pub.point.isXOdd) {
                raw[31] = (raw[31].toInt() or 0x80).toByte()
            }
            return CborEncoder().apply {
                writeMapHeader(4)
                writeInt(1); writeInt(1)
                writeInt(3); writeInt(-8)
                writeInt(-1); writeInt(6)
                writeInt(-2); writeBytes(raw)
            }.toByteArray()
        }

        fun encodeRsaCose(pub: RSAPublicKey): ByteArray {
            val n = stripLeadingZero(pub.modulus.toByteArray())
            val e = stripLeadingZero(pub.publicExponent.toByteArray())
            return CborEncoder().apply {
                writeMapHeader(4)
                writeInt(1); writeInt(3)
                writeInt(3); writeInt(-257)
                writeInt(-1); writeBytes(n)
                writeInt(-2); writeBytes(e)
            }.toByteArray()
        }

        private fun toFixedUnsigned(value: BigInteger, size: Int): ByteArray {
            val raw = stripLeadingZero(value.toByteArray())
            if (raw.size == size) return raw
            val out = ByteArray(size)
            System.arraycopy(raw, 0, out, size - raw.size, raw.size)
            return out
        }

        private fun stripLeadingZero(bytes: ByteArray): ByteArray =
            if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
    }
}

class CborEncoder {
    private val out = ByteArrayOutputStream()

    fun writeInt(value: Long) {
        if (value >= 0) writeHeader(0, value) else writeHeader(1, -1L - value)
    }

    fun writeBytes(bytes: ByteArray) {
        writeHeader(2, bytes.size.toLong())
        out.write(bytes)
    }

    fun writeText(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeHeader(3, bytes.size.toLong())
        out.write(bytes)
    }

    fun writeMapHeader(count: Int) {
        writeHeader(5, count.toLong())
    }

    private fun writeHeader(major: Int, value: Long) {
        val prefix = major shl 5
        when {
            value < 24 -> out.write(prefix or value.toInt())
            value <= 0xFF -> {
                out.write(prefix or 24)
                out.write(value.toInt())
            }
            value <= 0xFFFF -> {
                out.write(prefix or 25)
                out.write((value ushr 8).toInt() and 0xFF)
                out.write(value.toInt() and 0xFF)
            }
            else -> {
                out.write(prefix or 26)
                out.write(ByteBuffer.allocate(4).putInt(value.toInt()).array())
            }
        }
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}
