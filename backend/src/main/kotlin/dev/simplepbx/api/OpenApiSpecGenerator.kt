package dev.simplepbx.api

import dev.simplepbx.domain.ApiScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object OpenApiSpecGenerator {
    private data class ParamSpec(
        val name: String,
        val location: String,
        val required: Boolean,
        val description: String,
        val schema: JsonObject,
    )

    private data class OperationSpec(
        val method: String,
        val path: String,
        val tag: String,
        val operationId: String,
        val summary: String,
        val description: String,
        val scope: ApiScope? = null,
        val publicEndpoint: Boolean = false,
        val parameters: List<ParamSpec> = emptyList(),
        val requestBodySchema: JsonObject? = null,
        val requestBodyContentType: String = "application/json",
        val responseStatus: String = "200",
        val responseDescription: String = "Success",
        val responseSchema: JsonObject? = null,
        val responseContentType: String = "application/json",
    )

    private val tags = listOf(
        "Health & Auth" to "Public health checks and current identity verification.",
        "Dashboard & Live" to "Real-time PBX state, metrics, and active call control.",
        "Extensions" to "SIP, WebRTC, and dual-mode extensions plus provisioning credentials.",
        "Trunks" to "SIP provider trunks, presets, and connectivity diagnostics.",
        "Inbound & Outbound Routes" to "DID routing, visual call flows, and outbound dial patterns.",
        "Ring Groups" to "Multi-device ringing, announcements, music-on-hold, and failover.",
        "IVR Menus" to "Interactive voice response menus and DTMF branches.",
        "Time & Holidays" to "Time groups, holiday calendars, and manual routing overrides.",
        "Queues" to "Call queues, waiting strategies, and agent pause controls.",
        "Conferences" to "ConfBridge rooms and live participant moderation.",
        "Voicemail" to "Mailbox listing, WAV streaming, folder moves, and deletion.",
        "Audio & MoH" to "Announcement and Music-on-Hold uploads, streaming, and classes.",
        "Call Logs (CDR)" to "Filtered call detail records and CSV export.",
        "Configuration & System" to "Asterisk config apply/export, network settings, ACME TLS, diagnostics, and backups.",
    )

    private fun intIdParam(desc: String = "Numeric resource ID") =
        ParamSpec("id", "path", true, desc, intSchema(minimum = 1, example = 1))

    private fun strPathParam(name: String, desc: String, example: String? = null) =
        ParamSpec(name, "path", true, desc, strSchema(example = example))

    private fun queryParam(name: String, desc: String, schema: JsonObject) =
        ParamSpec(name, "query", false, desc, schema)

    private fun operations(): List<OperationSpec> = listOf(
        // Health & Auth
        OperationSpec("get", "/api/health", "Health & Auth", "getHealth", "Health check", "Returns API liveness, AMI connectivity, and initial setup status.", publicEndpoint = true, responseSchema = refSchema("HealthResponse")),
        OperationSpec("get", "/api/whoami", "Health & Auth", "getWhoami", "Inspect active authentication", "Returns the authenticated user, auth type (session or api_token), granted scopes, and expiry metadata.", responseSchema = refSchema("WhoamiResponse")),
        OperationSpec("get", "/api/openapi.json", "Health & Auth", "getOpenApiSpec", "Download OpenAPI 3.1 schema", "Serves this live OpenAPI 3.1.0 specification as JSON.", responseSchema = freeObjSchema("OpenAPI 3.1.0 document")),

        // Dashboard & Live
        OperationSpec("get", "/api/dashboard", "Dashboard & Live", "getDashboard", "Get dashboard summary", "Aggregated counts, AMI/config status, today's call metrics, and recent CDRs.", scope = ApiScope.DASHBOARD_READ, responseSchema = refSchema("DashboardDto")),
        OperationSpec("get", "/api/live/state", "Dashboard & Live", "getLiveState", "Get live Asterisk state", "Returns registered endpoints, trunks, active channels, queues, and conference rooms.", scope = ApiScope.DASHBOARD_READ, responseSchema = refSchema("LiveStateDto")),
        OperationSpec("post", "/api/live/channels/hangup", "Dashboard & Live", "hangupChannel", "Hang up an active channel", "Terminates a live Asterisk channel via AMI.", scope = ApiScope.LIVE_CONTROL, requestBodySchema = refSchema("HangupChannelRequest"), responseSchema = refSchema("OkResponse")),

        // Extensions
        OperationSpec("get", "/api/extensions", "Extensions", "listExtensions", "List extensions", "Lists all configured extensions with online status (no passwords).", scope = ApiScope.EXTENSIONS_READ, responseSchema = arraySchema(refSchema("ExtensionDto"))),
        OperationSpec("get", "/api/extensions/{id}", "Extensions", "getExtension", "Get extension", "Fetches a single extension by ID.", scope = ApiScope.EXTENSIONS_READ, parameters = listOf(intIdParam("Extension ID")), responseSchema = refSchema("ExtensionDto")),
        OperationSpec("get", "/api/extensions/{id}/credentials", "Extensions", "getExtensionCredentials", "Get SIP & WebRTC credentials", "Sensitive endpoint returning plaintext SIP password, voicemail PIN, and transport ports for provisioning.", scope = ApiScope.EXTENSIONS_CREDENTIALS, parameters = listOf(intIdParam("Extension ID")), responseSchema = refSchema("ExtensionCredentialsDto")),
        OperationSpec("get", "/api/extensions/{id}/webrtc-config", "Extensions", "getExtensionWebRtcConfig", "Get WebRTC softphone config", "Sensitive endpoint returning credentials and WebSocket path for JsSIP/WebRTC.", scope = ApiScope.EXTENSIONS_CREDENTIALS, parameters = listOf(intIdParam("Extension ID")), responseSchema = refSchema("WebRtcConfigDto")),
        OperationSpec("post", "/api/extensions", "Extensions", "createExtension", "Create extension", "Creates a new SIP, WebRTC, or dual-mode (BOTH) extension.", scope = ApiScope.EXTENSIONS_WRITE, requestBodySchema = refSchema("ExtensionRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("ExtensionDto")),
        OperationSpec("put", "/api/extensions/{id}", "Extensions", "updateExtension", "Update extension", "Replaces extension settings. Leave password empty to keep the current password.", scope = ApiScope.EXTENSIONS_WRITE, parameters = listOf(intIdParam("Extension ID")), requestBodySchema = refSchema("ExtensionRequest"), responseSchema = refSchema("ExtensionDto")),
        OperationSpec("delete", "/api/extensions/{id}", "Extensions", "deleteExtension", "Delete extension", "Deletes an extension if not referenced by routes, queues, or ring groups.", scope = ApiScope.EXTENSIONS_WRITE, parameters = listOf(intIdParam("Extension ID")), responseSchema = refSchema("OkResponse")),

        // Trunks
        OperationSpec("get", "/api/trunks/presets", "Trunks", "listTrunkPresets", "List SIP provider presets", "Returns built-in preset templates for common VoIP providers.", scope = ApiScope.TRUNKS_READ, responseSchema = arraySchema(freeObjSchema("Trunk provider preset"))),
        OperationSpec("get", "/api/trunks", "Trunks", "listTrunks", "List SIP trunks", "Lists all configured SIP trunks and their live registration status.", scope = ApiScope.TRUNKS_READ, responseSchema = arraySchema(refSchema("SipTrunkDto"))),
        OperationSpec("get", "/api/trunks/{id}", "Trunks", "getTrunk", "Get SIP trunk", "Fetches a single SIP trunk by ID.", scope = ApiScope.TRUNKS_READ, parameters = listOf(intIdParam("Trunk ID")), responseSchema = refSchema("SipTrunkDto")),
        OperationSpec("post", "/api/trunks/test", "Trunks", "testTrunk", "Test trunk connection", "Runs DNS, TCP/TLS reachability, and Asterisk/SRTP readiness checks for a trunk configuration.", scope = ApiScope.TRUNKS_WRITE, requestBodySchema = refSchema("TrunkTestRequest"), responseSchema = refSchema("TrunkTestResponse")),
        OperationSpec("post", "/api/trunks", "Trunks", "createTrunk", "Create SIP trunk", "Adds a new registration or IP-auth SIP trunk.", scope = ApiScope.TRUNKS_WRITE, requestBodySchema = refSchema("SipTrunkRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("SipTrunkDto")),
        OperationSpec("put", "/api/trunks/{id}", "Trunks", "updateTrunk", "Update SIP trunk", "Updates a SIP trunk configuration. Leave password null/omitted to keep the stored secret.", scope = ApiScope.TRUNKS_WRITE, parameters = listOf(intIdParam("Trunk ID")), requestBodySchema = refSchema("SipTrunkRequest"), responseSchema = refSchema("SipTrunkDto")),
        OperationSpec("delete", "/api/trunks/{id}", "Trunks", "deleteTrunk", "Delete SIP trunk", "Deletes a SIP trunk if not referenced by routes.", scope = ApiScope.TRUNKS_WRITE, parameters = listOf(intIdParam("Trunk ID")), responseSchema = refSchema("OkResponse")),

        // Inbound & Outbound Routes
        OperationSpec("get", "/api/routes/inbound", "Inbound & Outbound Routes", "listInboundRoutes", "List inbound routes", "Lists inbound DID routes including optional visual call flow definitions.", scope = ApiScope.ROUTING_READ, responseSchema = arraySchema(refSchema("InboundRouteDto"))),
        OperationSpec("get", "/api/routes/inbound/{id}", "Inbound & Outbound Routes", "getInboundRoute", "Get inbound route", "Fetches an inbound route and its call flow definition.", scope = ApiScope.ROUTING_READ, parameters = listOf(intIdParam("Inbound route ID")), responseSchema = refSchema("InboundRouteDto")),
        OperationSpec("post", "/api/routes/inbound", "Inbound & Outbound Routes", "createInboundRoute", "Create inbound route", "Creates an inbound route targeting a destination or a visual call flow.", scope = ApiScope.ROUTING_WRITE, requestBodySchema = refSchema("InboundRouteRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("InboundRouteDto")),
        OperationSpec("put", "/api/routes/inbound/{id}", "Inbound & Outbound Routes", "updateInboundRoute", "Update inbound route", "Updates an inbound route and optional visual call flow.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Inbound route ID")), requestBodySchema = refSchema("InboundRouteRequest"), responseSchema = refSchema("InboundRouteDto")),
        OperationSpec("delete", "/api/routes/inbound/{id}", "Inbound & Outbound Routes", "deleteInboundRoute", "Delete inbound route", "Deletes an inbound route.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Inbound route ID")), responseSchema = refSchema("OkResponse")),
        OperationSpec("get", "/api/routes/outbound", "Inbound & Outbound Routes", "listOutboundRoutes", "List outbound routes", "Lists outbound dial patterns and trunk failover order.", scope = ApiScope.ROUTING_READ, responseSchema = arraySchema(refSchema("OutboundRouteDto"))),
        OperationSpec("get", "/api/routes/outbound/{id}", "Inbound & Outbound Routes", "getOutboundRoute", "Get outbound route", "Fetches a single outbound route.", scope = ApiScope.ROUTING_READ, parameters = listOf(intIdParam("Outbound route ID")), responseSchema = refSchema("OutboundRouteDto")),
        OperationSpec("post", "/api/routes/outbound", "Inbound & Outbound Routes", "createOutboundRoute", "Create outbound route", "Creates an outbound dial pattern (e.g. _+. or _0. with strip/prepend digits).", scope = ApiScope.ROUTING_WRITE, requestBodySchema = refSchema("OutboundRouteRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("OutboundRouteDto")),
        OperationSpec("put", "/api/routes/outbound/{id}", "Inbound & Outbound Routes", "updateOutboundRoute", "Update outbound route", "Updates an outbound dial pattern and trunk list.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Outbound route ID")), requestBodySchema = refSchema("OutboundRouteRequest"), responseSchema = refSchema("OutboundRouteDto")),
        OperationSpec("delete", "/api/routes/outbound/{id}", "Inbound & Outbound Routes", "deleteOutboundRoute", "Delete outbound route", "Deletes an outbound route.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Outbound route ID")), responseSchema = refSchema("OkResponse")),

        // Ring Groups
        OperationSpec("get", "/api/ring-groups", "Ring Groups", "listRingGroups", "List ring groups", "Lists all ring groups with announcements, ring music mode, and failover targets.", scope = ApiScope.ROUTING_READ, responseSchema = arraySchema(refSchema("RingGroupDto"))),
        OperationSpec("get", "/api/ring-groups/{id}", "Ring Groups", "getRingGroup", "Get ring group", "Fetches a single ring group by ID.", scope = ApiScope.ROUTING_READ, parameters = listOf(intIdParam("Ring group ID")), responseSchema = refSchema("RingGroupDto")),
        OperationSpec("post", "/api/ring-groups", "Ring Groups", "createRingGroup", "Create ring group", "Creates a ring group with optional connecting/unavailable announcements and MoH.", scope = ApiScope.ROUTING_WRITE, requestBodySchema = refSchema("RingGroupRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("RingGroupDto")),
        OperationSpec("put", "/api/ring-groups/{id}", "Ring Groups", "updateRingGroup", "Update ring group", "Updates a ring group configuration.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Ring group ID")), requestBodySchema = refSchema("RingGroupRequest"), responseSchema = refSchema("RingGroupDto")),
        OperationSpec("delete", "/api/ring-groups/{id}", "Ring Groups", "deleteRingGroup", "Delete ring group", "Deletes a ring group if unreferenced.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Ring group ID")), responseSchema = refSchema("OkResponse")),

        // IVR Menus
        OperationSpec("get", "/api/ivrs", "IVR Menus", "listIvrs", "List IVR menus", "Lists all DTMF IVR menus and options.", scope = ApiScope.ROUTING_READ, responseSchema = arraySchema(refSchema("IvrMenuDto"))),
        OperationSpec("get", "/api/ivrs/{id}", "IVR Menus", "getIvr", "Get IVR menu", "Fetches a single IVR menu by ID.", scope = ApiScope.ROUTING_READ, parameters = listOf(intIdParam("IVR ID")), responseSchema = refSchema("IvrMenuDto")),
        OperationSpec("post", "/api/ivrs", "IVR Menus", "createIvr", "Create IVR menu", "Creates a new IVR menu.", scope = ApiScope.ROUTING_WRITE, requestBodySchema = refSchema("IvrMenuRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("IvrMenuDto")),
        OperationSpec("put", "/api/ivrs/{id}", "IVR Menus", "updateIvr", "Update IVR menu", "Updates an IVR menu and its digit mappings.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("IVR ID")), requestBodySchema = refSchema("IvrMenuRequest"), responseSchema = refSchema("IvrMenuDto")),
        OperationSpec("delete", "/api/ivrs/{id}", "IVR Menus", "deleteIvr", "Delete IVR menu", "Deletes an IVR menu if unreferenced.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("IVR ID")), responseSchema = refSchema("OkResponse")),

        // Time & Holidays
        OperationSpec("get", "/api/time-groups", "Time & Holidays", "listTimeGroups", "List time groups", "Lists reusable business-hour schedules.", scope = ApiScope.ROUTING_READ, responseSchema = arraySchema(refSchema("TimeGroupDto"))),
        OperationSpec("get", "/api/time-groups/{id}", "Time & Holidays", "getTimeGroup", "Get time group", "Fetches a single time group by ID.", scope = ApiScope.ROUTING_READ, parameters = listOf(intIdParam("Time group ID")), responseSchema = refSchema("TimeGroupDto")),
        OperationSpec("post", "/api/time-groups", "Time & Holidays", "createTimeGroup", "Create time group", "Creates a time group schedule.", scope = ApiScope.ROUTING_WRITE, requestBodySchema = refSchema("TimeGroupRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("TimeGroupDto")),
        OperationSpec("put", "/api/time-groups/{id}", "Time & Holidays", "updateTimeGroup", "Update time group", "Updates a time group schedule.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Time group ID")), requestBodySchema = refSchema("TimeGroupRequest"), responseSchema = refSchema("TimeGroupDto")),
        OperationSpec("delete", "/api/time-groups/{id}", "Time & Holidays", "deleteTimeGroup", "Delete time group", "Deletes a time group if unreferenced.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Time group ID")), responseSchema = refSchema("OkResponse")),
        OperationSpec("get", "/api/holidays", "Time & Holidays", "listHolidays", "List holidays", "Lists configured holidays.", scope = ApiScope.ROUTING_READ, responseSchema = arraySchema(refSchema("HolidayDto"))),
        OperationSpec("post", "/api/holidays/preset/de/{year}", "Time & Holidays", "importGermanHolidays", "Import German public holidays", "Imports national German holidays for the specified year.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(ParamSpec("year", "path", true, "Calendar year (e.g. 2027)", intSchema(minimum = 2000, maximum = 2100, example = 2027))), responseSchema = arraySchema(refSchema("HolidayDto"))),
        OperationSpec("post", "/api/holidays", "Time & Holidays", "createHoliday", "Create holiday", "Adds a custom holiday date.", scope = ApiScope.ROUTING_WRITE, requestBodySchema = refSchema("HolidayRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("HolidayDto")),
        OperationSpec("put", "/api/holidays/{id}", "Time & Holidays", "updateHoliday", "Update holiday", "Updates a holiday entry.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Holiday ID")), requestBodySchema = refSchema("HolidayRequest"), responseSchema = refSchema("HolidayDto")),
        OperationSpec("delete", "/api/holidays/{id}", "Time & Holidays", "deleteHoliday", "Delete holiday", "Deletes a holiday entry.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Holiday ID")), responseSchema = refSchema("OkResponse")),
        OperationSpec("get", "/api/time-conditions", "Time & Holidays", "listTimeConditions", "List time conditions", "Lists time conditions and manual overrides.", scope = ApiScope.ROUTING_READ, responseSchema = arraySchema(refSchema("TimeConditionDto"))),
        OperationSpec("get", "/api/time-conditions/{id}", "Time & Holidays", "getTimeCondition", "Get time condition", "Fetches a single time condition.", scope = ApiScope.ROUTING_READ, parameters = listOf(intIdParam("Time condition ID")), responseSchema = refSchema("TimeConditionDto")),
        OperationSpec("post", "/api/time-conditions", "Time & Holidays", "createTimeCondition", "Create time condition", "Creates a time condition routing switch.", scope = ApiScope.ROUTING_WRITE, requestBodySchema = refSchema("TimeConditionRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("TimeConditionDto")),
        OperationSpec("put", "/api/time-conditions/{id}", "Time & Holidays", "updateTimeCondition", "Update time condition", "Updates a time condition.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Time condition ID")), requestBodySchema = refSchema("TimeConditionRequest"), responseSchema = refSchema("TimeConditionDto")),
        OperationSpec("patch", "/api/time-conditions/{id}/override", "Time & Holidays", "overrideTimeCondition", "Set manual override", "Forces a time condition open, closed, or back to AUTO schedule evaluation.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Time condition ID")), requestBodySchema = refSchema("TimeConditionOverrideRequest"), responseSchema = refSchema("TimeConditionDto")),
        OperationSpec("delete", "/api/time-conditions/{id}", "Time & Holidays", "deleteTimeCondition", "Delete time condition", "Deletes a time condition if unreferenced.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Time condition ID")), responseSchema = refSchema("OkResponse")),

        // Queues
        OperationSpec("get", "/api/queues", "Queues", "listQueues", "List queues", "Lists all call queues and their assigned agents.", scope = ApiScope.ROUTING_READ, responseSchema = arraySchema(refSchema("QueueDto"))),
        OperationSpec("get", "/api/queues/{id}", "Queues", "getQueue", "Get queue", "Fetches a single queue by ID.", scope = ApiScope.ROUTING_READ, parameters = listOf(intIdParam("Queue ID")), responseSchema = refSchema("QueueDto")),
        OperationSpec("post", "/api/queues", "Queues", "createQueue", "Create queue", "Creates a new call queue.", scope = ApiScope.ROUTING_WRITE, requestBodySchema = refSchema("QueueRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("QueueDto")),
        OperationSpec("put", "/api/queues/{id}", "Queues", "updateQueue", "Update queue", "Updates queue parameters and members.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Queue ID")), requestBodySchema = refSchema("QueueRequest"), responseSchema = refSchema("QueueDto")),
        OperationSpec("post", "/api/queues/{id}/members/{extNumber}/pause", "Queues", "pauseQueueMember", "Pause or unpause queue agent", "Toggles pause state for an extension in a live queue via AMI.", scope = ApiScope.LIVE_CONTROL, parameters = listOf(intIdParam("Queue ID"), strPathParam("extNumber", "Extension number", "100")), requestBodySchema = refSchema("QueuePauseRequest"), responseSchema = refSchema("OkResponse")),
        OperationSpec("delete", "/api/queues/{id}", "Queues", "deleteQueue", "Delete queue", "Deletes a queue if unreferenced.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Queue ID")), responseSchema = refSchema("OkResponse")),

        // Conferences
        OperationSpec("get", "/api/conferences", "Conferences", "listConferences", "List conferences", "Lists all ConfBridge rooms.", scope = ApiScope.ROUTING_READ, responseSchema = arraySchema(refSchema("ConferenceDto"))),
        OperationSpec("get", "/api/conferences/{id}", "Conferences", "getConference", "Get conference", "Fetches a single conference room by ID.", scope = ApiScope.ROUTING_READ, parameters = listOf(intIdParam("Conference ID")), responseSchema = refSchema("ConferenceDto")),
        OperationSpec("post", "/api/conferences", "Conferences", "createConference", "Create conference", "Creates a new conference room.", scope = ApiScope.ROUTING_WRITE, requestBodySchema = refSchema("ConferenceRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("ConferenceDto")),
        OperationSpec("put", "/api/conferences/{id}", "Conferences", "updateConference", "Update conference", "Updates a conference room.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Conference ID")), requestBodySchema = refSchema("ConferenceRequest"), responseSchema = refSchema("ConferenceDto")),
        OperationSpec("post", "/api/conferences/{number}/mute", "Conferences", "muteConferenceParticipant", "Mute or unmute participant", "Mutes or unmutes an active conference participant channel via AMI.", scope = ApiScope.LIVE_CONTROL, parameters = listOf(strPathParam("number", "Conference room number", "900")), requestBodySchema = refSchema("ConferenceMuteRequest"), responseSchema = refSchema("OkResponse")),
        OperationSpec("post", "/api/conferences/{number}/kick", "Conferences", "kickConferenceParticipant", "Kick participant", "Removes an active participant channel from a conference room via AMI.", scope = ApiScope.LIVE_CONTROL, parameters = listOf(strPathParam("number", "Conference room number", "900")), requestBodySchema = refSchema("ConferenceKickRequest"), responseSchema = refSchema("OkResponse")),
        OperationSpec("delete", "/api/conferences/{id}", "Conferences", "deleteConference", "Delete conference", "Deletes a conference room if unreferenced.", scope = ApiScope.ROUTING_WRITE, parameters = listOf(intIdParam("Conference ID")), responseSchema = refSchema("OkResponse")),

        // Voicemail
        OperationSpec("get", "/api/voicemail", "Voicemail", "listVoicemail", "List voicemail messages", "Lists voicemail messages, optionally filtered by mailbox and folder.", scope = ApiScope.VOICEMAIL_READ, parameters = listOf(queryParam("mailbox", "Extension mailbox number", strSchema(example = "100")), queryParam("folder", "Folder filter", strSchema(enum = listOf("INBOX", "Old")))), responseSchema = arraySchema(refSchema("VoicemailMessageDto"))),
        OperationSpec("get", "/api/voicemail/{mailbox}/{folder}/{msgId}/audio", "Voicemail", "streamVoicemailAudio", "Download voicemail WAV", "Streams the audio recording of a voicemail message.", scope = ApiScope.VOICEMAIL_READ, parameters = listOf(strPathParam("mailbox", "Mailbox number", "100"), strPathParam("folder", "Folder name", "INBOX"), strPathParam("msgId", "Message ID", "msg0000")), responseContentType = "audio/wav", responseDescription = "WAV audio stream"),
        OperationSpec("post", "/api/voicemail/{mailbox}/{folder}/{msgId}/move", "Voicemail", "moveVoicemail", "Move voicemail message", "Moves a voicemail message between INBOX and Old.", scope = ApiScope.VOICEMAIL_WRITE, parameters = listOf(strPathParam("mailbox", "Mailbox number", "100"), strPathParam("folder", "Source folder", "INBOX"), strPathParam("msgId", "Message ID", "msg0000")), requestBodySchema = refSchema("VoicemailMoveRequest"), responseSchema = refSchema("VoicemailMessageDto")),
        OperationSpec("delete", "/api/voicemail/{mailbox}/{folder}/{msgId}", "Voicemail", "deleteVoicemail", "Delete voicemail message", "Permanently deletes a voicemail message.", scope = ApiScope.VOICEMAIL_WRITE, parameters = listOf(strPathParam("mailbox", "Mailbox number", "100"), strPathParam("folder", "Folder name", "INBOX"), strPathParam("msgId", "Message ID", "msg0000")), responseSchema = refSchema("OkResponse")),

        // Audio & MoH
        OperationSpec("get", "/api/audio", "Audio & MoH", "listAudio", "List audio files", "Lists announcements and Music-on-Hold audio files.", scope = ApiScope.AUDIO_READ, parameters = listOf(queryParam("category", "Optional filter", strSchema(enum = listOf("ANNOUNCEMENT", "MOH")))), responseSchema = arraySchema(refSchema("AudioFileDto"))),
        OperationSpec("get", "/api/audio/{id}/stream", "Audio & MoH", "streamAudio", "Stream audio file", "Streams the stored announcement or MoH file as WAV.", scope = ApiScope.AUDIO_READ, parameters = listOf(intIdParam("Audio file ID")), responseContentType = "audio/wav", responseDescription = "WAV audio stream"),
        OperationSpec("post", "/api/audio", "Audio & MoH", "uploadAudio", "Upload audio file", "Uploads and converts an audio file (wav, mp3, ogg, m4a, flac) via FFmpeg for Asterisk playback.", scope = ApiScope.AUDIO_WRITE, requestBodyContentType = "multipart/form-data", requestBodySchema = objSchema(mapOf("file" to strSchema(format = "binary", description = "Audio file"), "name" to strSchema(example = "Welcome Greeting"), "category" to strSchema(enum = listOf("ANNOUNCEMENT", "MOH"), default = "ANNOUNCEMENT"), "mohClass" to strSchema(default = "default")), required = listOf("file")), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("AudioFileDto")),
        OperationSpec("delete", "/api/audio/{id}", "Audio & MoH", "deleteAudio", "Delete audio file", "Deletes an audio file if not referenced by IVRs, ring groups, or call flows.", scope = ApiScope.AUDIO_WRITE, parameters = listOf(intIdParam("Audio file ID")), responseSchema = refSchema("OkResponse")),
        OperationSpec("get", "/api/moh-classes", "Audio & MoH", "listMohClasses", "List Music-on-Hold classes", "Lists all configured Music-on-Hold classes.", scope = ApiScope.AUDIO_READ, responseSchema = arraySchema(refSchema("MohClassDto"))),
        OperationSpec("post", "/api/moh-classes", "Audio & MoH", "createMohClass", "Create MoH class", "Creates a new Music-on-Hold class.", scope = ApiScope.AUDIO_WRITE, requestBodySchema = refSchema("MohClassRequest"), responseStatus = "201", responseDescription = "Created", responseSchema = refSchema("MohClassDto")),
        OperationSpec("delete", "/api/moh-classes/{id}", "Audio & MoH", "deleteMohClass", "Delete MoH class", "Deletes a Music-on-Hold class if unused.", scope = ApiScope.AUDIO_WRITE, parameters = listOf(intIdParam("MoH class ID")), responseSchema = refSchema("OkResponse")),

        // Call Logs (CDR)
        OperationSpec("get", "/api/cdrs", "Call Logs (CDR)", "listCdrs", "Query call detail records", "Returns paginated, filtered call history.", scope = ApiScope.CDRS_READ, parameters = listOf(queryParam("search", "Search source, destination, or trunk", strSchema()), queryParam("direction", "Direction filter", strSchema(enum = listOf("INBOUND", "OUTBOUND", "INTERNAL"))), queryParam("disposition", "Disposition filter", strSchema(enum = listOf("ANSWERED", "NO ANSWER", "BUSY", "FAILED"))), queryParam("from", "Start ISO date/timestamp", strSchema(format = "date-time")), queryParam("to", "End ISO date/timestamp", strSchema(format = "date-time")), queryParam("page", "Page number (1-based)", intSchema(minimum = 1, default = 1)), queryParam("pageSize", "Items per page", intSchema(minimum = 1, maximum = 200, default = 50))), responseSchema = refSchema("PagedCdrResponse")),
        OperationSpec("get", "/api/cdrs/export", "Call Logs (CDR)", "exportCdrsCsv", "Export CDRs as CSV", "Streams filtered call logs as a formula-sanitized CSV file.", scope = ApiScope.CDRS_READ, parameters = listOf(queryParam("search", "Search term", strSchema()), queryParam("direction", "Direction filter", strSchema(enum = listOf("INBOUND", "OUTBOUND", "INTERNAL"))), queryParam("disposition", "Disposition filter", strSchema()), queryParam("from", "Start timestamp", strSchema()), queryParam("to", "End timestamp", strSchema())), responseContentType = "text/csv", responseDescription = "CSV file"),

        // Configuration & System
        OperationSpec("get", "/api/config/status", "Configuration & System", "getConfigStatus", "Get config apply status", "Indicates whether unapplied changes are waiting for Asterisk reload.", scope = ApiScope.CONFIG_READ, responseSchema = refSchema("ConfigStatusDto")),
        OperationSpec("get", "/api/config/preview", "Configuration & System", "previewConfig", "Preview generated Asterisk config", "Returns generated Asterisk config files with secrets redacted.", scope = ApiScope.CONFIG_READ, responseSchema = refSchema("ConfigPreviewDto")),
        OperationSpec("get", "/api/config/export", "Configuration & System", "exportConfigArchive", "Export Asterisk config archive", "Downloads generated Asterisk configuration as tar.gz.", scope = ApiScope.CONFIG_READ, responseContentType = "application/gzip", responseDescription = "tar.gz archive"),
        OperationSpec("post", "/api/config/apply", "Configuration & System", "applyConfig", "Apply config to Asterisk", "Atomically writes Asterisk config files and reloads affected modules via AMI.", scope = ApiScope.CONFIG_APPLY, responseSchema = refSchema("ConfigApplyResultDto")),
        OperationSpec("get", "/api/settings", "Configuration & System", "getSettings", "Get system settings", "Reads network, NAT, SIP transport, RTP, and timezone settings.", scope = ApiScope.SYSTEM_READ, responseSchema = refSchema("SystemSettingsDto")),
        OperationSpec("get", "/api/settings/detect-ip", "Configuration & System", "detectExternalIp", "Detect public IP", "Looks up the server's public IPv4 address for NAT traversal.", scope = ApiScope.SYSTEM_READ, responseSchema = refSchema("DetectedNetworkDto")),
        OperationSpec("put", "/api/settings", "Configuration & System", "updateSettings", "Update system settings", "Updates network, SIP transport/port, RTP, and timezone settings.", scope = ApiScope.SYSTEM_WRITE, requestBodySchema = refSchema("SystemSettingsDto"), responseSchema = refSchema("SystemSettingsDto")),
        OperationSpec("get", "/api/acme/providers", "Configuration & System", "listAcmeProviders", "List ACME DNS providers", "Returns supported DNS-01 providers and required credential fields.", scope = ApiScope.SYSTEM_READ, responseSchema = arraySchema(freeObjSchema("ACME DNS provider"))),
        OperationSpec("get", "/api/acme/status", "Configuration & System", "getAcmeStatus", "Get TLS & ACME status", "Returns certificate info, ACME config (credentials redacted), and worker status.", scope = ApiScope.SYSTEM_READ, responseSchema = freeObjSchema("ACME overview")),
        OperationSpec("put", "/api/acme/config", "Configuration & System", "updateAcmeConfig", "Update ACME configuration", "Updates domain, DNS provider, and encrypted DNS API credentials.", scope = ApiScope.SYSTEM_WRITE, requestBodySchema = freeObjSchema("UpdateAcmeConfigRequest"), responseSchema = freeObjSchema("AcmeConfigDto")),
        OperationSpec("post", "/api/acme/trigger", "Configuration & System", "triggerAcme", "Trigger ACME certificate action", "Queues an issue, renew, or force_renew request for the ACME worker.", scope = ApiScope.SYSTEM_WRITE, requestBodySchema = refSchema("AcmeTriggerRequest"), responseStatus = "202", responseDescription = "Accepted", responseSchema = freeObjSchema("AcmeOverviewDto")),
        OperationSpec("post", "/api/acme/reload", "Configuration & System", "reloadAcmeTls", "Reload Asterisk TLS", "Instructs Asterisk to reload TLS transport certificates via AMI.", scope = ApiScope.SYSTEM_WRITE, responseSchema = refSchema("OkResponse")),
        OperationSpec("get", "/api/system/diagnostics", "Configuration & System", "getDiagnostics", "Get Asterisk diagnostics", "Returns AMI status, Asterisk version, uptime, and PJSIP summaries.", scope = ApiScope.SYSTEM_READ, responseSchema = refSchema("DiagnosticsDto")),
        OperationSpec("post", "/api/system/backup", "Configuration & System", "createBackup", "Create full backup", "Creates a hot SQLite + sounds/MoH backup archive (tar.gz).", scope = ApiScope.SYSTEM_WRITE, responseContentType = "application/gzip", responseDescription = "Backup tar.gz archive"),
        OperationSpec("post", "/api/system/restore", "Configuration & System", "restoreBackup", "Restore full backup", "Validates and restores a SimplePBX backup archive.", scope = ApiScope.SYSTEM_WRITE, requestBodyContentType = "multipart/form-data", requestBodySchema = objSchema(mapOf("file" to strSchema(format = "binary", description = "simplepbx-backup.tar.gz")), required = listOf("file")), responseSchema = refSchema("OkResponse")),
    )

    fun generate(serverUrl: String): JsonObject {
        val pathsMap = linkedMapOf<String, MutableMap<String, JsonObject>>()
        for (op in operations()) {
            val methodMap = pathsMap.getOrPut(op.path) { linkedMapOf() }
            methodMap[op.method] = buildOperationObject(op)
        }

        val pathsObj = buildJsonObject {
            for ((path, methods) in pathsMap) {
                put(path, JsonObject(methods))
            }
        }

        return buildJsonObject {
            put("openapi", "3.1.0")
            put(
                "info",
                buildJsonObject {
                    put("title", "SimplePBX REST API")
                    put("version", "1.0.0")
                    put(
                        "description",
                        "REST API for automating and monitoring SimplePBX (Asterisk 22 LTS). Authenticate with a scoped Bearer token created in the Dashboard under API Tokens. Mutating requests using Bearer auth do not require the CSRF header.",
                    )
                },
            )
            put(
                "servers",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("url", serverUrl.trimEnd('/'))
                            put("description", "Current SimplePBX instance")
                        },
                    )
                },
            )
            put(
                "tags",
                buildJsonArray {
                    tags.forEach { (name, desc) ->
                        add(
                            buildJsonObject {
                                put("name", name)
                                put("description", desc)
                            },
                        )
                    }
                },
            )
            put("paths", pathsObj)
            put(
                "components",
                buildJsonObject {
                    put("securitySchemes", OpenApiSchemas.securitySchemes())
                    put("schemas", OpenApiSchemas.all())
                },
            )
        }
    }

    private fun buildOperationObject(op: OperationSpec): JsonObject = buildJsonObject {
        put("operationId", op.operationId)
        put("tags", JsonArray(listOf(JsonPrimitive(op.tag))))
        put("summary", op.summary)
        put("description", op.description)

        if (op.publicEndpoint) {
            put("security", buildJsonArray {})
        } else {
            put(
                "security",
                buildJsonArray {
                    add(buildJsonObject { put("bearerAuth", buildJsonArray {}) })
                    add(buildJsonObject { put("sessionCookie", buildJsonArray {}) })
                },
            )
        }

        op.scope?.let {
            put("x-required-scope", it.id)
        }

        if (op.parameters.isNotEmpty()) {
            put(
                "parameters",
                buildJsonArray {
                    op.parameters.forEach { p ->
                        add(
                            buildJsonObject {
                                put("name", p.name)
                                put("in", p.location)
                                put("required", p.required)
                                put("description", p.description)
                                put("schema", p.schema)
                            },
                        )
                    }
                },
            )
        }

        op.requestBodySchema?.let { schema ->
            put(
                "requestBody",
                buildJsonObject {
                    put("required", true)
                    put(
                        "content",
                        buildJsonObject {
                            put(
                                op.requestBodyContentType,
                                buildJsonObject {
                                    put("schema", schema)
                                },
                            )
                        },
                    )
                },
            )
        }

        put(
            "responses",
            buildJsonObject {
                put(
                    op.responseStatus,
                    buildJsonObject {
                        put("description", op.responseDescription)
                        if (op.responseSchema != null) {
                            put(
                                "content",
                                buildJsonObject {
                                    put(
                                        op.responseContentType,
                                        buildJsonObject {
                                            put("schema", op.responseSchema)
                                        },
                                    )
                                },
                            )
                        } else {
                            put(
                                "content",
                                buildJsonObject {
                                    put(
                                        op.responseContentType,
                                        buildJsonObject {
                                            put("schema", strSchema(format = "binary"))
                                        },
                                    )
                                },
                            )
                        }
                    },
                )
                if (!op.publicEndpoint) {
                    put("401", errorResponse("Missing, invalid, or expired authentication credentials."))
                    if (op.scope != null) {
                        put("403", errorResponse("API token is missing required scope '${op.scope.id}'."))
                    }
                }
                put("400", errorResponse("Validation error or malformed request payload."))
            },
        )
    }

    private fun errorResponse(description: String): JsonObject = buildJsonObject {
        put("description", description)
        put(
            "content",
            buildJsonObject {
                put(
                    "application/json",
                    buildJsonObject {
                        put("schema", refSchema("ApiErrorResponse"))
                    },
                )
            },
        )
    }
}
