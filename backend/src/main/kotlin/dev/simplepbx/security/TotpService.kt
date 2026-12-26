package dev.simplepbx.security

import at.favre.lib.crypto.bcrypt.BCrypt
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dev.simplepbx.domain.ApiException
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class PendingTwoFactorLogin(
    val userId: Int,
    val username: String,
    val tokenVersion: Int,
    val clientIp: String,
    val totpEnabled: Boolean,
    val hasPasskeys: Boolean,
    val expiresAtMs: Long,
    var attempts: Int = 0,
)

class TotpService(jwtSecret: String) {
    private val random = SecureRandom()
    private val aesKey = SecretKeySpec(
        MessageDigest.getInstance("SHA-256")
            .digest("simplepbx-totp-v1:$jwtSecret".toByteArray(StandardCharsets.UTF_8)),
        "AES",
    )

    private val pendingSetups = ConcurrentHashMap<Int, Pair<String, Long>>()
    private val pendingLogins = ConcurrentHashMap<String, PendingTwoFactorLogin>()

    fun generateSecret(): String {
        val bytes = ByteArray(20)
        random.nextBytes(bytes)
        return encodeBase32(bytes)
    }

    fun encryptSecret(plainBase32: String): String {
        val iv = ByteArray(GCM_IV_LENGTH)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plainBase32.toByteArray(StandardCharsets.UTF_8))
        val packed = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, packed, 0, iv.size)
        System.arraycopy(ciphertext, 0, packed, iv.size, ciphertext.size)
        return ENCRYPTED_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(packed)
    }

    fun decryptSecret(stored: String): String {
        require(stored.startsWith(ENCRYPTED_PREFIX)) { "Unsupported TOTP secret format" }
        val packed = Base64.getUrlDecoder().decode(stored.removePrefix(ENCRYPTED_PREFIX))
        require(packed.size > GCM_IV_LENGTH) { "Invalid encrypted TOTP secret payload" }
        val iv = packed.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = packed.copyOfRange(GCM_IV_LENGTH, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }

    fun computeCode(secretBase32: String, step: Long): String {
        val keyBytes = decodeBase32(secretBase32)
        val data = ByteBuffer.allocate(8).putLong(step).array()
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA1"))
        val hash = mac.doFinal(data)
        val offset = hash[hash.size - 1].toInt() and 0x0F
        val binary =
            ((hash[offset].toInt() and 0x7F) shl 24) or
                ((hash[offset + 1].toInt() and 0xFF) shl 16) or
                ((hash[offset + 2].toInt() and 0xFF) shl 8) or
                (hash[offset + 3].toInt() and 0xFF)
        val otp = binary % 1_000_000
        return otp.toString().padStart(CODE_DIGITS, '0')
    }

    /**
     * Verifies a 6-digit RFC 6238 TOTP code within +/-1 step window, enforcing monotonic replay protection.
     * Returns the matched time step on success, or null on mismatch / replay.
     */
    fun verifyCode(
        secretBase32: String,
        rawCode: String,
        nowEpochSeconds: Long = Instant.now().epochSecond,
        lastUsedStep: Long? = null,
    ): Long? {
        val normalized = rawCode.filter { !it.isWhitespace() && it != '-' }
        if (normalized.length != CODE_DIGITS || !normalized.all { it.isDigit() }) {
            return null
        }
        val currentStep = nowEpochSeconds / PERIOD_SECONDS
        val candidateBytes = normalized.toByteArray(StandardCharsets.US_ASCII)
        var matchedStep: Long? = null
        for (offset in -ALLOWED_WINDOW_STEPS..ALLOWED_WINDOW_STEPS) {
            val step = currentStep + offset
            if (step < 0) continue
            if (lastUsedStep != null && step <= lastUsedStep) continue
            val expectedBytes = computeCode(secretBase32, step).toByteArray(StandardCharsets.US_ASCII)
            if (MessageDigest.isEqual(candidateBytes, expectedBytes) && matchedStep == null) {
                matchedStep = step
            }
        }
        return matchedStep
    }

    fun buildOtpAuthUri(username: String, secretBase32: String, issuer: String = "SimplePBX"): String {
        val encIssuer = urlEncode(issuer)
        val encLabel = urlEncode("$issuer:$username")
        return "otpauth://totp/$encLabel?secret=$secretBase32&issuer=$encIssuer&algorithm=SHA1&digits=$CODE_DIGITS&period=$PERIOD_SECONDS"
    }

    fun generateQrModules(uri: String): List<String> {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 0, 0, hints)
        return List(matrix.height) { y ->
            buildString(matrix.width) {
                for (x in 0 until matrix.width) {
                    append(if (matrix.get(x, y)) '1' else '0')
                }
            }
        }
    }

    fun generateRecoveryCodes(count: Int = RECOVERY_CODE_COUNT): List<String> =
        List(count) {
            val first = buildString(4) { repeat(4) { append(RECOVERY_ALPHABET[random.nextInt(RECOVERY_ALPHABET.length)]) } }
            val second = buildString(4) { repeat(4) { append(RECOVERY_ALPHABET[random.nextInt(RECOVERY_ALPHABET.length)]) } }
            "$first-$second"
        }

    fun normalizeRecoveryCode(raw: String): String =
        raw.trim().uppercase().filter { it.isLetterOrDigit() }

    fun hashRecoveryCode(rawCode: String): String {
        val normalized = normalizeRecoveryCode(rawCode)
        return BCrypt.withDefaults().hashToString(RECOVERY_BCRYPT_COST, normalized.toCharArray())
    }

    fun verifyRecoveryCode(rawCode: String, hash: String): Boolean {
        val normalized = normalizeRecoveryCode(rawCode)
        if (normalized.length != 8 || hash.isEmpty()) return false
        return BCrypt.verifyer().verify(normalized.toCharArray(), hash).verified
    }

    // Pending TOTP setup store (10-minute TTL, bounded)
    fun storePendingSetup(userId: Int, secretBase32: String) {
        val now = System.currentTimeMillis()
        cleanupPendingSetups(now)
        pendingSetups[userId] = secretBase32 to (now + SETUP_TTL_MS)
    }

    fun getPendingSetup(userId: Int): String? {
        val now = System.currentTimeMillis()
        val entry = pendingSetups[userId] ?: return null
        if (entry.second < now) {
            pendingSetups.remove(userId)
            return null
        }
        return entry.first
    }

    fun clearPendingSetup(userId: Int) {
        pendingSetups.remove(userId)
    }

    // Pending 2FA login challenge store (5-minute TTL, max 5 failed attempts, bounded)
    fun createPendingLogin(
        userId: Int,
        username: String,
        tokenVersion: Int,
        clientIp: String,
        totpEnabled: Boolean,
        hasPasskeys: Boolean,
    ): String {
        val now = System.currentTimeMillis()
        cleanupPendingLogins(now)
        val tokenBytes = ByteArray(32)
        random.nextBytes(tokenBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        pendingLogins[token] = PendingTwoFactorLogin(
            userId = userId,
            username = username,
            tokenVersion = tokenVersion,
            clientIp = clientIp,
            totpEnabled = totpEnabled,
            hasPasskeys = hasPasskeys,
            expiresAtMs = now + LOGIN_CHALLENGE_TTL_MS,
        )
        return token
    }

    fun getPendingLogin(token: String, clientIp: String): PendingTwoFactorLogin? {
        val now = System.currentTimeMillis()
        val pending = pendingLogins[token] ?: return null
        if (pending.expiresAtMs < now || pending.attempts >= MAX_LOGIN_ATTEMPTS) {
            pendingLogins.remove(token)
            return null
        }
        if (!MessageDigest.isEqual(
                pending.clientIp.toByteArray(StandardCharsets.UTF_8),
                clientIp.toByteArray(StandardCharsets.UTF_8),
            )
        ) {
            return null
        }
        return pending
    }

    fun recordFailedLoginAttempt(token: String) {
        val pending = pendingLogins[token] ?: return
        synchronized(pending) {
            pending.attempts += 1
            if (pending.attempts >= MAX_LOGIN_ATTEMPTS) {
                pendingLogins.remove(token)
            }
        }
    }

    fun consumePendingLogin(token: String): PendingTwoFactorLogin? = pendingLogins.remove(token)

    private fun cleanupPendingSetups(now: Long) {
        if (pendingSetups.size > MAX_STORE_ENTRIES) {
            pendingSetups.entries.removeIf { (_, v) -> v.second < now }
            if (pendingSetups.size > MAX_STORE_ENTRIES) {
                throw ApiException.TooManyRequests("Too many pending 2FA setup requests. Please try again later.")
            }
        }
    }

    private fun cleanupPendingLogins(now: Long) {
        if (pendingLogins.size > MAX_STORE_ENTRIES) {
            pendingLogins.entries.removeIf { (_, v) -> v.expiresAtMs < now || v.attempts >= MAX_LOGIN_ATTEMPTS }
            if (pendingLogins.size > MAX_STORE_ENTRIES) {
                throw ApiException.TooManyRequests("Too many pending 2FA login attempts. Please try again later.")
            }
        }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    companion object {
        private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        private const val RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val ENCRYPTED_PREFIX = "enc:v1:"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val PERIOD_SECONDS = 30L
        private const val CODE_DIGITS = 6
        private const val ALLOWED_WINDOW_STEPS = 1L
        private const val RECOVERY_CODE_COUNT = 8
        private const val RECOVERY_BCRYPT_COST = 10
        private const val SETUP_TTL_MS = 10 * 60 * 1000L
        private const val LOGIN_CHALLENGE_TTL_MS = 5 * 60 * 1000L
        private const val MAX_LOGIN_ATTEMPTS = 5
        private const val MAX_STORE_ENTRIES = 2_000

        fun encodeBase32(data: ByteArray): String {
            if (data.isEmpty()) return ""
            val out = StringBuilder((data.size * 8 + 4) / 5)
            var buffer = 0
            var bitsLeft = 0
            for (b in data) {
                buffer = (buffer shl 8) or (b.toInt() and 0xFF)
                bitsLeft += 8
                while (bitsLeft >= 5) {
                    val idx = (buffer shr (bitsLeft - 5)) and 0x1F
                    out.append(BASE32_ALPHABET[idx])
                    bitsLeft -= 5
                }
            }
            if (bitsLeft > 0) {
                val idx = (buffer shl (5 - bitsLeft)) and 0x1F
                out.append(BASE32_ALPHABET[idx])
            }
            return out.toString()
        }

        fun decodeBase32(input: String): ByteArray {
            val cleaned = input.trim().uppercase().filter { it != '=' && it != ' ' && it != '-' }
            if (cleaned.isEmpty()) return ByteArray(0)
            val out = ByteArray((cleaned.length * 5) / 8)
            var buffer = 0
            var bitsLeft = 0
            var outIdx = 0
            for (ch in cleaned) {
                val value = BASE32_ALPHABET.indexOf(ch)
                if (value < 0) {
                    throw IllegalArgumentException("Invalid Base32 character")
                }
                buffer = (buffer shl 5) or value
                bitsLeft += 5
                if (bitsLeft >= 8) {
                    out[outIdx++] = ((buffer shr (bitsLeft - 8)) and 0xFF).toByte()
                    bitsLeft -= 8
                }
            }
            return if (outIdx == out.size) out else out.copyOf(outIdx)
        }
    }
}
