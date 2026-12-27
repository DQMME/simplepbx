package dev.simplepbx.api

import dev.simplepbx.asterisk.AmiGateway
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.AdminPasskeysTable
import dev.simplepbx.db.AdminRecoveryCodesTable
import dev.simplepbx.db.AdminUsersTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.AdminUserDto
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.AuthStatusResponse
import dev.simplepbx.domain.AuthUserResponse
import dev.simplepbx.domain.ChangePasswordRequest
import dev.simplepbx.domain.HealthResponse
import dev.simplepbx.domain.LoginRequest
import dev.simplepbx.domain.LoginResponse
import dev.simplepbx.domain.OkResponse
import dev.simplepbx.domain.PasskeyAssertionVerifyRequest
import dev.simplepbx.domain.PasskeyAuthOptionsResponse
import dev.simplepbx.domain.PasskeyDto
import dev.simplepbx.domain.PasskeyLoginOptionsRequest
import dev.simplepbx.domain.PasskeyRegisterOptionsRequest
import dev.simplepbx.domain.PasskeyRegisterOptionsResponse
import dev.simplepbx.domain.PasskeyRegisterVerifyRequest
import dev.simplepbx.domain.PasskeyRenameRequest
import dev.simplepbx.domain.PasswordConfirmRequest
import dev.simplepbx.domain.SetupRequest
import dev.simplepbx.domain.TotpEnableRequest
import dev.simplepbx.domain.TotpEnableResponse
import dev.simplepbx.domain.TotpSetupResponse
import dev.simplepbx.domain.TwoFactorMethodsDto
import dev.simplepbx.domain.TwoFactorPasskeyOptionsRequest
import dev.simplepbx.domain.TwoFactorPasskeyVerifyRequest
import dev.simplepbx.domain.TwoFactorStatusResponse
import dev.simplepbx.domain.UpdateProfileRequest
import dev.simplepbx.domain.VerifyTwoFactorTotpRequest
import dev.simplepbx.domain.WebAuthnAuthenticatorSelectionDto
import dev.simplepbx.domain.WebAuthnCreationOptionsDto
import dev.simplepbx.domain.WebAuthnCredentialDescriptorDto
import dev.simplepbx.domain.WebAuthnPubKeyCredParamDto
import dev.simplepbx.domain.WebAuthnRequestOptionsDto
import dev.simplepbx.domain.WebAuthnRpDto
import dev.simplepbx.domain.WebAuthnUserDto
import dev.simplepbx.security.ApiTokenService
import dev.simplepbx.security.AsteriskSanitizer
import dev.simplepbx.security.AuthService
import dev.simplepbx.security.StoredPasskeyMaterial
import dev.simplepbx.security.TotpService
import dev.simplepbx.security.WebAuthnService
import dev.simplepbx.security.clearSessionCookie
import dev.simplepbx.security.requireAuth
import dev.simplepbx.security.resolveAuth
import dev.simplepbx.security.setSessionCookie
import dev.simplepbx.security.withSessionAuth
import dev.simplepbx.services.PublicIpDetector
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.nio.ByteBuffer
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

private class LoginAttemptLimiter(private val maxAttempts: Int, private val windowMs: Long = 60_000L) {
    private val buckets = ConcurrentHashMap<String, ArrayDeque<Long>>()

    fun checkAndRecord(key: String) {
        val now = System.currentTimeMillis()
        if (buckets.size > 2_000) {
            buckets.entries.removeIf { (_, q) -> synchronized(q) { q.isEmpty() || now - q.last() > windowMs } }
        }
        val queue = buckets.computeIfAbsent(key) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && now - queue.first() > windowMs) {
                queue.removeFirst()
            }
            if (queue.size >= maxAttempts) {
                throw ApiException.TooManyRequests("Too many login attempts for this account. Please try again later.")
            }
            queue.addLast(now)
        }
    }

    fun clear(key: String) {
        buckets.remove(key)
    }
}

fun Route.registerAuthRoutes(
    config: AppConfig,
    db: DatabaseFactory,
    authService: AuthService,
    apiTokenService: ApiTokenService,
    totpService: TotpService,
    webAuthnService: WebAuthnService,
    ami: AmiGateway,
    publicIpDetector: PublicIpDetector,
) {
    val loginAccountLimiter = LoginAttemptLimiter(config.rateLimitMax)

    get("/api/health") {
        val setupRequired = db.dbQuery { AdminUsersTable.selectAll().empty() }
        call.respond(
            HealthResponse(
                status = "ok",
                amiConnected = ami.connected.value,
                setupRequired = setupRequired,
            ),
        )
    }

    route("/api/auth") {
        get("/status") {
            val (setupRequired, passkeysAvailable) = db.dbQuery {
                AdminUsersTable.selectAll().empty() to !AdminPasskeysTable.selectAll().empty()
            }
            val principal = call.resolveAuth(authService, db)
            val user = principal?.let { p ->
                db.dbQuery {
                    AdminUsersTable.selectAll().where { AdminUsersTable.id eq p.userId }
                        .singleOrNull()?.toUserDto()
                }
            }
            call.respond(
                AuthStatusResponse(
                    setupRequired = setupRequired,
                    authenticated = user != null,
                    user = user,
                    passkeysAvailable = passkeysAvailable,
                ),
            )
        }

        rateLimit(RateLimitName("auth")) {
            get("/setup/network") {
                val setupRequired = db.dbQuery { AdminUsersTable.selectAll().empty() }
                if (!setupRequired) {
                    throw ApiException.Forbidden("Initial setup has already been completed")
                }
                call.respond(publicIpDetector.detect())
            }

            post("/setup") {
                val req = call.receive<SetupRequest>()
                if (config.setupToken.isNotBlank()) {
                    val provided = req.setupToken?.trim()
                        ?: call.request.headers["X-Setup-Token"]?.trim()
                        ?: ""
                    if (provided.isEmpty() || !authService.constantTimeEquals(provided, config.setupToken)) {
                        throw ApiException.Forbidden("Valid setup token is required", "INVALID_SETUP_TOKEN")
                    }
                }
                val username = AsteriskSanitizer.validateUsername(req.username, "username")
                val displayName = AsteriskSanitizer.validateName(req.displayName?.takeIf { it.isNotBlank() } ?: username, "displayName")
                val language = validateLanguage(req.language)
                // Hash outside DB transaction so SQLite connection pool (size 1) is not blocked (BUG-29)
                val passwordHash = authService.hashPassword(req.password)
                val now = Instant.now().toString()

                val user = db.dbQuery {
                    if (!AdminUsersTable.selectAll().empty()) {
                        throw ApiException.Conflict("Initial setup has already been completed")
                    }
                    val id = AdminUsersTable.insert {
                        it[AdminUsersTable.username] = username
                        it[AdminUsersTable.passwordHash] = passwordHash
                        it[AdminUsersTable.displayName] = displayName
                        it[AdminUsersTable.language] = language
                        it[tokenVersion] = 1
                        it[createdAt] = now
                        it[updatedAt] = now
                    } get AdminUsersTable.id
                    AdminUserDto(id, username, displayName, language)
                }

                val token = authService.issueToken(user.id, user.username, tokenVersion = 1)
                call.setSessionCookie(token, config)
                call.respond(HttpStatusCode.Created, AuthUserResponse(user))
            }

            post("/login") {
                val req = call.receive<LoginRequest>()
                val username = req.username.trim()
                if (username.isEmpty() || req.password.isEmpty()) {
                    throw ApiException.Unauthorized("Invalid username or password", "INVALID_CREDENTIALS")
                }

                val clientIp = call.request.origin.remoteHost
                val accountKey = "$clientIp:${username.lowercase()}"
                loginAccountLimiter.checkAndRecord(accountKey)

                val row = db.dbQuery {
                    AdminUsersTable.selectAll().where { AdminUsersTable.username eq username }.singleOrNull()
                }
                // Perform BCrypt outside DB transaction AND run dummy verify when user missing (SEC-19 + BUG-29)
                val valid = if (row == null) {
                    authService.consumeDummyVerify(req.password)
                    false
                } else {
                    authService.verifyPassword(req.password, row[AdminUsersTable.passwordHash])
                }
                if (!valid || row == null) {
                    throw ApiException.Unauthorized("Invalid username or password", "INVALID_CREDENTIALS")
                }

                val user = row.toUserDto()
                val tv = row[AdminUsersTable.tokenVersion]
                val totpEnabled = row[AdminUsersTable.totpEnabled] && !row[AdminUsersTable.totpSecret].isNullOrBlank()
                val (hasPasskeys, hasRecoveryCodes) = db.dbQuery {
                    val passkeys = !AdminPasskeysTable.selectAll()
                        .where { AdminPasskeysTable.userId eq user.id }
                        .empty()
                    val recovery = !AdminRecoveryCodesTable.selectAll()
                        .where { AdminRecoveryCodesTable.userId eq user.id }
                        .empty()
                    passkeys to recovery
                }

                if (totpEnabled || hasPasskeys) {
                    val challengeToken = totpService.createPendingLogin(
                        userId = user.id,
                        username = user.username,
                        tokenVersion = tv,
                        clientIp = clientIp,
                        totpEnabled = totpEnabled,
                        hasPasskeys = hasPasskeys,
                    )
                    call.respond(
                        LoginResponse(
                            user = null,
                            requiresTwoFactor = true,
                            challengeToken = challengeToken,
                            methods = TwoFactorMethodsDto(
                                totp = totpEnabled,
                                passkey = hasPasskeys,
                                recoveryCode = hasRecoveryCodes,
                            ),
                        ),
                    )
                    return@post
                }

                loginAccountLimiter.clear(accountKey)
                val token = authService.issueToken(user.id, user.username, tokenVersion = tv)
                call.setSessionCookie(token, config)
                call.respond(LoginResponse(user = user, requiresTwoFactor = false))
            }

            post("/2fa/totp/verify") {
                val req = call.receive<VerifyTwoFactorTotpRequest>()
                val clientIp = call.request.origin.remoteHost
                val pending = totpService.getPendingLogin(req.challengeToken.trim(), clientIp)
                    ?: throw ApiException.Unauthorized("Two-factor session expired. Please sign in again.", "TWO_FACTOR_EXPIRED")

                val totpCode = req.code?.trim().orEmpty()
                val recoveryCode = req.recoveryCode?.trim().orEmpty()
                if (totpCode.isEmpty() && recoveryCode.isEmpty()) {
                    throw ApiException.BadRequest("Verification code or recovery code is required", "INVALID_TWO_FACTOR_CODE")
                }

                val userRow = db.dbQuery {
                    AdminUsersTable.selectAll().where { AdminUsersTable.id eq pending.userId }.singleOrNull()
                } ?: run {
                    totpService.consumePendingLogin(req.challengeToken.trim())
                    throw ApiException.Unauthorized("Two-factor session expired. Please sign in again.", "TWO_FACTOR_EXPIRED")
                }

                if (userRow[AdminUsersTable.tokenVersion] != pending.tokenVersion) {
                    totpService.consumePendingLogin(req.challengeToken.trim())
                    throw ApiException.Unauthorized("Two-factor session expired. Please sign in again.", "TWO_FACTOR_EXPIRED")
                }

                if (totpCode.isNotEmpty()) {
                    val encryptedSecret = userRow[AdminUsersTable.totpSecret]
                    if (!userRow[AdminUsersTable.totpEnabled] || encryptedSecret.isNullOrBlank()) {
                        throw ApiException.BadRequest("Authenticator app is not enabled", "TOTP_NOT_ENABLED")
                    }
                    val secret = totpService.decryptSecret(encryptedSecret)
                    val matchedStep = totpService.verifyCode(
                        secretBase32 = secret,
                        rawCode = totpCode,
                        lastUsedStep = userRow[AdminUsersTable.totpLastUsedStep],
                    )
                    if (matchedStep == null) {
                        totpService.recordFailedLoginAttempt(req.challengeToken.trim())
                        throw ApiException.Unauthorized("Invalid or already used verification code", "INVALID_TWO_FACTOR_CODE")
                    }
                    val updated = db.dbQuery {
                        AdminUsersTable.update({ AdminUsersTable.id eq pending.userId }) {
                            it[totpLastUsedStep] = matchedStep
                        }
                    }
                    if (updated == 0) {
                        throw ApiException.Unauthorized("Two-factor session expired", "TWO_FACTOR_EXPIRED")
                    }
                } else {
                    val storedCodes = db.dbQuery {
                        AdminRecoveryCodesTable.selectAll()
                            .where { AdminRecoveryCodesTable.userId eq pending.userId }
                            .map { it[AdminRecoveryCodesTable.id] to it[AdminRecoveryCodesTable.codeHash] }
                    }
                    // Verify recovery code BCrypt hashes outside DB transaction (BUG-29)
                    val matchedId = storedCodes.firstOrNull { (_, hash) ->
                        totpService.verifyRecoveryCode(recoveryCode, hash)
                    }?.first
                    if (matchedId == null) {
                        totpService.recordFailedLoginAttempt(req.challengeToken.trim())
                        throw ApiException.Unauthorized("Invalid recovery code", "INVALID_RECOVERY_CODE")
                    }
                    val deleted = db.dbQuery {
                        AdminRecoveryCodesTable.deleteWhere {
                            (AdminRecoveryCodesTable.id eq matchedId) and (AdminRecoveryCodesTable.userId eq pending.userId)
                        }
                    }
                    if (deleted == 0) {
                        throw ApiException.Unauthorized("Recovery code has already been used", "INVALID_RECOVERY_CODE")
                    }
                }

                totpService.consumePendingLogin(req.challengeToken.trim())
                loginAccountLimiter.clear("$clientIp:${pending.username.lowercase()}")
                val user = userRow.toUserDto()
                val token = authService.issueToken(user.id, user.username, tokenVersion = userRow[AdminUsersTable.tokenVersion])
                call.setSessionCookie(token, config)
                call.respond(AuthUserResponse(user))
            }

            post("/2fa/passkey/options") {
                val req = call.receive<TwoFactorPasskeyOptionsRequest>()
                val clientIp = call.request.origin.remoteHost
                val pending = totpService.getPendingLogin(req.challengeToken.trim(), clientIp)
                    ?: throw ApiException.Unauthorized("Two-factor session expired. Please sign in again.", "TWO_FACTOR_EXPIRED")
                val ctx = webAuthnService.resolveContext(call, config)

                val (userTv, descriptors) = db.dbQuery {
                    val user = AdminUsersTable.selectAll().where { AdminUsersTable.id eq pending.userId }.singleOrNull()
                        ?: return@dbQuery null to emptyList()
                    val creds = AdminPasskeysTable.selectAll()
                        .where { AdminPasskeysTable.userId eq pending.userId }
                        .map { it.toCredentialDescriptor() }
                    user[AdminUsersTable.tokenVersion] to creds
                }
                if (userTv == null || userTv != pending.tokenVersion || descriptors.isEmpty()) {
                    totpService.consumePendingLogin(req.challengeToken.trim())
                    throw ApiException.Unauthorized("Passkey verification is unavailable. Please sign in again.", "TWO_FACTOR_EXPIRED")
                }

                val challenge = webAuthnService.createAuthenticationChallenge(
                    userId = pending.userId,
                    rpId = ctx.rpId,
                    expectedOrigin = ctx.expectedOrigin,
                    requireUserVerification = false,
                )
                call.respond(
                    PasskeyAuthOptionsResponse(
                        challengeId = challenge.challengeId,
                        publicKey = WebAuthnRequestOptionsDto(
                            challenge = challenge.challengeBase64Url,
                            rpId = ctx.rpId,
                            userVerification = "preferred",
                            allowCredentials = descriptors,
                        ),
                    ),
                )
            }

            post("/2fa/passkey/verify") {
                val req = call.receive<TwoFactorPasskeyVerifyRequest>()
                val clientIp = call.request.origin.remoteHost
                val pending = totpService.getPendingLogin(req.challengeToken.trim(), clientIp)
                    ?: throw ApiException.Unauthorized("Two-factor session expired. Please sign in again.", "TWO_FACTOR_EXPIRED")

                val passkeyRow = db.dbQuery {
                    AdminPasskeysTable.selectAll()
                        .where {
                            (AdminPasskeysTable.userId eq pending.userId) and
                                (AdminPasskeysTable.credentialId eq req.credential.id)
                        }
                        .singleOrNull()
                }
                val userRow = db.dbQuery {
                    AdminUsersTable.selectAll().where { AdminUsersTable.id eq pending.userId }.singleOrNull()
                }
                if (passkeyRow == null || userRow == null || userRow[AdminUsersTable.tokenVersion] != pending.tokenVersion) {
                    totpService.recordFailedLoginAttempt(req.challengeToken.trim())
                    throw ApiException.Unauthorized("Invalid passkey credential", "WEBAUTHN_INVALID_CREDENTIAL")
                }

                val verified = try {
                    webAuthnService.verifyAssertion(
                        challengeId = req.challengeId,
                        expectedUserId = pending.userId,
                        stored = passkeyRow.toStoredMaterial(),
                        assertion = req.credential,
                    )
                } catch (e: ApiException) {
                    totpService.recordFailedLoginAttempt(req.challengeToken.trim())
                    throw e
                }

                val now = Instant.now().toString()
                val passkeyId = passkeyRow[AdminPasskeysTable.id]
                db.dbQuery {
                    AdminPasskeysTable.update({ AdminPasskeysTable.id eq passkeyId }) {
                        it[signCount] = verified.newSignCount
                        it[backedUp] = verified.backedUp
                        it[lastUsedAt] = now
                    }
                }

                totpService.consumePendingLogin(req.challengeToken.trim())
                loginAccountLimiter.clear("$clientIp:${pending.username.lowercase()}")
                val user = userRow.toUserDto()
                val token = authService.issueToken(user.id, user.username, tokenVersion = userRow[AdminUsersTable.tokenVersion])
                call.setSessionCookie(token, config)
                call.respond(AuthUserResponse(user))
            }

            post("/passkey/login/options") {
                val req = runCatching { call.receive<PasskeyLoginOptionsRequest>() }.getOrDefault(PasskeyLoginOptionsRequest())
                val ctx = webAuthnService.resolveContext(call, config)
                val filterUsername = req.username?.trim().orEmpty()

                val allowCredentials = db.dbQuery {
                    if (filterUsername.isNotEmpty()) {
                        val user = AdminUsersTable.selectAll()
                            .where { AdminUsersTable.username eq filterUsername }
                            .singleOrNull() ?: return@dbQuery emptyList()
                        AdminPasskeysTable.selectAll()
                            .where { AdminPasskeysTable.userId eq user[AdminUsersTable.id] }
                            .map { it.toCredentialDescriptor() }
                    } else {
                        AdminPasskeysTable.selectAll().map { it.toCredentialDescriptor() }
                    }
                }

                val challenge = webAuthnService.createAuthenticationChallenge(
                    userId = null,
                    rpId = ctx.rpId,
                    expectedOrigin = ctx.expectedOrigin,
                    requireUserVerification = true,
                )
                call.respond(
                    PasskeyAuthOptionsResponse(
                        challengeId = challenge.challengeId,
                        publicKey = WebAuthnRequestOptionsDto(
                            challenge = challenge.challengeBase64Url,
                            rpId = ctx.rpId,
                            userVerification = "required",
                            allowCredentials = allowCredentials,
                        ),
                    ),
                )
            }

            post("/passkey/login/verify") {
                val req = call.receive<PasskeyAssertionVerifyRequest>()
                val passkeyRow = db.dbQuery {
                    AdminPasskeysTable.selectAll()
                        .where { AdminPasskeysTable.credentialId eq req.credential.id }
                        .singleOrNull()
                } ?: throw ApiException.Unauthorized("Passkey not recognized", "WEBAUTHN_INVALID_CREDENTIAL")

                val userId = passkeyRow[AdminPasskeysTable.userId]
                val userRow = db.dbQuery {
                    AdminUsersTable.selectAll().where { AdminUsersTable.id eq userId }.singleOrNull()
                } ?: throw ApiException.Unauthorized("Passkey owner not found", "WEBAUTHN_INVALID_CREDENTIAL")

                val verified = webAuthnService.verifyAssertion(
                    challengeId = req.challengeId,
                    expectedUserId = userId,
                    stored = passkeyRow.toStoredMaterial(),
                    assertion = req.credential,
                )

                val now = Instant.now().toString()
                val passkeyId = passkeyRow[AdminPasskeysTable.id]
                db.dbQuery {
                    AdminPasskeysTable.update({ AdminPasskeysTable.id eq passkeyId }) {
                        it[signCount] = verified.newSignCount
                        it[backedUp] = verified.backedUp
                        it[lastUsedAt] = now
                    }
                }

                val user = userRow.toUserDto()
                val token = authService.issueToken(user.id, user.username, tokenVersion = userRow[AdminUsersTable.tokenVersion])
                call.setSessionCookie(token, config)
                call.respond(AuthUserResponse(user))
            }
        }

        withSessionAuth(authService, db, apiTokenService) {
            post("/logout") {
                val principal = call.requireAuth(authService, db)
                // SEC-03: Increment token_version to revoke existing JWT server-side
                db.dbQuery {
                    val existing = AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                        .singleOrNull()
                    if (existing != null) {
                        val nextTv = existing[AdminUsersTable.tokenVersion] + 1
                        AdminUsersTable.update({ AdminUsersTable.id eq principal.userId }) {
                            it[tokenVersion] = nextTv
                        }
                    }
                }
                call.clearSessionCookie(config)
                call.respond(OkResponse())
            }

            get("/2fa/status") {
                val principal = call.requireAuth(authService, db)
                val status = db.dbQuery {
                    val user = AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                        .singleOrNull() ?: throw ApiException.Unauthorized()
                    val recoveryCount = AdminRecoveryCodesTable.selectAll()
                        .where { AdminRecoveryCodesTable.userId eq principal.userId }
                        .count().toInt()
                    val passkeys = AdminPasskeysTable.selectAll()
                        .where { AdminPasskeysTable.userId eq principal.userId }
                        .map { it.toPasskeyDto() }
                    TwoFactorStatusResponse(
                        totpEnabled = user[AdminUsersTable.totpEnabled] && !user[AdminUsersTable.totpSecret].isNullOrBlank(),
                        recoveryCodesRemaining = recoveryCount,
                        passkeys = passkeys,
                    )
                }
                call.respond(status)
            }

            rateLimit(RateLimitName("auth-sensitive")) {
                post("/password") {
                    val principal = call.requireAuth(authService, db)
                    val req = call.receive<ChangePasswordRequest>()

                    val row = db.dbQuery {
                        AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                            .singleOrNull() ?: throw ApiException.Unauthorized()
                    }
                    // Verify current password BEFORE hashing new password, both outside DB tx (BUG-29)
                    if (!authService.verifyPassword(req.currentPassword, row[AdminUsersTable.passwordHash])) {
                        throw ApiException.BadRequest("Current password is incorrect", "INVALID_CURRENT_PASSWORD")
                    }
                    val newHash = authService.hashPassword(req.newPassword)
                    val now = Instant.now().toString()
                    val nextTv = db.dbQuery {
                        val current = AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                            .singleOrNull() ?: throw ApiException.Unauthorized()
                        val updatedTv = current[AdminUsersTable.tokenVersion] + 1
                        AdminUsersTable.update({ AdminUsersTable.id eq principal.userId }) {
                            it[passwordHash] = newHash
                            it[tokenVersion] = updatedTv
                            it[updatedAt] = now
                        }
                        updatedTv
                    }
                    // Issue fresh session cookie with incremented token_version so current browser stays logged in
                    val freshToken = authService.issueToken(principal.userId, principal.username, tokenVersion = nextTv)
                    call.setSessionCookie(freshToken, config)
                    call.respond(OkResponse())
                }

                post("/2fa/totp/setup") {
                    val principal = call.requireAuth(authService, db)
                    val secret = totpService.generateSecret()
                    totpService.storePendingSetup(principal.userId, secret)
                    val uri = totpService.buildOtpAuthUri(principal.username, secret)
                    val qrModules = totpService.generateQrModules(uri)
                    call.respond(TotpSetupResponse(secret = secret, otpauthUri = uri, qrModules = qrModules))
                }

                post("/2fa/totp/enable") {
                    val principal = call.requireAuth(authService, db)
                    val req = call.receive<TotpEnableRequest>()
                    val pendingSecret = totpService.getPendingSetup(principal.userId)
                        ?: throw ApiException.BadRequest("No active authenticator setup session. Please start setup again.", "TOTP_SETUP_EXPIRED")

                    val matchedStep = totpService.verifyCode(pendingSecret, req.code)
                        ?: throw ApiException.BadRequest("Invalid 6-digit verification code", "INVALID_TWO_FACTOR_CODE")

                    val encrypted = totpService.encryptSecret(pendingSecret)
                    val recoveryCodes = totpService.generateRecoveryCodes()
                    // Hash recovery codes outside DB transaction (BUG-29)
                    val hashedCodes = recoveryCodes.map { totpService.hashRecoveryCode(it) }
                    val now = Instant.now().toString()

                    db.dbQuery {
                        AdminUsersTable.update({ AdminUsersTable.id eq principal.userId }) {
                            it[totpSecret] = encrypted
                            it[totpEnabled] = true
                            it[totpLastUsedStep] = matchedStep
                            it[updatedAt] = now
                        }
                        AdminRecoveryCodesTable.deleteWhere { AdminRecoveryCodesTable.userId eq principal.userId }
                        hashedCodes.forEach { hash ->
                            AdminRecoveryCodesTable.insert {
                                it[userId] = principal.userId
                                it[codeHash] = hash
                                it[createdAt] = now
                            }
                        }
                    }
                    totpService.clearPendingSetup(principal.userId)
                    call.respond(TotpEnableResponse(recoveryCodes = recoveryCodes))
                }

                post("/2fa/totp/disable") {
                    val principal = call.requireAuth(authService, db)
                    val req = call.receive<PasswordConfirmRequest>()
                    val row = db.dbQuery {
                        AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                            .singleOrNull() ?: throw ApiException.Unauthorized()
                    }
                    if (!authService.verifyPassword(req.currentPassword, row[AdminUsersTable.passwordHash])) {
                        throw ApiException.BadRequest("Current password is incorrect", "INVALID_CURRENT_PASSWORD")
                    }
                    val now = Instant.now().toString()
                    val nextTv = db.dbQuery {
                        val current = AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                            .singleOrNull() ?: throw ApiException.Unauthorized()
                        val updatedTv = current[AdminUsersTable.tokenVersion] + 1
                        val hasPasskeys = !AdminPasskeysTable.selectAll()
                            .where { AdminPasskeysTable.userId eq principal.userId }
                            .empty()
                        AdminUsersTable.update({ AdminUsersTable.id eq principal.userId }) {
                            it[totpSecret] = null
                            it[totpEnabled] = false
                            it[totpLastUsedStep] = null
                            it[tokenVersion] = updatedTv
                            it[updatedAt] = now
                        }
                        if (!hasPasskeys) {
                            AdminRecoveryCodesTable.deleteWhere { AdminRecoveryCodesTable.userId eq principal.userId }
                        }
                        updatedTv
                    }
                    totpService.clearPendingSetup(principal.userId)
                    val freshToken = authService.issueToken(principal.userId, principal.username, tokenVersion = nextTv)
                    call.setSessionCookie(freshToken, config)
                    call.respond(OkResponse())
                }

                post("/2fa/recovery-codes/regenerate") {
                    val principal = call.requireAuth(authService, db)
                    val req = call.receive<PasswordConfirmRequest>()
                    val row = db.dbQuery {
                        AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                            .singleOrNull() ?: throw ApiException.Unauthorized()
                    }
                    if (!authService.verifyPassword(req.currentPassword, row[AdminUsersTable.passwordHash])) {
                        throw ApiException.BadRequest("Current password is incorrect", "INVALID_CURRENT_PASSWORD")
                    }
                    val hasAnyTwoFactor = db.dbQuery {
                        val user = AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                            .singleOrNull() ?: throw ApiException.Unauthorized()
                        val hasPasskeys = !AdminPasskeysTable.selectAll()
                            .where { AdminPasskeysTable.userId eq principal.userId }
                            .empty()
                        user[AdminUsersTable.totpEnabled] || hasPasskeys
                    }
                    if (!hasAnyTwoFactor) {
                        throw ApiException.BadRequest("Enable TOTP or register a passkey first", "TWO_FACTOR_NOT_ENABLED")
                    }
                    val recoveryCodes = totpService.generateRecoveryCodes()
                    val hashedCodes = recoveryCodes.map { totpService.hashRecoveryCode(it) }
                    val now = Instant.now().toString()
                    db.dbQuery {
                        AdminRecoveryCodesTable.deleteWhere { AdminRecoveryCodesTable.userId eq principal.userId }
                        hashedCodes.forEach { hash ->
                            AdminRecoveryCodesTable.insert {
                                it[userId] = principal.userId
                                it[codeHash] = hash
                                it[createdAt] = now
                            }
                        }
                    }
                    call.respond(TotpEnableResponse(recoveryCodes = recoveryCodes))
                }

                post("/2fa/passkeys/register/options") {
                    val principal = call.requireAuth(authService, db)
                    runCatching { call.receive<PasskeyRegisterOptionsRequest>() }
                    val ctx = webAuthnService.resolveContext(call, config)
                    val (displayName, existing) = db.dbQuery {
                        val user = AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                            .singleOrNull() ?: throw ApiException.Unauthorized()
                        val creds = AdminPasskeysTable.selectAll()
                            .where { AdminPasskeysTable.userId eq principal.userId }
                            .map { it.toCredentialDescriptor() }
                        user[AdminUsersTable.displayName] to creds
                    }
                    val challenge = webAuthnService.createRegistrationChallenge(
                        userId = principal.userId,
                        rpId = ctx.rpId,
                        expectedOrigin = ctx.expectedOrigin,
                    )
                    val userHandle = WebAuthnService.b64UrlEncode(ByteBuffer.allocate(4).putInt(principal.userId).array())
                    call.respond(
                        PasskeyRegisterOptionsResponse(
                            challengeId = challenge.challengeId,
                            publicKey = WebAuthnCreationOptionsDto(
                                challenge = challenge.challengeBase64Url,
                                rp = WebAuthnRpDto(id = ctx.rpId, name = "SimplePBX"),
                                user = WebAuthnUserDto(
                                    id = userHandle,
                                    name = principal.username,
                                    displayName = displayName,
                                ),
                                pubKeyCredParams = listOf(
                                    WebAuthnPubKeyCredParamDto(alg = WebAuthnService.ALG_ES256),
                                    WebAuthnPubKeyCredParamDto(alg = WebAuthnService.ALG_EDDSA),
                                    WebAuthnPubKeyCredParamDto(alg = WebAuthnService.ALG_RS256),
                                ),
                                excludeCredentials = existing,
                                authenticatorSelection = WebAuthnAuthenticatorSelectionDto(
                                    residentKey = "preferred",
                                    userVerification = "preferred",
                                ),
                            ),
                        ),
                    )
                }

                post("/2fa/passkeys/register/verify") {
                    val principal = call.requireAuth(authService, db)
                    val req = call.receive<PasskeyRegisterVerifyRequest>()
                    val rawName = req.name?.trim().takeUnless { it.isNullOrEmpty() } ?: "Passkey"
                    val name = AsteriskSanitizer.validateName(rawName, "name")
                    val verified = webAuthnService.verifyRegistration(
                        challengeId = req.challengeId,
                        userId = principal.userId,
                        credential = req.credential,
                    )
                    val now = Instant.now().toString()
                    val dto = db.dbQuery {
                        val exists = !AdminPasskeysTable.selectAll()
                            .where { AdminPasskeysTable.credentialId eq verified.credentialId }
                            .empty()
                        if (exists) {
                            throw ApiException.Conflict("This passkey is already registered")
                        }
                        val id = AdminPasskeysTable.insert {
                            it[userId] = principal.userId
                            it[credentialId] = verified.credentialId
                            it[AdminPasskeysTable.name] = name
                            it[publicKeyCbor] = verified.publicKeyCborBase64Url
                            it[algorithm] = verified.algorithm
                            it[signCount] = verified.signCount
                            it[transports] = verified.transports
                            it[aaguid] = verified.aaguid
                            it[backupEligible] = verified.backupEligible
                            it[backedUp] = verified.backedUp
                            it[createdAt] = now
                            it[lastUsedAt] = null
                        } get AdminPasskeysTable.id
                        PasskeyDto(
                            id = id,
                            name = name,
                            algorithm = verified.algorithm,
                            transports = verified.transports.split(',').filter { it.isNotBlank() },
                            backupEligible = verified.backupEligible,
                            backedUp = verified.backedUp,
                            createdAt = now,
                            lastUsedAt = null,
                        )
                    }
                    call.respond(HttpStatusCode.Created, dto)
                }

                patch("/2fa/passkeys/{id}") {
                    val principal = call.requireAuth(authService, db)
                    val id = call.parameters["id"]?.toIntOrNull()
                        ?: throw ApiException.BadRequest("Invalid passkey ID")
                    val req = call.receive<PasskeyRenameRequest>()
                    val name = AsteriskSanitizer.validateName(req.name, "name")
                    val updated = db.dbQuery {
                        val count = AdminPasskeysTable.update({
                            (AdminPasskeysTable.id eq id) and (AdminPasskeysTable.userId eq principal.userId)
                        }) {
                            it[AdminPasskeysTable.name] = name
                        }
                        if (count == 0) {
                            throw ApiException.NotFound("Passkey not found")
                        }
                        AdminPasskeysTable.selectAll()
                            .where { AdminPasskeysTable.id eq id }
                            .single()
                            .toPasskeyDto()
                    }
                    call.respond(updated)
                }

                post("/2fa/passkeys/{id}/delete") {
                    val principal = call.requireAuth(authService, db)
                    val id = call.parameters["id"]?.toIntOrNull()
                        ?: throw ApiException.BadRequest("Invalid passkey ID")
                    val req = call.receive<PasswordConfirmRequest>()
                    val row = db.dbQuery {
                        AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                            .singleOrNull() ?: throw ApiException.Unauthorized()
                    }
                    if (!authService.verifyPassword(req.currentPassword, row[AdminUsersTable.passwordHash])) {
                        throw ApiException.BadRequest("Current password is incorrect", "INVALID_CURRENT_PASSWORD")
                    }
                    db.dbQuery {
                        val deleted = AdminPasskeysTable.deleteWhere {
                            (AdminPasskeysTable.id eq id) and (AdminPasskeysTable.userId eq principal.userId)
                        }
                        if (deleted == 0) {
                            throw ApiException.NotFound("Passkey not found")
                        }
                        val user = AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                            .singleOrNull()
                        val remainingPasskeys = AdminPasskeysTable.selectAll()
                            .where { AdminPasskeysTable.userId eq principal.userId }
                            .count()
                        if (user != null && !user[AdminUsersTable.totpEnabled] && remainingPasskeys == 0L) {
                            AdminRecoveryCodesTable.deleteWhere { AdminRecoveryCodesTable.userId eq principal.userId }
                        }
                    }
                    call.respond(OkResponse())
                }
            }

            patch("/profile") {
                val principal = call.requireAuth(authService, db)
                val req = call.receive<UpdateProfileRequest>()
                val now = Instant.now().toString()

                val updated = db.dbQuery {
                    val existing = AdminUsersTable.selectAll().where { AdminUsersTable.id eq principal.userId }
                        .singleOrNull() ?: throw ApiException.Unauthorized()
                    val displayName = req.displayName?.let { AsteriskSanitizer.validateName(it, "displayName") }
                        ?: existing[AdminUsersTable.displayName]
                    val language = req.language?.let { validateLanguage(it) } ?: existing[AdminUsersTable.language]
                    AdminUsersTable.update({ AdminUsersTable.id eq principal.userId }) {
                        it[AdminUsersTable.displayName] = displayName
                        it[AdminUsersTable.language] = language
                        it[updatedAt] = now
                    }
                    AdminUserDto(principal.userId, existing[AdminUsersTable.username], displayName, language)
                }
                call.respond(AuthUserResponse(updated))
            }
        }
    }
}

private fun validateLanguage(lang: String?): String {
    val normalized = lang?.trim()?.lowercase()?.ifBlank { "de" } ?: "de"
    return if (normalized in setOf("de", "en")) normalized else throw ApiException.BadRequest("Language must be 'de' or 'en'")
}

private fun ResultRow.toUserDto() = AdminUserDto(
    id = this[AdminUsersTable.id],
    username = this[AdminUsersTable.username],
    displayName = this[AdminUsersTable.displayName],
    language = this[AdminUsersTable.language],
)

private fun ResultRow.toPasskeyDto() = PasskeyDto(
    id = this[AdminPasskeysTable.id],
    name = this[AdminPasskeysTable.name],
    algorithm = this[AdminPasskeysTable.algorithm],
    transports = this[AdminPasskeysTable.transports].split(',').filter { it.isNotBlank() },
    backupEligible = this[AdminPasskeysTable.backupEligible],
    backedUp = this[AdminPasskeysTable.backedUp],
    createdAt = this[AdminPasskeysTable.createdAt],
    lastUsedAt = this[AdminPasskeysTable.lastUsedAt],
)

private fun ResultRow.toCredentialDescriptor() = WebAuthnCredentialDescriptorDto(
    id = this[AdminPasskeysTable.credentialId],
    transports = this[AdminPasskeysTable.transports].split(',').filter { it.isNotBlank() },
)

private fun ResultRow.toStoredMaterial() = StoredPasskeyMaterial(
    credentialId = this[AdminPasskeysTable.credentialId],
    publicKeyCborBase64Url = this[AdminPasskeysTable.publicKeyCbor],
    algorithm = this[AdminPasskeysTable.algorithm],
    signCount = this[AdminPasskeysTable.signCount],
)
