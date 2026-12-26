package dev.simplepbx.security

import dev.simplepbx.config.AppConfig
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.WebAuthnAssertionCredential
import dev.simplepbx.domain.WebAuthnRegistrationCredential
import io.ktor.http.Url
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.EdECPoint
import java.security.spec.EdECPublicKeySpec
import java.security.spec.NamedParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

data class WebAuthnRpContext(
    val rpId: String,
    val expectedOrigin: String,
)

data class StoredPasskeyMaterial(
    val credentialId: String,
    val publicKeyCborBase64Url: String,
    val algorithm: Int,
    val signCount: Long,
)

data class VerifiedPasskeyRegistration(
    val credentialId: String,
    val publicKeyCborBase64Url: String,
    val algorithm: Int,
    val signCount: Long,
    val aaguid: String,
    val backupEligible: Boolean,
    val backedUp: Boolean,
    val transports: String,
)

data class VerifiedPasskeyAssertion(
    val newSignCount: Long,
    val backedUp: Boolean,
)

data class PendingWebAuthnChallenge(
    val challengeId: String,
    val challengeBytes: ByteArray,
    val challengeBase64Url: String,
    val rpId: String,
    val expectedOrigin: String,
    val purpose: String, // "registration" | "authentication"
    val userId: Int?,
    val requireUserVerification: Boolean,
    val expiresAtMs: Long,
)

class WebAuthnService {
    private val random = SecureRandom()
    private val challenges = ConcurrentHashMap<String, PendingWebAuthnChallenge>()
    private val json = Json { ignoreUnknownKeys = true }

    fun resolveContext(call: ApplicationCall, config: AppConfig): WebAuthnRpContext {
        validateOrigin(call, config)
        val originHeader = call.request.headers["Origin"]?.trim()?.trimEnd('/')
        val candidateOrigin = if (!originHeader.isNullOrEmpty()) {
            normalizeOrigin(originHeader)
                ?: throw ApiException.BadRequest("Invalid Origin header", "WEBAUTHN_INVALID_ORIGIN")
        } else {
            val hostHeader = call.request.headers["Host"]?.trim()
            val scheme = if (config.cookieSecure || call.request.origin.scheme.equals("https", ignoreCase = true)) {
                "https"
            } else {
                call.request.origin.scheme.lowercase()
            }
            if (!hostHeader.isNullOrEmpty()) {
                normalizeOrigin("$scheme://$hostHeader")
                    ?: throw ApiException.BadRequest("Invalid Host header", "WEBAUTHN_INVALID_ORIGIN")
            } else {
                val port = call.request.origin.serverPort
                val host = call.request.origin.serverHost.lowercase()
                val portSuffix = if ((scheme == "http" && port != 80) || (scheme == "https" && port != 443)) ":$port" else ""
                "$scheme://$host$portSuffix"
            }
        }

        val parsed = runCatching { Url(candidateOrigin) }.getOrNull()
            ?: throw ApiException.BadRequest("Unable to parse request origin", "WEBAUTHN_INVALID_ORIGIN")
        val rpId = parsed.host.lowercase().trim('[', ']')
        if (rpId.isEmpty() || isIpLiteral(rpId)) {
            throw ApiException.BadRequest(
                "Passkeys require a domain name (or localhost), not a raw IP address",
                "WEBAUTHN_DOMAIN_REQUIRED",
            )
        }
        return WebAuthnRpContext(rpId = rpId, expectedOrigin = candidateOrigin)
    }

    fun createRegistrationChallenge(
        userId: Int,
        rpId: String,
        expectedOrigin: String,
    ): PendingWebAuthnChallenge = createChallenge(
        rpId = rpId,
        expectedOrigin = expectedOrigin,
        purpose = PURPOSE_REGISTRATION,
        userId = userId,
        requireUserVerification = false,
    )

    fun createAuthenticationChallenge(
        userId: Int?,
        rpId: String,
        expectedOrigin: String,
        requireUserVerification: Boolean,
    ): PendingWebAuthnChallenge = createChallenge(
        rpId = rpId,
        expectedOrigin = expectedOrigin,
        purpose = PURPOSE_AUTHENTICATION,
        userId = userId,
        requireUserVerification = requireUserVerification,
    )

    private fun createChallenge(
        rpId: String,
        expectedOrigin: String,
        purpose: String,
        userId: Int?,
        requireUserVerification: Boolean,
    ): PendingWebAuthnChallenge {
        val now = System.currentTimeMillis()
        cleanupChallenges(now)

        val idBytes = ByteArray(24)
        val challengeBytes = ByteArray(32)
        random.nextBytes(idBytes)
        random.nextBytes(challengeBytes)
        val entry = PendingWebAuthnChallenge(
            challengeId = b64UrlEncode(idBytes),
            challengeBytes = challengeBytes,
            challengeBase64Url = b64UrlEncode(challengeBytes),
            rpId = rpId,
            expectedOrigin = expectedOrigin,
            purpose = purpose,
            userId = userId,
            requireUserVerification = requireUserVerification,
            expiresAtMs = now + CHALLENGE_TTL_MS,
        )
        challenges[entry.challengeId] = entry
        return entry
    }

    private fun consumeChallenge(challengeId: String, expectedPurpose: String): PendingWebAuthnChallenge {
        val entry = challenges.remove(challengeId)
            ?: throw ApiException.Unauthorized("Passkey challenge is invalid or expired", "WEBAUTHN_INVALID_CHALLENGE")
        if (entry.expiresAtMs < System.currentTimeMillis()) {
            throw ApiException.Unauthorized("Passkey challenge has expired", "WEBAUTHN_INVALID_CHALLENGE")
        }
        if (entry.purpose != expectedPurpose) {
            throw ApiException.BadRequest("Invalid passkey challenge type", "WEBAUTHN_INVALID_CHALLENGE")
        }
        return entry
    }

    fun verifyRegistration(
        challengeId: String,
        userId: Int,
        credential: WebAuthnRegistrationCredential,
    ): VerifiedPasskeyRegistration {
        val pending = consumeChallenge(challengeId, PURPOSE_REGISTRATION)
        if (pending.userId != userId) {
            throw ApiException.Forbidden("Passkey challenge does not belong to this user", "WEBAUTHN_INVALID_CHALLENGE")
        }
        if (credential.id.isBlank() || credential.rawId.isBlank()) {
            throw ApiException.BadRequest("Missing credential identifier", "WEBAUTHN_INVALID_CREDENTIAL")
        }

        val rawIdBytes = decodeBase64Url(credential.rawId, "rawId")
        val idBytes = decodeBase64Url(credential.id, "id")
        if (!MessageDigest.isEqual(rawIdBytes, idBytes)) {
            throw ApiException.BadRequest("Credential ID mismatch", "WEBAUTHN_INVALID_CREDENTIAL")
        }

        val clientDataBytes = decodeBase64Url(credential.response.clientDataJSON, "clientDataJSON")
        verifyClientData(
            clientDataBytes = clientDataBytes,
            expectedType = "webauthn.create",
            expectedChallenge = pending.challengeBase64Url,
            expectedOrigin = pending.expectedOrigin,
        )

        val attestationBytes = decodeBase64Url(credential.response.attestationObject, "attestationObject")
        val (attestationVal, _) = try {
            CborDecoder(attestationBytes).decode()
        } catch (e: IllegalArgumentException) {
            throw ApiException.BadRequest("Malformed attestationObject CBOR: ${e.message}", "WEBAUTHN_INVALID_ATTESTATION")
        }
        val attestationMap = attestationVal as? Map<*, *>
            ?: throw ApiException.BadRequest("Invalid attestationObject structure", "WEBAUTHN_INVALID_ATTESTATION")
        val authData = attestationMap["authData"] as? ByteArray
            ?: throw ApiException.BadRequest("Missing authData in attestationObject", "WEBAUTHN_INVALID_ATTESTATION")

        if (authData.size < 55) {
            throw ApiException.BadRequest("Truncated authenticatorData", "WEBAUTHN_INVALID_ATTESTATION")
        }
        verifyRpIdHash(authData, pending.rpId)

        val flags = authData[32].toInt() and 0xFF
        val userPresent = (flags and FLAG_UP) != 0
        val attestedCredPresent = (flags and FLAG_AT) != 0
        val backupEligible = (flags and FLAG_BE) != 0
        val backedUp = (flags and FLAG_BS) != 0
        if (!userPresent) {
            throw ApiException.BadRequest("User presence flag missing", "WEBAUTHN_USER_NOT_PRESENT")
        }
        if (!attestedCredPresent) {
            throw ApiException.BadRequest("Attested credential data missing", "WEBAUTHN_INVALID_ATTESTATION")
        }

        val signCount = readUint32(authData, 33)
        val aaguidBytes = authData.copyOfRange(37, 53)
        val aaguid = formatAaguid(aaguidBytes)
        val credIdLen = ((authData[53].toInt() and 0xFF) shl 8) or (authData[54].toInt() and 0xFF)
        if (credIdLen <= 0 || 55 + credIdLen >= authData.size) {
            throw ApiException.BadRequest("Invalid attested credential ID length", "WEBAUTHN_INVALID_ATTESTATION")
        }
        val attestedCredId = authData.copyOfRange(55, 55 + credIdLen)
        if (!MessageDigest.isEqual(attestedCredId, rawIdBytes)) {
            throw ApiException.BadRequest("Attested credential ID mismatch", "WEBAUTHN_INVALID_CREDENTIAL")
        }

        val coseStart = 55 + credIdLen
        val (coseVal, coseEnd) = try {
            CborDecoder(authData, coseStart).decode()
        } catch (e: IllegalArgumentException) {
            throw ApiException.BadRequest("Malformed COSE public key: ${e.message}", "WEBAUTHN_UNSUPPORTED_KEY")
        }
        val coseMap = coseVal as? Map<*, *>
            ?: throw ApiException.BadRequest("COSE public key must be a CBOR map", "WEBAUTHN_UNSUPPORTED_KEY")
        val (_, algorithm) = parseCosePublicKey(coseMap)
        val normalizedCose = authData.copyOfRange(coseStart, coseEnd)

        val transports = credential.response.transports
            .map { it.trim().lowercase() }
            .filter { it in ALLOWED_TRANSPORTS }
            .distinct()
            .joinToString(",")

        return VerifiedPasskeyRegistration(
            credentialId = b64UrlEncode(attestedCredId),
            publicKeyCborBase64Url = b64UrlEncode(normalizedCose),
            algorithm = algorithm,
            signCount = signCount,
            aaguid = aaguid,
            backupEligible = backupEligible,
            backedUp = backedUp,
            transports = transports,
        )
    }

    fun verifyAssertion(
        challengeId: String,
        expectedUserId: Int?,
        stored: StoredPasskeyMaterial,
        assertion: WebAuthnAssertionCredential,
    ): VerifiedPasskeyAssertion {
        val pending = consumeChallenge(challengeId, PURPOSE_AUTHENTICATION)
        if (pending.userId != null && expectedUserId != null && pending.userId != expectedUserId) {
            throw ApiException.Unauthorized("Passkey challenge user mismatch", "WEBAUTHN_INVALID_CHALLENGE")
        }
        val rawIdBytes = decodeBase64Url(assertion.rawId, "rawId")
        val idBytes = decodeBase64Url(assertion.id, "id")
        if (!MessageDigest.isEqual(rawIdBytes, idBytes)) {
            throw ApiException.Unauthorized("Credential ID mismatch", "WEBAUTHN_INVALID_CREDENTIAL")
        }
        val expectedCredBytes = decodeBase64Url(stored.credentialId, "storedCredentialId")
        if (!MessageDigest.isEqual(rawIdBytes, expectedCredBytes)) {
            throw ApiException.Unauthorized("Credential mismatch", "WEBAUTHN_INVALID_CREDENTIAL")
        }

        val clientDataBytes = decodeBase64Url(assertion.response.clientDataJSON, "clientDataJSON")
        verifyClientData(
            clientDataBytes = clientDataBytes,
            expectedType = "webauthn.get",
            expectedChallenge = pending.challengeBase64Url,
            expectedOrigin = pending.expectedOrigin,
        )

        val authData = decodeBase64Url(assertion.response.authenticatorData, "authenticatorData")
        if (authData.size < 37) {
            throw ApiException.Unauthorized("Truncated authenticatorData", "WEBAUTHN_INVALID_ASSERTION")
        }
        verifyRpIdHash(authData, pending.rpId)

        val flags = authData[32].toInt() and 0xFF
        val userPresent = (flags and FLAG_UP) != 0
        val userVerified = (flags and FLAG_UV) != 0
        val backedUp = (flags and FLAG_BS) != 0
        if (!userPresent) {
            throw ApiException.Unauthorized("User presence flag missing", "WEBAUTHN_USER_NOT_PRESENT")
        }
        if (pending.requireUserVerification && !userVerified) {
            throw ApiException.Unauthorized("User verification is required for passwordless passkey sign-in", "WEBAUTHN_UV_REQUIRED")
        }

        val newSignCount = readUint32(authData, 33)
        // Per W3C WebAuthn §7.2.21, allow both 0 (synced passkeys) otherwise require strict increase.
        if ((stored.signCount > 0L || newSignCount > 0L) && newSignCount <= stored.signCount) {
            throw ApiException.Unauthorized("Authenticator signature counter did not advance", "WEBAUTHN_CLONED_KEY")
        }

        val coseBytes = decodeBase64Url(stored.publicKeyCborBase64Url, "publicKeyCbor")
        val (coseVal, _) = try {
            CborDecoder(coseBytes).decode()
        } catch (e: IllegalArgumentException) {
            throw ApiException.Unauthorized("Stored public key is corrupted", "WEBAUTHN_INVALID_KEY")
        }
        val coseMap = coseVal as? Map<*, *>
            ?: throw ApiException.Unauthorized("Stored public key is invalid", "WEBAUTHN_INVALID_KEY")
        val (publicKey, algorithm) = parseCosePublicKey(coseMap)

        val clientDataHash = MessageDigest.getInstance("SHA-256").digest(clientDataBytes)
        val signedPayload = ByteArray(authData.size + clientDataHash.size)
        System.arraycopy(authData, 0, signedPayload, 0, authData.size)
        System.arraycopy(clientDataHash, 0, signedPayload, authData.size, clientDataHash.size)

        val signatureBytes = decodeBase64Url(assertion.response.signature, "signature")
        val jcaAlg = when (algorithm) {
            ALG_ES256 -> "SHA256withECDSA"
            ALG_EDDSA -> "Ed25519"
            ALG_RS256 -> "SHA256withRSA"
            else -> throw ApiException.Unauthorized("Unsupported passkey algorithm", "WEBAUTHN_UNSUPPORTED_KEY")
        }
        val verified = runCatching {
            val sig = Signature.getInstance(jcaAlg)
            sig.initVerify(publicKey)
            sig.update(signedPayload)
            sig.verify(signatureBytes)
        }.getOrDefault(false)
        if (!verified) {
            throw ApiException.Unauthorized("Invalid passkey signature", "WEBAUTHN_INVALID_SIGNATURE")
        }

        return VerifiedPasskeyAssertion(newSignCount = newSignCount, backedUp = backedUp)
    }

    private fun verifyClientData(
        clientDataBytes: ByteArray,
        expectedType: String,
        expectedChallenge: String,
        expectedOrigin: String,
    ) {
        val obj = runCatching {
            json.parseToJsonElement(String(clientDataBytes, StandardCharsets.UTF_8)).jsonObject
        }.getOrNull() ?: throw ApiException.BadRequest("Invalid clientDataJSON", "WEBAUTHN_INVALID_CLIENT_DATA")

        val type = obj["type"]?.jsonPrimitive?.content
        if (type != expectedType) {
            throw ApiException.BadRequest("Unexpected WebAuthn ceremony type", "WEBAUTHN_INVALID_CLIENT_DATA")
        }
        val challenge = obj["challenge"]?.jsonPrimitive?.content.orEmpty()
        if (!MessageDigest.isEqual(
                challenge.toByteArray(StandardCharsets.UTF_8),
                expectedChallenge.toByteArray(StandardCharsets.UTF_8),
            )
        ) {
            throw ApiException.Unauthorized("WebAuthn challenge mismatch", "WEBAUTHN_INVALID_CHALLENGE")
        }
        val origin = obj["origin"]?.jsonPrimitive?.content?.let(::normalizeOrigin)
        if (origin == null || origin != expectedOrigin) {
            throw ApiException.Forbidden("WebAuthn origin mismatch", "WEBAUTHN_ORIGIN_MISMATCH")
        }
        val crossOrigin = obj["crossOrigin"]?.jsonPrimitive?.booleanOrNull ?: false
        if (crossOrigin) {
            throw ApiException.Forbidden("Cross-origin WebAuthn ceremonies are rejected", "WEBAUTHN_ORIGIN_MISMATCH")
        }
    }

    private fun verifyRpIdHash(authData: ByteArray, rpId: String) {
        val expectedHash = MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray(StandardCharsets.UTF_8))
        val actualHash = authData.copyOfRange(0, 32)
        if (!MessageDigest.isEqual(expectedHash, actualHash)) {
            throw ApiException.Forbidden("WebAuthn RP ID hash mismatch", "WEBAUTHN_RP_MISMATCH")
        }
    }

    private fun cleanupChallenges(now: Long) {
        if (challenges.size > MAX_CHALLENGES) {
            challenges.entries.removeIf { (_, v) -> v.expiresAtMs < now }
            if (challenges.size > MAX_CHALLENGES) {
                throw ApiException.TooManyRequests("Too many active passkey challenges. Please try again later.")
            }
        }
    }

    companion object {
        const val ALG_ES256 = -7
        const val ALG_EDDSA = -8
        const val ALG_RS256 = -257

        private const val PURPOSE_REGISTRATION = "registration"
        private const val PURPOSE_AUTHENTICATION = "authentication"
        private const val CHALLENGE_TTL_MS = 5 * 60 * 1000L
        private const val MAX_CHALLENGES = 2_000

        private const val FLAG_UP = 0x01
        private const val FLAG_UV = 0x04
        private const val FLAG_BE = 0x08
        private const val FLAG_BS = 0x10
        private const val FLAG_AT = 0x40

        private val ALLOWED_TRANSPORTS = setOf("usb", "nfc", "ble", "internal", "hybrid", "smart-card")

        fun b64UrlEncode(bytes: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        fun decodeBase64Url(value: String, field: String): ByteArray {
            if (value.isBlank() || value.length > 16_384) {
                throw ApiException.BadRequest("Invalid base64url field '$field'", "WEBAUTHN_INVALID_ENCODING")
            }
            return try {
                Base64.getUrlDecoder().decode(value.trim())
            } catch (_: IllegalArgumentException) {
                throw ApiException.BadRequest("Malformed base64url field '$field'", "WEBAUTHN_INVALID_ENCODING")
            }
        }

        private fun normalizeOrigin(raw: String): String? = runCatching {
            val parsed = Url(raw.trim().trimEnd('/'))
            val scheme = parsed.protocol.name.lowercase()
            if (scheme != "http" && scheme != "https") return@runCatching null
            val port = parsed.specifiedPort
            val defaultPort = parsed.protocol.defaultPort
            buildString {
                append(scheme).append("://").append(parsed.host.lowercase())
                if (port > 0 && port != defaultPort) {
                    append(':').append(port)
                }
            }
        }.getOrNull()

        private fun isIpLiteral(host: String): Boolean {
            if (host.contains(':')) return true // IPv6 literal
            val parts = host.split('.')
            return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } && (p.toIntOrNull() in 0..255) }
        }

        private fun readUint32(bytes: ByteArray, offset: Int): Long =
            ByteBuffer.wrap(bytes, offset, 4).int.toLong() and 0xFFFFFFFFL

        private fun formatAaguid(bytes: ByteArray): String {
            if (bytes.size != 16) return ""
            val hex = bytes.joinToString("") { "%02x".format(it) }
            return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
        }

        fun parseCosePublicKey(coseMap: Map<*, *>): Pair<PublicKey, Int> {
            val kty = (coseMap[1L] as? Number)?.toInt()
                ?: throw ApiException.BadRequest("COSE key missing kty", "WEBAUTHN_UNSUPPORTED_KEY")
            val alg = (coseMap[3L] as? Number)?.toInt()
                ?: throw ApiException.BadRequest("COSE key missing alg", "WEBAUTHN_UNSUPPORTED_KEY")

            return when {
                kty == 2 && alg == ALG_ES256 -> {
                    val crv = (coseMap[-1L] as? Number)?.toInt()
                    if (crv != 1) throw ApiException.BadRequest("Unsupported EC curve (expected P-256)", "WEBAUTHN_UNSUPPORTED_KEY")
                    val x = coseMap[-2L] as? ByteArray
                        ?: throw ApiException.BadRequest("EC key missing x coordinate", "WEBAUTHN_UNSUPPORTED_KEY")
                    val y = coseMap[-3L] as? ByteArray
                        ?: throw ApiException.BadRequest("EC key missing y coordinate", "WEBAUTHN_UNSUPPORTED_KEY")
                    if (x.size != 32 || y.size != 32) {
                        throw ApiException.BadRequest("Invalid P-256 coordinate length", "WEBAUTHN_UNSUPPORTED_KEY")
                    }
                    val params = AlgorithmParameters.getInstance("EC")
                    params.init(ECGenParameterSpec("secp256r1"))
                    val ecSpec = params.getParameterSpec(ECParameterSpec::class.java)
                    val pubKey = KeyFactory.getInstance("EC")
                        .generatePublic(ECPublicKeySpec(ECPoint(BigInteger(1, x), BigInteger(1, y)), ecSpec))
                    pubKey to ALG_ES256
                }

                kty == 1 && alg == ALG_EDDSA -> {
                    val crv = (coseMap[-1L] as? Number)?.toInt()
                    if (crv != 6) throw ApiException.BadRequest("Unsupported OKP curve (expected Ed25519)", "WEBAUTHN_UNSUPPORTED_KEY")
                    val raw = coseMap[-2L] as? ByteArray
                        ?: throw ApiException.BadRequest("Ed25519 key missing x coordinate", "WEBAUTHN_UNSUPPORTED_KEY")
                    if (raw.size != 32) {
                        throw ApiException.BadRequest("Invalid Ed25519 key length", "WEBAUTHN_UNSUPPORTED_KEY")
                    }
                    val copy = raw.copyOf()
                    val xOdd = (copy[31].toInt() and 0x80) != 0
                    copy[31] = (copy[31].toInt() and 0x7F).toByte()
                    copy.reverse()
                    val y = BigInteger(1, copy)
                    val pubKey = KeyFactory.getInstance("Ed25519")
                        .generatePublic(EdECPublicKeySpec(NamedParameterSpec.ED25519, EdECPoint(xOdd, y)))
                    pubKey to ALG_EDDSA
                }

                kty == 3 && alg == ALG_RS256 -> {
                    val nBytes = coseMap[-1L] as? ByteArray
                        ?: throw ApiException.BadRequest("RSA key missing modulus", "WEBAUTHN_UNSUPPORTED_KEY")
                    val eBytes = coseMap[-2L] as? ByteArray
                        ?: throw ApiException.BadRequest("RSA key missing exponent", "WEBAUTHN_UNSUPPORTED_KEY")
                    val modulus = BigInteger(1, nBytes)
                    val exponent = BigInteger(1, eBytes)
                    if (modulus.bitLength() < 2048 || exponent <= BigInteger.ONE) {
                        throw ApiException.BadRequest("RSA key must be at least 2048 bits", "WEBAUTHN_UNSUPPORTED_KEY")
                    }
                    val pubKey = KeyFactory.getInstance("RSA")
                        .generatePublic(RSAPublicKeySpec(modulus, exponent))
                    pubKey to ALG_RS256
                }

                else -> throw ApiException.BadRequest(
                    "Unsupported passkey algorithm (kty=$kty, alg=$alg)",
                    "WEBAUTHN_UNSUPPORTED_KEY",
                )
            }
        }
    }
}

/**
 * Minimal, strict, bounds-checked RFC 8949 CBOR decoder supporting WebAuthn attestationObject & COSE keys.
 */
class CborDecoder(
    private val data: ByteArray,
    startOffset: Int = 0,
) {
    private var offset = startOffset

    fun decode(depth: Int = 0): Pair<Any?, Int> {
        val value = readItem(depth)
        return value to offset
    }

    private fun readItem(depth: Int): Any? {
        if (depth > MAX_DEPTH) {
            throw IllegalArgumentException("CBOR nesting depth exceeded")
        }
        val initial = readByte()
        val major = (initial ushr 5) and 0x07
        val additional = initial and 0x1F

        return when (major) {
            0 -> readLength(additional)
            1 -> -1L - readLength(additional)
            2 -> readBytes(additional)
            3 -> String(readBytes(additional), StandardCharsets.UTF_8)
            4 -> readArray(additional, depth + 1)
            5 -> readMap(additional, depth + 1)
            7 -> when (additional) {
                20 -> false
                21 -> true
                22 -> null
                24 -> {
                    readByte()
                    null
                }
                else -> throw IllegalArgumentException("Unsupported CBOR simple value $additional")
            }
            else -> throw IllegalArgumentException("Unsupported CBOR major type $major")
        }
    }

    private fun readBytes(additional: Int): ByteArray {
        if (additional == 31) {
            throw IllegalArgumentException("Indefinite-length CBOR byte/text strings are not supported")
        }
        val lenLong = readLength(additional)
        if (lenLong < 0L || lenLong > MAX_ITEM_LENGTH || offset + lenLong > data.size) {
            throw IllegalArgumentException("CBOR byte/text length out of bounds")
        }
        val len = lenLong.toInt()
        val slice = data.copyOfRange(offset, offset + len)
        offset += len
        return slice
    }

    private fun readArray(additional: Int, depth: Int): List<Any?> {
        val out = mutableListOf<Any?>()
        if (additional == 31) {
            while (true) {
                if (peekByte() == 0xFF) {
                    offset++
                    break
                }
                if (out.size >= MAX_COLLECTION_ITEMS) {
                    throw IllegalArgumentException("CBOR array exceeded max items")
                }
                out.add(readItem(depth))
            }
        } else {
            val count = readLength(additional)
            if (count < 0L || count > MAX_COLLECTION_ITEMS) {
                throw IllegalArgumentException("CBOR array length out of bounds")
            }
            repeat(count.toInt()) {
                out.add(readItem(depth))
            }
        }
        return out
    }

    private fun readMap(additional: Int, depth: Int): Map<Any, Any?> {
        val out = LinkedHashMap<Any, Any?>()
        if (additional == 31) {
            while (true) {
                if (peekByte() == 0xFF) {
                    offset++
                    break
                }
                if (out.size >= MAX_COLLECTION_ITEMS) {
                    throw IllegalArgumentException("CBOR map exceeded max items")
                }
                val key = readItem(depth) ?: throw IllegalArgumentException("CBOR map key cannot be null")
                out[key] = readItem(depth)
            }
        } else {
            val count = readLength(additional)
            if (count < 0L || count > MAX_COLLECTION_ITEMS) {
                throw IllegalArgumentException("CBOR map length out of bounds")
            }
            repeat(count.toInt()) {
                val key = readItem(depth) ?: throw IllegalArgumentException("CBOR map key cannot be null")
                out[key] = readItem(depth)
            }
        }
        return out
    }

    private fun readLength(additional: Int): Long = when {
        additional < 24 -> additional.toLong()
        additional == 24 -> readByte().toLong()
        additional == 25 -> ((readByte().toLong() shl 8) or readByte().toLong())
        additional == 26 -> (
            (readByte().toLong() shl 24) or
                (readByte().toLong() shl 16) or
                (readByte().toLong() shl 8) or
                readByte().toLong()
            )
        additional == 27 -> {
            var value = 0L
            repeat(8) {
                value = (value shl 8) or readByte().toLong()
            }
            value
        }
        else -> throw IllegalArgumentException("Invalid CBOR additional info $additional")
    }

    private fun readByte(): Int {
        if (offset >= data.size) {
            throw IllegalArgumentException("Unexpected end of CBOR input")
        }
        return data[offset++].toInt() and 0xFF
    }

    private fun peekByte(): Int {
        if (offset >= data.size) {
            throw IllegalArgumentException("Unexpected end of CBOR input")
        }
        return data[offset].toInt() and 0xFF
    }

    companion object {
        private const val MAX_DEPTH = 16
        private const val MAX_COLLECTION_ITEMS = 1_024
        private const val MAX_ITEM_LENGTH = 65_536L
    }
}
