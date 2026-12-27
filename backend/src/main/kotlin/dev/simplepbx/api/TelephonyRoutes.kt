package dev.simplepbx.api

import dev.simplepbx.asterisk.LiveStateService
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.ApiScope
import dev.simplepbx.domain.ConferenceKickRequest
import dev.simplepbx.domain.ConferenceMuteRequest
import dev.simplepbx.domain.ConferenceRequest
import dev.simplepbx.domain.ExtensionRequest
import dev.simplepbx.domain.HolidayRequest
import dev.simplepbx.domain.InboundRouteRequest
import dev.simplepbx.domain.IvrMenuRequest
import dev.simplepbx.domain.OkResponse
import dev.simplepbx.domain.OutboundRouteRequest
import dev.simplepbx.domain.ProviderPresets
import dev.simplepbx.domain.QueuePauseRequest
import dev.simplepbx.domain.QueueRequest
import dev.simplepbx.domain.RingGroupRequest
import dev.simplepbx.domain.SipTrunkRequest
import dev.simplepbx.domain.TimeConditionOverrideRequest
import dev.simplepbx.domain.TimeConditionRequest
import dev.simplepbx.domain.TimeGroupRequest
import dev.simplepbx.domain.TrunkTestRequest
import dev.simplepbx.security.ApiTokenService
import dev.simplepbx.security.AuthService
import dev.simplepbx.security.withScope
import dev.simplepbx.services.ConferenceService
import dev.simplepbx.services.DashboardService
import dev.simplepbx.services.ExtensionService
import dev.simplepbx.services.HolidayService
import dev.simplepbx.services.InboundRouteService
import dev.simplepbx.services.IvrService
import dev.simplepbx.services.OutboundRouteService
import dev.simplepbx.services.QueueService
import dev.simplepbx.services.RingGroupService
import dev.simplepbx.services.TimeConditionService
import dev.simplepbx.services.TimeGroupService
import dev.simplepbx.services.TrunkService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route

internal fun ApplicationCall.intParam(name: String): Int =
    parameters[name]?.toIntOrNull() ?: throw ApiException.BadRequest("Invalid integer parameter '$name'")

internal fun ApplicationCall.stringParam(name: String): String =
    parameters[name]?.takeIf { it.isNotBlank() } ?: throw ApiException.BadRequest("Missing parameter '$name'")

fun Route.registerTelephonyRoutes(
    authService: AuthService,
    apiTokenService: ApiTokenService,
    db: DatabaseFactory,
    dashboard: DashboardService,
    extensions: ExtensionService,
    trunks: TrunkService,
    inboundRoutes: InboundRouteService,
    outboundRoutes: OutboundRouteService,
    ringGroups: RingGroupService,
    ivrs: IvrService,
    timeGroups: TimeGroupService,
    holidays: HolidayService,
    timeConditions: TimeConditionService,
    queues: QueueService,
    conferences: ConferenceService,
    liveState: LiveStateService,
) {
    route("/api") {
        withScope(authService, db, apiTokenService, ApiScope.DASHBOARD_READ) {
            get("/dashboard") {
                call.respond(dashboard.getDashboard())
            }
        }

        route("/extensions") {
            withScope(authService, db, apiTokenService, ApiScope.EXTENSIONS_READ) {
                get { call.respond(extensions.list()) }
                get("/{id}") { call.respond(extensions.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.EXTENSIONS_CREDENTIALS) {
                get("/{id}/credentials") {
                    val host = call.request.origin.serverHost
                    call.respond(extensions.getCredentials(call.intParam("id"), host))
                }
                get("/{id}/webrtc-config") {
                    val host = call.request.origin.serverHost
                    call.respond(extensions.getWebRtcConfig(call.intParam("id"), host))
                }
            }
            withScope(authService, db, apiTokenService, ApiScope.EXTENSIONS_WRITE) {
                post {
                    val req = call.receive<ExtensionRequest>()
                    call.respond(HttpStatusCode.Created, extensions.create(req))
                }
                put("/{id}") {
                    val req = call.receive<ExtensionRequest>()
                    call.respond(extensions.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    extensions.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/trunks") {
            withScope(authService, db, apiTokenService, ApiScope.TRUNKS_READ) {
                get("/presets") { call.respond(ProviderPresets.all) }
                get { call.respond(trunks.list()) }
                get("/{id}") { call.respond(trunks.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.TRUNKS_WRITE) {
                rateLimit(RateLimitName("trunk-test")) {
                    post("/test") {
                        val req = call.receive<TrunkTestRequest>()
                        call.respond(trunks.testConnection(req))
                    }
                }
                post {
                    val req = call.receive<SipTrunkRequest>()
                    call.respond(HttpStatusCode.Created, trunks.create(req))
                }
                put("/{id}") {
                    val req = call.receive<SipTrunkRequest>()
                    call.respond(trunks.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    trunks.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/routes/inbound") {
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_READ) {
                get { call.respond(inboundRoutes.list()) }
                get("/{id}") { call.respond(inboundRoutes.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_WRITE) {
                post {
                    val req = call.receive<InboundRouteRequest>()
                    call.respond(HttpStatusCode.Created, inboundRoutes.create(req))
                }
                put("/{id}") {
                    val req = call.receive<InboundRouteRequest>()
                    call.respond(inboundRoutes.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    inboundRoutes.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/routes/outbound") {
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_READ) {
                get { call.respond(outboundRoutes.list()) }
                get("/{id}") { call.respond(outboundRoutes.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_WRITE) {
                post {
                    val req = call.receive<OutboundRouteRequest>()
                    call.respond(HttpStatusCode.Created, outboundRoutes.create(req))
                }
                put("/{id}") {
                    val req = call.receive<OutboundRouteRequest>()
                    call.respond(outboundRoutes.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    outboundRoutes.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/ring-groups") {
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_READ) {
                get { call.respond(ringGroups.list()) }
                get("/{id}") { call.respond(ringGroups.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_WRITE) {
                post {
                    val req = call.receive<RingGroupRequest>()
                    call.respond(HttpStatusCode.Created, ringGroups.create(req))
                }
                put("/{id}") {
                    val req = call.receive<RingGroupRequest>()
                    call.respond(ringGroups.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    ringGroups.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/ivrs") {
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_READ) {
                get { call.respond(ivrs.list()) }
                get("/{id}") { call.respond(ivrs.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_WRITE) {
                post {
                    val req = call.receive<IvrMenuRequest>()
                    call.respond(HttpStatusCode.Created, ivrs.create(req))
                }
                put("/{id}") {
                    val req = call.receive<IvrMenuRequest>()
                    call.respond(ivrs.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    ivrs.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/time-groups") {
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_READ) {
                get { call.respond(timeGroups.list()) }
                get("/{id}") { call.respond(timeGroups.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_WRITE) {
                post {
                    val req = call.receive<TimeGroupRequest>()
                    call.respond(HttpStatusCode.Created, timeGroups.create(req))
                }
                put("/{id}") {
                    val req = call.receive<TimeGroupRequest>()
                    call.respond(timeGroups.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    timeGroups.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/holidays") {
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_READ) {
                get { call.respond(holidays.list()) }
            }
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_WRITE) {
                post("/preset/de/{year}") {
                    call.respond(holidays.importGermanPreset(call.intParam("year")))
                }
                post {
                    val req = call.receive<HolidayRequest>()
                    call.respond(HttpStatusCode.Created, holidays.create(req))
                }
                put("/{id}") {
                    val req = call.receive<HolidayRequest>()
                    call.respond(holidays.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    holidays.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/time-conditions") {
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_READ) {
                get { call.respond(timeConditions.list()) }
                get("/{id}") { call.respond(timeConditions.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_WRITE) {
                post {
                    val req = call.receive<TimeConditionRequest>()
                    call.respond(HttpStatusCode.Created, timeConditions.create(req))
                }
                put("/{id}") {
                    val req = call.receive<TimeConditionRequest>()
                    call.respond(timeConditions.update(call.intParam("id"), req))
                }
                patch("/{id}/override") {
                    val req = call.receive<TimeConditionOverrideRequest>()
                    call.respond(timeConditions.setOverride(call.intParam("id"), req.manualOverride))
                }
                delete("/{id}") {
                    timeConditions.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/queues") {
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_READ) {
                get { call.respond(queues.list()) }
                get("/{id}") { call.respond(queues.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_WRITE) {
                post {
                    val req = call.receive<QueueRequest>()
                    call.respond(HttpStatusCode.Created, queues.create(req))
                }
                put("/{id}") {
                    val req = call.receive<QueueRequest>()
                    call.respond(queues.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    queues.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
            withScope(authService, db, apiTokenService, ApiScope.LIVE_CONTROL) {
                post("/{id}/members/{extNumber}/pause") {
                    val id = call.intParam("id")
                    queues.get(id) // verify exists
                    val extNumber = call.stringParam("extNumber")
                    val req = call.receive<QueuePauseRequest>()
                    liveState.pauseQueueMember(id, extNumber, req.paused)
                    call.respond(OkResponse())
                }
            }
        }

        route("/conferences") {
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_READ) {
                get { call.respond(conferences.list()) }
                get("/{id}") { call.respond(conferences.get(call.intParam("id"))) }
            }
            withScope(authService, db, apiTokenService, ApiScope.ROUTING_WRITE) {
                post {
                    val req = call.receive<ConferenceRequest>()
                    call.respond(HttpStatusCode.Created, conferences.create(req))
                }
                put("/{id}") {
                    val req = call.receive<ConferenceRequest>()
                    call.respond(conferences.update(call.intParam("id"), req))
                }
                delete("/{id}") {
                    conferences.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
            withScope(authService, db, apiTokenService, ApiScope.LIVE_CONTROL) {
                post("/{number}/mute") {
                    val conf = conferences.findByNumber(call.stringParam("number"))
                    val req = call.receive<ConferenceMuteRequest>()
                    liveState.muteConferenceParticipant(conf.id, req.channel, req.muted)
                    call.respond(OkResponse())
                }
                post("/{number}/kick") {
                    val conf = conferences.findByNumber(call.stringParam("number"))
                    val req = call.receive<ConferenceKickRequest>()
                    liveState.kickConferenceParticipant(conf.id, req.channel)
                    call.respond(OkResponse())
                }
            }
        }
    }
}
