package dev.simplepbx

import dev.simplepbx.api.registerApiTokenRoutes
import dev.simplepbx.api.registerAuthRoutes
import dev.simplepbx.api.registerOperationsRoutes
import dev.simplepbx.api.registerTelephonyRoutes
import dev.simplepbx.asterisk.AmiClient
import dev.simplepbx.asterisk.AmiGateway
import dev.simplepbx.asterisk.ConfigApplyService
import dev.simplepbx.asterisk.LiveStateService
import dev.simplepbx.asterisk.SipWebSocketProxy
import dev.simplepbx.asterisk.TrunkConnectionTester
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.ApiErrorBody
import dev.simplepbx.domain.ApiErrorResponse
import dev.simplepbx.domain.ApiException
import dev.simplepbx.security.ApiTokenService
import dev.simplepbx.security.AuthService
import dev.simplepbx.security.TotpService
import dev.simplepbx.security.WebAuthnService
import dev.simplepbx.security.installCsrfProtection
import dev.simplepbx.services.AcmeService
import dev.simplepbx.services.AudioService
import dev.simplepbx.services.BackupService
import dev.simplepbx.services.CdrService
import dev.simplepbx.services.ConferenceService
import dev.simplepbx.services.DashboardService
import dev.simplepbx.services.ExtensionService
import dev.simplepbx.services.HolidayService
import dev.simplepbx.services.InboundRouteService
import dev.simplepbx.services.IvrService
import dev.simplepbx.services.MohClassService
import dev.simplepbx.services.OutboundRouteService
import dev.simplepbx.services.PublicIpDetector
import dev.simplepbx.services.QueueService
import dev.simplepbx.services.ReferenceChecker
import dev.simplepbx.services.RingGroupService
import dev.simplepbx.services.SystemService
import dev.simplepbx.services.SystemSettingsService
import dev.simplepbx.services.TimeConditionService
import dev.simplepbx.services.TimeGroupService
import dev.simplepbx.services.TrunkService
import dev.simplepbx.services.VoicemailService
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.defaultForFilePath
import io.ktor.http.withCharset
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticResources
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import kotlin.time.Duration.Companion.seconds

private val appLogger = LoggerFactory.getLogger("dev.simplepbx.Application")

fun main() {
    val config = AppConfig.fromEnv()
    embeddedServer(Netty, host = "0.0.0.0", port = config.port) {
        configureSimplePbx(config)
    }.start(wait = true)
}

fun Application.configureSimplePbx(
    config: AppConfig = AppConfig.fromEnv(),
    amiOverride: AmiGateway? = null,
) {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    val db = DatabaseFactory(config.dbFile).also { it.init() }
    val authService = AuthService(config.jwtSecret)
    val apiTokenService = ApiTokenService(
        db = db,
        json = json,
        maxFailedAttemptsPerMinute = maxOf(config.rateLimitMax * 3, 30),
    )
    val totpService = TotpService(config.jwtSecret)
    val webAuthnService = WebAuthnService()
    val ownedAmi = if (amiOverride == null) {
        AmiClient(
            host = config.asteriskAmiHost,
            port = config.asteriskAmiPort,
            username = config.asteriskAmiUser,
            secret = config.asteriskAmiSecret,
            enabled = config.asteriskAmiEnabled,
        ).also { it.start() }
    } else {
        null
    }
    val ami: AmiGateway = amiOverride ?: ownedAmi!!

    val configApply = ConfigApplyService(config, db, ami, json)
    val liveState = LiveStateService(ami, db, json).also { it.start() }
    configApply.onApplied = { liveState.onConfigApplied() }
    val trunkConnectionTester = TrunkConnectionTester(ami)
    val refs = ReferenceChecker(json)
    val settingsService = SystemSettingsService(db, configApply)
    val extensionService = ExtensionService(db, json, refs, configApply, liveState)
    val trunkService = TrunkService(db, refs, configApply, liveState, trunkConnectionTester)
    val inboundRouteService = InboundRouteService(db, json, configApply)
    val outboundRouteService = OutboundRouteService(db, json, configApply)
    val ringGroupService = RingGroupService(db, json, refs, configApply)
    val ivrService = IvrService(db, json, refs, configApply)
    val timeGroupService = TimeGroupService(db, json, refs, configApply)
    val holidayService = HolidayService(db, configApply)
    val timeConditionService = TimeConditionService(db, json, refs, configApply)
    val queueService = QueueService(db, json, refs, configApply)
    val conferenceService = ConferenceService(db, refs, configApply)
    val mohClassService = MohClassService(config, db, refs, configApply)
    val audioService = AudioService(config, db, refs, configApply)
    val voicemailService = VoicemailService(config, liveState)
    val cdrService = CdrService(db)
    val dashboardService = DashboardService(db, liveState, voicemailService)
    val backupService = BackupService(config, db, configApply)
    val publicIpDetector = PublicIpDetector(enabled = config.detectPublicIp)
    val acmeService = AcmeService(config, db, ami, json)
    val systemService = SystemService(ami)
    val sipWsProxy = SipWebSocketProxy(config, authService, db)

    monitor.subscribe(ApplicationStopped) {
        sipWsProxy.close()
        liveState.close()
        ownedAmi?.close()
        db.close()
    }

    if (config.trustForwardedHeaders) {
        install(XForwardedHeaders)
    }

    install(DefaultHeaders) {
        header("X-Content-Type-Options", "nosniff")
        header("X-Frame-Options", "DENY")
        header("Referrer-Policy", "same-origin")
        header("Permissions-Policy", "camera=(), geolocation=(), microphone=(self)")
        header(
            "Content-Security-Policy",
            "default-src 'self'; script-src 'self'; worker-src 'self'; manifest-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self' data:; img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self' ws: wss:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'",
        )
        if (config.cookieSecure) {
            header("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
        }
    }

    install(CallLogging) {
        level = Level.INFO
        filter { call ->
            val p = call.request.path()
            p.startsWith("/api/") || p.startsWith("/ws/")
        }
        format { call ->
            val status = call.response.status()
            val method = call.request.httpMethod.value
            val path = call.request.path()
            "$method $path -> ${status?.value ?: "?"}"
        }
    }

    install(ContentNegotiation) {
        json(json)
    }

    install(WebSockets) {
        pingPeriod = 20.seconds
        timeout = 30.seconds
        maxFrameSize = 1024L * 1024L
    }

    install(RateLimit) {
        register(RateLimitName("auth")) {
            rateLimiter(limit = config.rateLimitMax, refillPeriod = 60.seconds)
            requestKey { call -> call.request.origin.remoteHost }
        }
        register(RateLimitName("auth-sensitive")) {
            rateLimiter(limit = config.rateLimitMax, refillPeriod = 60.seconds)
            requestKey { call -> call.request.origin.remoteHost }
        }
        register(RateLimitName("upload")) {
            rateLimiter(limit = 20, refillPeriod = 60.seconds)
            requestKey { call -> call.request.origin.remoteHost }
        }
        register(RateLimitName("trunk-test")) {
            rateLimiter(limit = 10, refillPeriod = 60.seconds)
            requestKey { call -> call.request.origin.remoteHost }
        }
        register(RateLimitName("acme-trigger")) {
            rateLimiter(limit = 5, refillPeriod = 60.seconds)
            requestKey { call -> call.request.origin.remoteHost }
        }
    }

    install(StatusPages) {
        exception<ApiException> { call, cause ->
            call.respond(
                cause.status,
                ApiErrorResponse(ApiErrorBody(cause.code, cause.message, cause.details)),
            )
        }
        exception<BadRequestException> { call, _ ->
            call.respond(
                HttpStatusCode.BadRequest,
                ApiErrorResponse(ApiErrorBody("BAD_REQUEST", "Invalid request body")),
            )
        }
        exception<SerializationException> { call, _ ->
            call.respond(
                HttpStatusCode.BadRequest,
                ApiErrorResponse(ApiErrorBody("INVALID_JSON", "Malformed JSON payload")),
            )
        }
        status(HttpStatusCode.TooManyRequests) { call, status ->
            call.respond(
                status,
                ApiErrorResponse(ApiErrorBody("RATE_LIMITED", "Too many requests. Please try again later.")),
            )
        }
        exception<Throwable> { call, cause ->
            appLogger.error("Unhandled error on {} {}: {}", call.request.httpMethod.value, call.request.path(), cause.message, cause)
            call.respond(
                HttpStatusCode.InternalServerError,
                ApiErrorResponse(ApiErrorBody("INTERNAL_ERROR", "An internal error occurred")),
            )
        }
    }

    installCsrfProtection(config)

    routing {
        registerAuthRoutes(config, db, authService, apiTokenService, totpService, webAuthnService, ami, publicIpDetector)
        registerApiTokenRoutes(authService, db, apiTokenService, json)
        registerTelephonyRoutes(
            authService = authService,
            apiTokenService = apiTokenService,
            db = db,
            dashboard = dashboardService,
            extensions = extensionService,
            trunks = trunkService,
            inboundRoutes = inboundRouteService,
            outboundRoutes = outboundRouteService,
            ringGroups = ringGroupService,
            ivrs = ivrService,
            timeGroups = timeGroupService,
            holidays = holidayService,
            timeConditions = timeConditionService,
            queues = queueService,
            conferences = conferenceService,
            liveState = liveState,
        )
        registerOperationsRoutes(
            config = config,
            authService = authService,
            apiTokenService = apiTokenService,
            db = db,
            json = json,
            voicemail = voicemailService,
            audio = audioService,
            mohClasses = mohClassService,
            cdrs = cdrService,
            liveState = liveState,
            configApply = configApply,
            settings = settingsService,
            system = systemService,
            backup = backupService,
            publicIpDetector = publicIpDetector,
            acme = acmeService,
            sipWsProxy = sipWsProxy,
        )

        // Return JSON 404 for unknown API and WebSocket endpoints
        route("/api") {
            handle {
                call.respond(
                    HttpStatusCode.NotFound,
                    ApiErrorResponse(ApiErrorBody("NOT_FOUND", "Endpoint not found")),
                )
            }
        }
        route("/api/{path...}") {
            handle {
                call.respond(
                    HttpStatusCode.NotFound,
                    ApiErrorResponse(ApiErrorBody("NOT_FOUND", "Endpoint not found")),
                )
            }
        }
        route("/ws/{path...}") {
            handle {
                call.respond(
                    HttpStatusCode.NotFound,
                    ApiErrorResponse(ApiErrorBody("NOT_FOUND", "Endpoint not found")),
                )
            }
        }

        // Serve built SPA static assets from classpath `static/` with SPA fallback ONLY when no resource matches
        staticResources("/", "static", index = "index.html") {
            default("index.html")
            enableAutoHeadResponse()
            contentType { url ->
                when {
                    url.path.endsWith(".webmanifest", ignoreCase = true) ->
                        ContentType("application", "manifest+json").withCharset(Charsets.UTF_8)
                    url.path.endsWith(".ico", ignoreCase = true) ->
                        ContentType("image", "x-icon")
                    else -> ContentType.defaultForFilePath(url.path)
                }
            }
            cacheControl { url ->
                val path = url.path
                when {
                    path.endsWith("/sw.js") ||
                        path.endsWith("/manifest.webmanifest") ||
                        path.endsWith("/index.html") ||
                        path.endsWith("/offline.html") ->
                        listOf(CacheControl.NoCache(null))
                    path.contains("/assets/") ->
                        listOf(CacheControl.MaxAge(maxAgeSeconds = 31536000, visibility = CacheControl.Visibility.Public))
                    else ->
                        listOf(CacheControl.MaxAge(maxAgeSeconds = 86400, visibility = CacheControl.Visibility.Public))
                }
            }
        }
    }
}
