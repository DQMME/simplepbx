package dev.simplepbx.security

import at.favre.lib.crypto.bcrypt.BCrypt
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.exceptions.JWTVerificationException
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.ApiScope
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.Date

enum class AuthKind {
    SESSION,
    API_TOKEN,
}

data class AuthPrincipal(
    val userId: Int,
    val username: String,
    val tokenVersion: Int,
    val kind: AuthKind = AuthKind.SESSION,
    val tokenId: Int? = null,
    val tokenName: String? = null,
    val tokenPrefix: String? = null,
    val scopes: Set<String> = emptySet(),
    val expiresAt: String? = null,
) {
    val isSession: Boolean
        get() = kind == AuthKind.SESSION

    fun hasScope(scope: ApiScope): Boolean = isSession || scope.id in scopes
}

class AuthService(jwtSecret: String) {
    private val algorithm = Algorithm.HMAC256(jwtSecret)
    private val verifier = JWT.require(algorithm)
        .withIssuer(ISSUER)
        .build()

    // Constant dummy hash used to prevent username-enumeration timing side-channels (SEC-19)
    private val dummyHash: String = BCrypt.withDefaults().hashToString(BCRYPT_COST, "simplepbx-dummy-timing-guard".toCharArray())

    fun validatePasswordPolicy(password: String) {
        if (password.length < MIN_PASSWORD_LENGTH) {
            throw ApiException.BadRequest("Password must be at least $MIN_PASSWORD_LENGTH characters long")
        }
        val utf8Bytes = password.toByteArray(StandardCharsets.UTF_8).size
        if (utf8Bytes > MAX_PASSWORD_UTF8_BYTES) {
            throw ApiException.BadRequest("Password must be at most $MAX_PASSWORD_UTF8_BYTES UTF-8 bytes long")
        }
    }

    fun hashPassword(password: String): String {
        validatePasswordPolicy(password)
        return BCrypt.withDefaults().hashToString(BCRYPT_COST, password.toCharArray())
    }

    fun verifyPassword(password: String, hash: String): Boolean {
        if (password.isEmpty() || hash.isEmpty()) return false
        if (password.toByteArray(StandardCharsets.UTF_8).size > MAX_PASSWORD_UTF8_BYTES) return false
        return BCrypt.verifyer().verify(password.toCharArray(), hash).verified
    }

    fun consumeDummyVerify(password: String) {
        val candidate = if (password.isNotEmpty() && password.toByteArray(StandardCharsets.UTF_8).size <= MAX_PASSWORD_UTF8_BYTES) {
            password
        } else {
            "dummy"
        }
        BCrypt.verifyer().verify(candidate.toCharArray(), dummyHash)
    }

    fun issueToken(userId: Int, username: String, tokenVersion: Int, now: Instant = Instant.now()): String {
        val expiresAt = now.plusSeconds(TOKEN_TTL_SECONDS)
        return JWT.create()
            .withIssuer(ISSUER)
            .withIssuedAt(Date.from(now))
            .withExpiresAt(Date.from(expiresAt))
            .withClaim(CLAIM_UID, userId)
            .withClaim(CLAIM_USERNAME, username)
            .withClaim(CLAIM_TV, tokenVersion)
            .sign(algorithm)
    }

    fun verifyToken(token: String): AuthPrincipal? {
        if (token.isBlank()) return null
        return try {
            val decoded = verifier.verify(token)
            val uid = decoded.getClaim(CLAIM_UID).asInt() ?: return null
            val username = decoded.getClaim(CLAIM_USERNAME).asString() ?: return null
            val tv = decoded.getClaim(CLAIM_TV).asInt() ?: return null
            if (tv < 1) return null
            AuthPrincipal(uid, username, tv)
        } catch (_: JWTVerificationException) {
            null
        }
    }

    fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(StandardCharsets.UTF_8), b.toByteArray(StandardCharsets.UTF_8))

    companion object {
        const val ISSUER = "simplepbx"
        const val COOKIE_NAME = "simplepbx_session"
        const val TOKEN_TTL_SECONDS = 24 * 60 * 60L
        const val MIN_PASSWORD_LENGTH = 8
        const val MAX_PASSWORD_UTF8_BYTES = 72
        private const val BCRYPT_COST = 12
        private const val CLAIM_UID = "uid"
        private const val CLAIM_USERNAME = "username"
        private const val CLAIM_TV = "tv"
    }
}
