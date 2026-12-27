package dev.simplepbx.api

import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.ApiScope
import dev.simplepbx.domain.ApiScopeCatalog
import dev.simplepbx.domain.CreateApiTokenRequest
import dev.simplepbx.domain.OkResponse
import dev.simplepbx.domain.UpdateApiTokenRequest
import dev.simplepbx.domain.WhoamiResponse
import dev.simplepbx.security.ApiTokenService
import dev.simplepbx.security.AuthService
import dev.simplepbx.security.requireAuth
import dev.simplepbx.security.withAnyAuth
import dev.simplepbx.security.withSessionAuth
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

fun Route.registerApiTokenRoutes(
    authService: AuthService,
    db: DatabaseFactory,
    apiTokenService: ApiTokenService,
    json: Json,
) {
    val prettyJson = Json(json) { prettyPrint = true }

    route("/api") {
        withAnyAuth(authService, db, apiTokenService) {
            get("/whoami") {
                val principal = call.requireAuth(authService, db, apiTokenService)
                val scopes = if (principal.isSession) {
                    ApiScope.entries.map { it.id }
                } else {
                    principal.scopes.sorted()
                }
                call.respond(
                    WhoamiResponse(
                        authType = if (principal.isSession) "session" else "api_token",
                        username = principal.username,
                        userId = principal.userId,
                        tokenId = principal.tokenId,
                        tokenName = principal.tokenName,
                        tokenPrefix = principal.tokenPrefix,
                        scopes = scopes,
                        expiresAt = principal.expiresAt,
                    ),
                )
            }

            get("/openapi.json") {
                val scheme = call.request.origin.scheme.lowercase().let { if (it == "https") "https" else "http" }
                val rawHost = call.request.headers["Host"]?.trim()
                val safeHost = if (!rawHost.isNullOrBlank() && HOST_HEADER_REGEX.matches(rawHost)) {
                    rawHost
                } else {
                    val serverHost = call.request.origin.serverHost
                    val port = call.request.origin.serverPort
                    if ((scheme == "http" && port == 80) || (scheme == "https" && port == 443)) {
                        serverHost
                    } else {
                        "$serverHost:$port"
                    }
                }
                val serverUrl = "$scheme://$safeHost"
                val spec: JsonObject = OpenApiSpecGenerator.generate(serverUrl)
                call.respondText(prettyJson.encodeToString(JsonObject.serializer(), spec), ContentType.Application.Json)
            }
        }

        route("/tokens") {
            withSessionAuth(authService, db, apiTokenService) {
                get("/scopes") {
                    call.respond(ApiScopeCatalog.toResponse())
                }
                get {
                    val principal = call.requireAuth(authService, db, apiTokenService)
                    call.respond(apiTokenService.listForUser(principal.userId))
                }
                rateLimit(RateLimitName("auth-sensitive")) {
                    post {
                        val principal = call.requireAuth(authService, db, apiTokenService)
                        val req = call.receive<CreateApiTokenRequest>()
                        call.respond(HttpStatusCode.Created, apiTokenService.create(principal.userId, req))
                    }
                }
                patch("/{id}") {
                    val principal = call.requireAuth(authService, db, apiTokenService)
                    val req = call.receive<UpdateApiTokenRequest>()
                    call.respond(apiTokenService.update(principal.userId, call.intParam("id"), req))
                }
                delete("/{id}") {
                    val principal = call.requireAuth(authService, db, apiTokenService)
                    apiTokenService.delete(principal.userId, call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }
    }
}

private val HOST_HEADER_REGEX = Regex("^[A-Za-z0-9._:\\[\\]-]{1,255}$")
