package dev.simplepbx.api

import dev.simplepbx.asterisk.AmiGateway
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.AdminUsersTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.AdminUserDto
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.AuthStatusResponse
import dev.simplepbx.domain.AuthUserResponse
import dev.simplepbx.domain.ChangePasswordRequest
import dev.simplepbx.domain.HealthResponse
import dev.simplepbx.domain.LoginRequest
import dev.simplepbx.domain.OkResponse
import dev.simplepbx.domain.SetupRequest
import dev.simplepbx.domain.UpdateProfileRequest
import dev.simplepbx.security.AsteriskSanitizer
import dev.simplepbx.security.AuthService
import dev.simplepbx.security.clearSessionCookie
import dev.simplepbx.security.requireAuth
import dev.simplepbx.security.resolveAuth
import dev.simplepbx.security.setSessionCookie
import dev.simplepbx.security.withAuth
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
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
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
    ami: AmiGateway,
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
            val setupRequired = db.dbQuery { AdminUsersTable.selectAll().empty() }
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
                ),
            )
        }

        rateLimit(RateLimitName("auth")) {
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

                val accountKey = "${call.request.origin.remoteHost}:${username.lowercase()}"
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

                loginAccountLimiter.clear(accountKey)
                val user = row.toUserDto()
                val tv = row[AdminUsersTable.tokenVersion]
                val token = authService.issueToken(user.id, user.username, tokenVersion = tv)
                call.setSessionCookie(token, config)
                call.respond(AuthUserResponse(user))
            }
        }

        withAuth(authService, db) {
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
