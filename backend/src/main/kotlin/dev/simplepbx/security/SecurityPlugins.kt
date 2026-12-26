package dev.simplepbx.security

import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.AdminUsersTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.ApiException
import io.ktor.http.Cookie
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.plugins.origin
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingResolveContext
import io.ktor.util.AttributeKey
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll

val AuthPrincipalKey = AttributeKey<AuthPrincipal>("SimplePbxAuthPrincipal")
const val CSRF_HEADER_NAME = "X-SimplePBX-CSRF"
const val CSRF_HEADER_VALUE = "1"

suspend fun ApplicationCall.resolveAuth(authService: AuthService, db: DatabaseFactory): AuthPrincipal? {
    attributes.getOrNull(AuthPrincipalKey)?.let { return it }
    val token = request.cookies[AuthService.COOKIE_NAME] ?: return null
    val jwtPrincipal = authService.verifyToken(token) ?: return null
    val currentTv = db.dbQuery {
        AdminUsersTable.selectAll()
            .where { AdminUsersTable.id eq jwtPrincipal.userId }
            .singleOrNull()
            ?.get(AdminUsersTable.tokenVersion)
    } ?: return null
    if (currentTv != jwtPrincipal.tokenVersion) return null
    attributes.put(AuthPrincipalKey, jwtPrincipal)
    return jwtPrincipal
}

suspend fun ApplicationCall.requireAuth(authService: AuthService, db: DatabaseFactory): AuthPrincipal =
    resolveAuth(authService, db) ?: throw ApiException.Unauthorized()

fun ApplicationCall.setSessionCookie(token: String, config: AppConfig) {
    val secure = config.cookieSecure || request.origin.scheme.equals("https", ignoreCase = true)
    response.cookies.append(
        Cookie(
            name = AuthService.COOKIE_NAME,
            value = token,
            maxAge = AuthService.TOKEN_TTL_SECONDS.toInt(),
            httpOnly = true,
            secure = secure,
            path = "/",
            extensions = mapOf("SameSite" to "Lax"),
        ),
    )
}

fun ApplicationCall.clearSessionCookie(config: AppConfig) {
    val secure = config.cookieSecure || request.origin.scheme.equals("https", ignoreCase = true)
    response.cookies.append(
        Cookie(
            name = AuthService.COOKIE_NAME,
            value = "",
            maxAge = 0,
            httpOnly = true,
            secure = secure,
            path = "/",
            extensions = mapOf("SameSite" to "Lax"),
        ),
    )
}

fun validateOrigin(call: ApplicationCall, config: AppConfig) {
    val originHeader = call.request.headers["Origin"]?.trim()?.trimEnd('/')
    val refererHeader = call.request.headers["Referer"]?.trim()
    val candidateOrigin = when {
        !originHeader.isNullOrEmpty() -> originHeader
        !refererHeader.isNullOrEmpty() -> extractOrigin(refererHeader)
        else -> null
    } ?: return

    val normalizedCandidate = candidateOrigin.lowercase()
    val requireHttps = config.cookieSecure || call.request.origin.scheme.equals("https", ignoreCase = true)
    val allowedPublic = config.publicOrigins.map { it.lowercase() }.toSet()
    if (requireHttps && normalizedCandidate.startsWith("http://") && normalizedCandidate !in allowedPublic) {
        throw ApiException.Forbidden("Insecure request origin", "CSRF_ORIGIN_MISMATCH")
    }

    val expectedOrigin = buildString {
        append(call.request.origin.scheme.lowercase())
        append("://")
        append(call.request.origin.serverHost.lowercase())
        val port = call.request.origin.serverPort
        val scheme = call.request.origin.scheme.lowercase()
        if ((scheme == "http" && port != 80) || (scheme == "https" && port != 443)) {
            append(':').append(port)
        }
    }

    val hostHeader = call.request.headers["Host"]?.lowercase()?.trim()
    val matchesExpected = normalizedCandidate == expectedOrigin
    val matchesHostHeader = hostHeader != null && (
        (!requireHttps && normalizedCandidate == "http://$hostHeader") ||
            normalizedCandidate == "https://$hostHeader"
        )
    val matchesPublic = normalizedCandidate in allowedPublic

    if (!matchesExpected && !matchesHostHeader && !matchesPublic) {
        throw ApiException.Forbidden("Invalid request origin", "CSRF_ORIGIN_MISMATCH")
    }
}

private fun extractOrigin(referer: String): String? = runCatching {
    val parsed = Url(referer)
    val port = parsed.specifiedPort
    val defaultPort = parsed.protocol.defaultPort
    buildString {
        append(parsed.protocol.name.lowercase())
        append("://")
        append(parsed.host.lowercase())
        if (port > 0 && port != defaultPort) {
            append(':').append(port)
        }
    }
}.getOrNull()

fun Application.installCsrfProtection(config: AppConfig) {
    val mutatingMethods = setOf(HttpMethod.Post, HttpMethod.Put, HttpMethod.Patch, HttpMethod.Delete)
    intercept(ApplicationCallPipeline.Plugins) {
        val path = call.request.path()
        if (path.startsWith("/api/") && call.request.httpMethod in mutatingMethods) {
            val csrfHeader = call.request.headers[CSRF_HEADER_NAME]
            if (csrfHeader != CSRF_HEADER_VALUE) {
                throw ApiException.Forbidden("Missing or invalid $CSRF_HEADER_NAME header", "CSRF_MISSING")
            }
            validateOrigin(call, config)
        }
    }
}

fun createRequireAuthPlugin(
    authService: AuthService,
    db: DatabaseFactory,
    config: AppConfig? = null,
    respondPlain401: Boolean = false,
) = createRouteScopedPlugin("SimplePbxRequireAuth-${if (respondPlain401) "ws" else "api"}") {
    onCall { call ->
        if (config != null) {
            // CSWSH protection for WebSocket upgrades: reject mismatched Origin headers before upgrade
            validateOrigin(call, config)
        }
        if (call.resolveAuth(authService, db) == null) {
            if (respondPlain401) {
                call.respond(HttpStatusCode.Unauthorized)
            } else {
                throw ApiException.Unauthorized()
            }
        }
    }
}

fun Route.withAuth(authService: AuthService, db: DatabaseFactory, build: Route.() -> Unit): Route {
    val child = createChild(AuthRouteSelector())
    child.install(createRequireAuthPlugin(authService, db))
    child.build()
    return child
}

private class AuthRouteSelector : RouteSelector() {
    override suspend fun evaluate(
        context: RoutingResolveContext,
        segmentIndex: Int,
    ): RouteSelectorEvaluation = RouteSelectorEvaluation.Transparent
}
