package dev.simplepbx

import dev.simplepbx.security.TotpService
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TotpServiceTest {
    private val service = TotpService("0123456789abcdef0123456789abcdef0123456789abcdef")

    @Test
    fun `matches RFC 6238 SHA-1 test vectors and enforces replay window`() {
        // RFC 6238 Appendix B official ASCII test vector (20 bytes)
        val secretBase32 = TotpService.encodeBase32("12345678901234567890".toByteArray(Charsets.US_ASCII)) // secret-scan:allow
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", secretBase32)

        val codeAt59 = service.computeCode(secretBase32, 59L / 30L)
        assertEquals("287082", codeAt59)

        val matchedStep = service.verifyCode(secretBase32, "287082", nowEpochSeconds = 59L)
        assertEquals(1L, matchedStep)

        // Adjacent +/- 1 step is allowed
        assertEquals(1L, service.verifyCode(secretBase32, "287082", nowEpochSeconds = 89L))
        // Step outside +/- 1 is rejected
        assertNull(service.verifyCode(secretBase32, "287082", nowEpochSeconds = 120L))

        // Replay of the same or older step is rejected
        assertNull(service.verifyCode(secretBase32, "287082", nowEpochSeconds = 59L, lastUsedStep = 1L))
        assertNull(service.verifyCode(secretBase32, "287082", nowEpochSeconds = 89L, lastUsedStep = 1L))
    }

    @Test
    fun `encrypts and decrypts TOTP secret with AES-GCM`() {
        val secret = service.generateSecret()
        assertEquals(32, secret.length)

        val enc1 = service.encryptSecret(secret)
        val enc2 = service.encryptSecret(secret)
        assertTrue(enc1.startsWith("enc:v1:"))
        assertNotEquals(enc1, enc2)
        assertEquals(secret, service.decryptSecret(enc1))
        assertEquals(secret, service.decryptSecret(enc2))
    }

    @Test
    fun `generates local QR matrix and verifies recovery codes`() {
        val secret = service.generateSecret()
        val uri = service.buildOtpAuthUri("admin", secret)
        assertTrue(uri.startsWith("otpauth://totp/SimplePBX%20admin") || uri.startsWith("otpauth://totp/SimplePBX%3Aadmin"))
        val modules = service.generateQrModules(uri)
        assertTrue(modules.size >= 21)
        assertTrue(modules.all { it.length == modules.size && it.all { c -> c == '0' || c == '1' } })

        val codes = service.generateRecoveryCodes()
        assertEquals(8, codes.size)
        assertEquals(8, codes.toSet().size)
        val first = codes.first()
        val hash = service.hashRecoveryCode(first)
        assertTrue(service.verifyRecoveryCode(first.lowercase().replace("-", " "), hash))
        assertTrue(!service.verifyRecoveryCode("AAAA-BBBB", hash))
        assertNotNull(service.getPendingSetup(1).let { service.storePendingSetup(1, secret); service.getPendingSetup(1) })
    }
}
