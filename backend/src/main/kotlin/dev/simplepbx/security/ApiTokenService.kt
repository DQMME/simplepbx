package dev.simplepbx.security

import dev.simplepbx.db.AdminUsersTable
import dev.simplepbx.db.ApiTokensTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.ApiScope
import dev.simplepbx.domain.ApiTokenDto
import dev.simplepbx.domain.CreateApiTokenRequest
import dev.simplepbx.domain.CreateApiTokenResponse
import dev.simplepbx.domain.UpdateApiTokenRequest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

class ApiTokenService(
    private val db: DatabaseFactory,
    private val json: Json,
    private val maxFailedAttemptsPerMinute: Int = 30,
) {
    private val secureRandom = SecureRandom()
    private val failedAttemptsByIp = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val lastUsedWriteCache = ConcurrentHashMap<Int, Long>()

    fun generateRawToken(): String {
        val randomBytes = ByteArray(RANDOM_BYTE_LENGTH)
        secureRandom.nextBytes(randomBytes)
        return TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes)
    }

    fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(StandardCharsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val v = byte.toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
    }

    private fun checkFailureLimit(remoteHost: String) {
        val now = System.currentTimeMillis()
        if (failedAttemptsByIp.size > MAX_LIMITER_KEYS) {
            failedAttemptsByIp.entries.removeIf { (_, q) ->
                synchronized(q) { q.isEmpty() || now - q.last() > FAILURE_WINDOW_MS }
            }
        }
        val queue = failedAttemptsByIp[remoteHost] ?: return
        synchronized(queue) {
            while (queue.isNotEmpty() && now - queue.first() > FAILURE_WINDOW_MS) {
                queue.removeFirst()
            }
            if (queue.size >= maxFailedAttemptsPerMinute) {
                throw ApiException.TooManyRequests("Too many invalid API token attempts. Please try again later.")
            }
        }
    }

    private fun recordFailure(remoteHost: String) {
        val now = System.currentTimeMillis()
        val queue = failedAttemptsByIp.computeIfAbsent(remoteHost) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && now - queue.first() > FAILURE_WINDOW_MS) {
                queue.removeFirst()
            }
            queue.addLast(now)
        }
    }

    suspend fun authenticate(rawToken: String, remoteHost: String): AuthPrincipal {
        checkFailureLimit(remoteHost)
        val trimmed = rawToken.trim()
        if (!TOKEN_FORMAT_REGEX.matches(trimmed)) {
            recordFailure(remoteHost)
            throw ApiException.Unauthorized("Invalid API token", "INVALID_API_TOKEN")
        }

        val candidateHash = sha256Hex(trimmed)
        val rowPair = db.dbQuery {
            val tokenRow = ApiTokensTable.selectAll()
                .where { ApiTokensTable.tokenHash eq candidateHash }
                .singleOrNull() ?: return@dbQuery null
            val userRow = AdminUsersTable.selectAll()
                .where { AdminUsersTable.id eq tokenRow[ApiTokensTable.userId] }
                .singleOrNull() ?: return@dbQuery null
            tokenRow to userRow
        }

        if (rowPair == null) {
            recordFailure(remoteHost)
            throw ApiException.Unauthorized("Invalid API token", "INVALID_API_TOKEN")
        }

        val (tokenRow, userRow) = rowPair
        val storedHash = tokenRow[ApiTokensTable.tokenHash]
        if (!MessageDigest.isEqual(
                candidateHash.toByteArray(StandardCharsets.UTF_8),
                storedHash.toByteArray(StandardCharsets.UTF_8),
            )
        ) {
            recordFailure(remoteHost)
            throw ApiException.Unauthorized("Invalid API token", "INVALID_API_TOKEN")
        }

        val expiresAtStr = tokenRow[ApiTokensTable.expiresAt]
        val now = Instant.now()
        if (!expiresAtStr.isNullOrBlank()) {
            val expiresAt = runCatching { Instant.parse(expiresAtStr) }.getOrNull()
            if (expiresAt == null || !now.isBefore(expiresAt)) {
                recordFailure(remoteHost)
                throw ApiException.Unauthorized("API token has expired", "TOKEN_EXPIRED")
            }
        }

        val tokenId = tokenRow[ApiTokensTable.id]
        val nowMs = now.toEpochMilli()
        val lastWriteMs = lastUsedWriteCache[tokenId]
        if (lastWriteMs == null || nowMs - lastWriteMs >= LAST_USED_THROTTLE_MS) {
            lastUsedWriteCache[tokenId] = nowMs
            val safeIp = remoteHost.take(64)
            runCatching {
                db.dbQuery {
                    ApiTokensTable.update({ ApiTokensTable.id eq tokenId }) {
                        it[lastUsedAt] = now.toString()
                        it[lastUsedIp] = safeIp
                    }
                }
            }
        }

        val scopes = decodeScopes(tokenRow[ApiTokensTable.scopesJson]).toSet()
        return AuthPrincipal(
            userId = userRow[AdminUsersTable.id],
            username = userRow[AdminUsersTable.username],
            tokenVersion = userRow[AdminUsersTable.tokenVersion],
            kind = AuthKind.API_TOKEN,
            tokenId = tokenId,
            tokenName = tokenRow[ApiTokensTable.name],
            tokenPrefix = tokenRow[ApiTokensTable.tokenPrefix],
            scopes = scopes,
            expiresAt = expiresAtStr,
        )
    }

    suspend fun listForUser(userId: Int): List<ApiTokenDto> {
        val now = Instant.now()
        return db.dbQuery {
            ApiTokensTable.selectAll()
                .where { ApiTokensTable.userId eq userId }
                .orderBy(ApiTokensTable.createdAt, SortOrder.DESC)
                .map { it.toDto(now) }
        }
    }

    suspend fun create(userId: Int, req: CreateApiTokenRequest): CreateApiTokenResponse {
        val name = AsteriskSanitizer.validateName(req.name, "name")
        val scopes = validateScopes(req.scopes)
        val now = Instant.now()
        val expiresAt = resolveCreateExpiry(req.expiresAt, req.expiresInDays, now)
        val rawToken = generateRawToken()
        val prefix = rawToken.take(STORED_PREFIX_LENGTH)
        val hash = sha256Hex(rawToken)
        val scopesJson = json.encodeToString(scopes)
        val createdAt = now.toString()

        val item = db.dbQuery {
            val count = ApiTokensTable.selectAll()
                .where { ApiTokensTable.userId eq userId }
                .count()
            if (count >= MAX_TOKENS_PER_USER) {
                throw ApiException.BadRequest("Maximum of $MAX_TOKENS_PER_USER API tokens per user reached")
            }
            val id = ApiTokensTable.insert {
                it[ApiTokensTable.userId] = userId
                it[ApiTokensTable.name] = name
                it[tokenPrefix] = prefix
                it[tokenHash] = hash
                it[ApiTokensTable.scopesJson] = scopesJson
                it[ApiTokensTable.expiresAt] = expiresAt
                it[lastUsedAt] = null
                it[lastUsedIp] = null
                it[ApiTokensTable.createdAt] = createdAt
            } get ApiTokensTable.id
            ApiTokenDto(
                id = id,
                name = name,
                prefix = prefix,
                scopes = scopes,
                expiresAt = expiresAt,
                lastUsedAt = null,
                lastUsedIp = null,
                createdAt = createdAt,
                expired = false,
            )
        }
        return CreateApiTokenResponse(token = rawToken, item = item)
    }

    suspend fun update(userId: Int, tokenId: Int, req: UpdateApiTokenRequest): ApiTokenDto {
        val validatedName = req.name?.let { AsteriskSanitizer.validateName(it, "name") }
        val validatedScopes = req.scopes?.let { validateScopes(it) }
        if (req.clearExpiry && !req.expiresAt.isNullOrBlank()) {
            throw ApiException.BadRequest("Cannot combine clearExpiry=true with expiresAt")
        }
        val now = Instant.now()
        val parsedNewExpiry = if (!req.clearExpiry && !req.expiresAt.isNullOrBlank()) {
            parseAndValidateExpiryInstant(req.expiresAt, now).toString()
        } else {
            null
        }

        return db.dbQuery {
            val existing = ApiTokensTable.selectAll()
                .where { (ApiTokensTable.id eq tokenId) and (ApiTokensTable.userId eq userId) }
                .singleOrNull() ?: throw ApiException.NotFound("API token not found")

            val nextName = validatedName ?: existing[ApiTokensTable.name]
            val nextScopesJson = validatedScopes?.let { json.encodeToString(it) } ?: existing[ApiTokensTable.scopesJson]
            val nextExpiry = when {
                req.clearExpiry -> null
                parsedNewExpiry != null -> parsedNewExpiry
                else -> existing[ApiTokensTable.expiresAt]
            }

            ApiTokensTable.update({ (ApiTokensTable.id eq tokenId) and (ApiTokensTable.userId eq userId) }) {
                it[name] = nextName
                it[scopesJson] = nextScopesJson
                it[expiresAt] = nextExpiry
            }

            ApiTokensTable.selectAll()
                .where { (ApiTokensTable.id eq tokenId) and (ApiTokensTable.userId eq userId) }
                .single()
                .toDto(now)
        }
    }

    suspend fun delete(userId: Int, tokenId: Int) {
        val deleted = db.dbQuery {
            ApiTokensTable.deleteWhere {
                (ApiTokensTable.id eq tokenId) and (ApiTokensTable.userId eq userId)
            }
        }
        if (deleted == 0) {
            throw ApiException.NotFound("API token not found")
        }
        lastUsedWriteCache.remove(tokenId)
    }

    private fun validateScopes(rawScopes: List<String>): List<String> {
        val cleaned = rawScopes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleaned.isEmpty()) {
            throw ApiException.BadRequest("At least one API scope must be selected")
        }
        cleaned.forEach { scopeId ->
            if (ApiScope.fromId(scopeId) == null) {
                throw ApiException.BadRequest("Unknown API scope '$scopeId'")
            }
        }
        return cleaned
    }

    private fun resolveCreateExpiry(expiresAtRaw: String?, expiresInDays: Int?, now: Instant): String? {
        val hasAbsolute = !expiresAtRaw.isNullOrBlank()
        val hasRelative = expiresInDays != null
        if (hasAbsolute && hasRelative) {
            throw ApiException.BadRequest("Provide either expiresAt or expiresInDays, not both")
        }
        if (hasRelative) {
            val days = expiresInDays
            if (days !in 1..MAX_EXPIRY_DAYS) {
                throw ApiException.BadRequest("expiresInDays must be between 1 and $MAX_EXPIRY_DAYS")
            }
            return now.plus(days.toLong(), ChronoUnit.DAYS).toString()
        }
        if (hasAbsolute) {
            return parseAndValidateExpiryInstant(expiresAtRaw, now).toString()
        }
        return null
    }

    private fun parseAndValidateExpiryInstant(raw: String, now: Instant): Instant {
        val parsed = runCatching { Instant.parse(raw.trim()) }
            .getOrElse {
                throw ApiException.BadRequest("expiresAt must be a valid ISO-8601 UTC timestamp (e.g. 2027-01-31T23:59:59Z)")
            }
        if (!parsed.isAfter(now)) {
            throw ApiException.BadRequest("expiresAt must be in the future")
        }
        val maxAllowed = now.plus(MAX_EXPIRY_DAYS.toLong(), ChronoUnit.DAYS)
        if (parsed.isAfter(maxAllowed)) {
            throw ApiException.BadRequest("expiresAt cannot be more than $MAX_EXPIRY_DAYS days in the future")
        }
        return parsed
    }

    private fun decodeScopes(scopesJson: String): List<String> =
        runCatching { json.decodeFromString<List<String>>(scopesJson) }
            .getOrDefault(emptyList())
            .filter { ApiScope.fromId(it) != null }

    private fun ResultRow.toDto(now: Instant): ApiTokenDto {
        val expiryStr = this[ApiTokensTable.expiresAt]
        val expired = if (expiryStr.isNullOrBlank()) {
            false
        } else {
            val parsed = runCatching { Instant.parse(expiryStr) }.getOrNull()
            parsed == null || !now.isBefore(parsed)
        }
        return ApiTokenDto(
            id = this[ApiTokensTable.id],
            name = this[ApiTokensTable.name],
            prefix = this[ApiTokensTable.tokenPrefix],
            scopes = decodeScopes(this[ApiTokensTable.scopesJson]),
            expiresAt = expiryStr,
            lastUsedAt = this[ApiTokensTable.lastUsedAt],
            lastUsedIp = this[ApiTokensTable.lastUsedIp],
            createdAt = this[ApiTokensTable.createdAt],
            expired = expired,
        )
    }

    companion object {
        const val TOKEN_PREFIX = "spbx_"
        const val STORED_PREFIX_LENGTH = 13
        const val MAX_TOKENS_PER_USER = 100L
        const val MAX_EXPIRY_DAYS = 3650
        private const val RANDOM_BYTE_LENGTH = 32
        private const val FAILURE_WINDOW_MS = 60_000L
        private const val LAST_USED_THROTTLE_MS = 60_000L
        private const val MAX_LIMITER_KEYS = 2_000
        private val TOKEN_FORMAT_REGEX = Regex("^spbx_[A-Za-z0-9_-]{43}$")
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
