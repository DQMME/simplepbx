package dev.simplepbx.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun strSchema(
    description: String? = null,
    format: String? = null,
    enum: List<String>? = null,
    example: String? = null,
    default: String? = null,
    nullable: Boolean = false,
): JsonObject = buildJsonObject {
    put("type", if (nullable) buildJsonArray { add(JsonPrimitive("string")); add(JsonPrimitive("null")) } else JsonPrimitive("string"))
    description?.let { put("description", it) }
    format?.let { put("format", it) }
    enum?.let { put("enum", buildJsonArray { it.forEach { e -> add(JsonPrimitive(e)) } }) }
    example?.let { put("example", it) }
    default?.let { put("default", it) }
}

internal fun intSchema(
    description: String? = null,
    minimum: Int? = null,
    maximum: Int? = null,
    default: Int? = null,
    example: Int? = null,
    nullable: Boolean = false,
): JsonObject = buildJsonObject {
    put("type", if (nullable) buildJsonArray { add(JsonPrimitive("integer")); add(JsonPrimitive("null")) } else JsonPrimitive("integer"))
    description?.let { put("description", it) }
    minimum?.let { put("minimum", it) }
    maximum?.let { put("maximum", it) }
    default?.let { put("default", it) }
    example?.let { put("example", it) }
}

internal fun longSchema(
    description: String? = null,
    nullable: Boolean = false,
): JsonObject = buildJsonObject {
    put("type", if (nullable) buildJsonArray { add(JsonPrimitive("integer")); add(JsonPrimitive("null")) } else JsonPrimitive("integer"))
    put("format", "int64")
    description?.let { put("description", it) }
}

internal fun boolSchema(
    description: String? = null,
    default: Boolean? = null,
    example: Boolean? = null,
): JsonObject = buildJsonObject {
    put("type", "boolean")
    description?.let { put("description", it) }
    default?.let { put("default", it) }
    example?.let { put("example", it) }
}

internal fun arraySchema(
    items: JsonObject,
    description: String? = null,
): JsonObject = buildJsonObject {
    put("type", "array")
    put("items", items)
    description?.let { put("description", it) }
}

internal fun refSchema(name: String): JsonObject = buildJsonObject {
    put("\$ref", "#/components/schemas/$name")
}

internal fun objSchema(
    properties: Map<String, JsonElement>,
    required: List<String> = emptyList(),
    description: String? = null,
): JsonObject = buildJsonObject {
    put("type", "object")
    description?.let { put("description", it) }
    put("properties", JsonObject(properties))
    if (required.isNotEmpty()) {
        put("required", JsonArray(required.map { JsonPrimitive(it) }))
    }
}

internal fun freeObjSchema(description: String? = null): JsonObject = buildJsonObject {
    put("type", "object")
    description?.let { put("description", it) }
    put("additionalProperties", true)
}

internal object OpenApiSchemas {
    fun securitySchemes(): JsonObject = buildJsonObject {
        put(
            "bearerAuth",
            buildJsonObject {
                put("type", "http")
                put("scheme", "bearer")
                put("bearerFormat", "SimplePBX API Token (spbx_...)")
                put("description", "Scoped API token created in the SimplePBX Dashboard under API Tokens.")
            },
        )
        put(
            "sessionCookie",
            buildJsonObject {
                put("type", "apiKey")
                put("in", "cookie")
                put("name", "simplepbx_session")
                put("description", "Browser session cookie. Mutating requests using cookie auth require header X-SimplePBX-CSRF: 1.")
            },
        )
    }

    fun all(): JsonObject = buildJsonObject {
        put("OkResponse", objSchema(mapOf("ok" to boolSchema(example = true)), required = listOf("ok")))
        put(
            "ApiErrorResponse",
            objSchema(
                properties = mapOf(
                    "error" to objSchema(
                        properties = mapOf(
                            "code" to strSchema(example = "INSUFFICIENT_SCOPE"),
                            "message" to strSchema(example = "API token is missing required scope 'extensions:write'"),
                            "details" to freeObjSchema("Optional structured error context"),
                        ),
                        required = listOf("code", "message"),
                    ),
                ),
                required = listOf("error"),
            ),
        )
        put(
            "HealthResponse",
            objSchema(
                properties = mapOf(
                    "status" to strSchema(example = "ok"),
                    "amiConnected" to boolSchema(example = true),
                    "setupRequired" to boolSchema(example = false),
                ),
                required = listOf("status", "amiConnected", "setupRequired"),
            ),
        )
        put(
            "WhoamiResponse",
            objSchema(
                properties = mapOf(
                    "authType" to strSchema(enum = listOf("session", "api_token"), example = "api_token"),
                    "username" to strSchema(example = "admin"),
                    "userId" to intSchema(example = 1),
                    "tokenId" to intSchema(nullable = true, example = 3),
                    "tokenName" to strSchema(nullable = true, example = "Home Assistant"),
                    "tokenPrefix" to strSchema(nullable = true, example = "spbx_aBcDeFgH"),
                    "scopes" to arraySchema(strSchema(example = "extensions:read")),
                    "expiresAt" to strSchema(format = "date-time", nullable = true),
                ),
                required = listOf("authType", "username", "userId", "scopes"),
            ),
        )
        put(
            "Destination",
            objSchema(
                description = "Routing target for calls, failovers, IVR options, or time conditions.",
                properties = mapOf(
                    "type" to strSchema(
                        enum = listOf("HANGUP", "EXTENSION", "VOICEMAIL", "RING_GROUP", "IVR", "TIME_CONDITION", "QUEUE", "CONFERENCE", "ANNOUNCEMENT", "EXTERNAL"),
                        example = "EXTENSION",
                    ),
                    "id" to intSchema(nullable = true, description = "Numeric target entity ID"),
                    "value" to strSchema(nullable = true, description = "External number or mailbox string"),
                ),
                required = listOf("type"),
            ),
        )
        put(
            "DashboardDto",
            objSchema(
                properties = mapOf(
                    "amiConnected" to boolSchema(),
                    "configDirty" to boolSchema(),
                    "lastAppliedAt" to strSchema(format = "date-time", nullable = true),
                    "extensionCount" to intSchema(),
                    "onlineExtensions" to intSchema(),
                    "trunkCount" to intSchema(),
                    "registeredTrunks" to intSchema(),
                    "activeCallCount" to intSchema(),
                    "unreadVoicemails" to intSchema(),
                    "callsToday" to longSchema(),
                    "answeredToday" to longSchema(),
                    "missedToday" to longSchema(),
                    "recentCalls" to arraySchema(refSchema("CdrRecordDto")),
                ),
                required = listOf("amiConnected", "configDirty", "extensionCount", "onlineExtensions", "trunkCount", "registeredTrunks", "activeCallCount"),
            ),
        )
        put(
            "ExtensionDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(example = 1),
                    "number" to strSchema(example = "100"),
                    "name" to strSchema(example = "Reception"),
                    "callerIdName" to strSchema(example = "Reception"),
                    "callerIdNumber" to strSchema(example = "100"),
                    "hasPassword" to boolSchema(example = true),
                    "endpointType" to strSchema(enum = listOf("SIP", "WEBRTC", "BOTH"), example = "BOTH"),
                    "codecs" to strSchema(example = "opus,g722,alaw,ulaw"),
                    "mediaEncryption" to strSchema(enum = listOf("none", "sdes", "dtls"), example = "sdes"),
                    "maxContacts" to intSchema(minimum = 1, maximum = 10, default = 5),
                    "mobilePushMode" to boolSchema(
                        default = false,
                        description = "Optimize SIP AOR for mobile push-proxy clients (disables OPTIONS qualify polling and extends registration TTL)",
                    ),
                    "ringTimeout" to intSchema(minimum = 5, maximum = 180, default = 30),
                    "voicemailEnabled" to boolSchema(default = true),
                    "hasVoicemailPin" to boolSchema(default = false),
                    "voicemailEmail" to strSchema(format = "email"),
                    "voicemailAttach" to boolSchema(default = false),
                    "dndEnabled" to boolSchema(default = false),
                    "cfUnconditional" to refSchema("Destination"),
                    "cfBusy" to refSchema("Destination"),
                    "cfNoAnswer" to refSchema("Destination"),
                    "pickupGroup" to strSchema(default = "1"),
                    "callGroup" to strSchema(default = "1"),
                    "enabled" to boolSchema(default = true),
                    "notes" to strSchema(),
                    "onlineStatus" to strSchema(example = "ONLINE"),
                    "sipOnline" to boolSchema(),
                    "webrtcOnline" to boolSchema(),
                ),
                required = listOf("id", "number", "name", "endpointType", "enabled"),
            ),
        )
        put(
            "ExtensionRequest",
            objSchema(
                properties = mapOf(
                    "number" to strSchema(description = "Internal extension number (2–10 digits)", example = "105"),
                    "name" to strSchema(example = "Alice Smith"),
                    "callerIdName" to strSchema(example = "Alice"),
                    "callerIdNumber" to strSchema(example = "105"),
                    "password" to strSchema(description = "Leave blank on create to auto-generate, or blank on update to keep existing"),
                    "endpointType" to strSchema(enum = listOf("SIP", "WEBRTC", "BOTH"), default = "BOTH"),
                    "codecs" to strSchema(default = "opus,g722,alaw,ulaw"),
                    "mediaEncryption" to strSchema(enum = listOf("none", "sdes", "dtls"), default = "none"),
                    "maxContacts" to intSchema(minimum = 1, maximum = 10, default = 5),
                    "mobilePushMode" to boolSchema(
                        default = false,
                        description = "Optimize SIP AOR for mobile push-proxy clients (disables OPTIONS qualify polling and extends registration TTL)",
                    ),
                    "ringTimeout" to intSchema(default = 30),
                    "voicemailEnabled" to boolSchema(default = true),
                    "voicemailPin" to strSchema(),
                    "voicemailEmail" to strSchema(format = "email"),
                    "voicemailAttach" to boolSchema(default = false),
                    "dndEnabled" to boolSchema(default = false),
                    "cfUnconditional" to refSchema("Destination"),
                    "cfBusy" to refSchema("Destination"),
                    "cfNoAnswer" to refSchema("Destination"),
                    "pickupGroup" to strSchema(default = "1"),
                    "callGroup" to strSchema(default = "1"),
                    "enabled" to boolSchema(default = true),
                    "notes" to strSchema(),
                ),
                required = listOf("number", "name"),
            ),
        )
        put(
            "ExtensionCredentialsDto",
            objSchema(
                description = "Sensitive plaintext credentials for SIP/WebRTC device provisioning.",
                properties = mapOf(
                    "extension" to strSchema(example = "100"),
                    "authUsername" to strSchema(example = "100"),
                    "webrtcAuthUsername" to strSchema(nullable = true, example = "100-webrtc"),
                    "password" to strSchema(),
                    "voicemailPin" to strSchema(),
                    "domain" to strSchema(example = "pbx.example.com"),
                    "sipUdpPort" to intSchema(example = 5060),
                    "sipTcpPort" to intSchema(example = 5060),
                    "sipTlsPort" to intSchema(example = 5061),
                    "sipUdpEnabled" to boolSchema(),
                    "sipTcpEnabled" to boolSchema(),
                    "sipTlsEnabled" to boolSchema(),
                    "wsPath" to strSchema(example = "/ws/sip"),
                    "stunServer" to strSchema(example = "stun.l.google.com:19302"),
                    "displayName" to strSchema(),
                ),
                required = listOf("extension", "authUsername", "password", "domain"),
            ),
        )
        put(
            "WebRtcConfigDto",
            objSchema(
                properties = mapOf(
                    "extension" to strSchema(example = "100"),
                    "authUsername" to strSchema(example = "100-webrtc"),
                    "password" to strSchema(),
                    "wsPath" to strSchema(example = "/ws/sip"),
                    "domain" to strSchema(example = "pbx.example.com"),
                    "stunServer" to strSchema(),
                    "displayName" to strSchema(),
                ),
                required = listOf("extension", "authUsername", "password", "wsPath", "domain"),
            ),
        )
        put(
            "SipTrunkDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(example = 1),
                    "name" to strSchema(example = "sipgate"),
                    "providerPreset" to strSchema(example = "sipgate"),
                    "authMode" to strSchema(enum = listOf("REGISTRATION", "IP_AUTH"), example = "REGISTRATION"),
                    "host" to strSchema(example = "sipgate.de"),
                    "port" to intSchema(example = 5061),
                    "transport" to strSchema(enum = listOf("udp", "tcp", "tls"), example = "tls"),
                    "username" to strSchema(),
                    "authUsername" to strSchema(),
                    "hasPassword" to boolSchema(),
                    "fromUser" to strSchema(),
                    "fromDomain" to strSchema(),
                    "contactUser" to strSchema(),
                    "outboundProxy" to strSchema(),
                    "matchHosts" to strSchema(),
                    "codecs" to strSchema(example = "g722,alaw,ulaw"),
                    "dtmfMode" to strSchema(example = "rfc4733"),
                    "mediaEncryption" to strSchema(enum = listOf("none", "sdes", "dtls")),
                    "sendPai" to boolSchema(),
                    "trustIdInbound" to boolSchema(),
                    "qualifyFrequency" to intSchema(default = 60),
                    "enabled" to boolSchema(),
                    "notes" to strSchema(),
                    "registrationStatus" to strSchema(example = "REGISTERED"),
                ),
                required = listOf("id", "name", "host", "port", "transport", "enabled"),
            ),
        )
        put(
            "SipTrunkRequest",
            objSchema(
                properties = mapOf(
                    "name" to strSchema(example = "sipgate"),
                    "providerPreset" to strSchema(default = "generic"),
                    "authMode" to strSchema(enum = listOf("REGISTRATION", "IP_AUTH"), default = "REGISTRATION"),
                    "host" to strSchema(example = "sipgate.de"),
                    "port" to intSchema(default = 5060),
                    "transport" to strSchema(enum = listOf("udp", "tcp", "tls"), default = "udp"),
                    "username" to strSchema(),
                    "authUsername" to strSchema(),
                    "password" to strSchema(nullable = true),
                    "fromUser" to strSchema(),
                    "fromDomain" to strSchema(),
                    "contactUser" to strSchema(),
                    "outboundProxy" to strSchema(),
                    "matchHosts" to strSchema(),
                    "codecs" to strSchema(default = "g722,alaw,ulaw"),
                    "dtmfMode" to strSchema(default = "rfc4733"),
                    "mediaEncryption" to strSchema(enum = listOf("none", "sdes", "dtls"), default = "none"),
                    "sendPai" to boolSchema(default = true),
                    "trustIdInbound" to boolSchema(default = true),
                    "qualifyFrequency" to intSchema(default = 60),
                    "enabled" to boolSchema(default = true),
                    "notes" to strSchema(),
                ),
                required = listOf("name", "host"),
            ),
        )
        put(
            "TrunkTestRequest",
            objSchema(
                properties = mapOf(
                    "existingTrunkId" to intSchema(nullable = true),
                    "authMode" to strSchema(enum = listOf("REGISTRATION", "IP_AUTH"), default = "REGISTRATION"),
                    "host" to strSchema(example = "sipgate.de"),
                    "port" to intSchema(default = 5061),
                    "transport" to strSchema(enum = listOf("udp", "tcp", "tls"), default = "tls"),
                    "username" to strSchema(),
                    "authUsername" to strSchema(),
                    "password" to strSchema(nullable = true),
                    "fromDomain" to strSchema(),
                    "outboundProxy" to strSchema(),
                    "mediaEncryption" to strSchema(default = "none"),
                ),
                required = listOf("host"),
            ),
        )
        put(
            "TrunkTestResponse",
            objSchema(
                properties = mapOf(
                    "ok" to boolSchema(),
                    "summary" to strSchema(),
                    "sipStatusCode" to intSchema(nullable = true),
                    "sipStatusReason" to strSchema(nullable = true),
                    "totalDurationMs" to longSchema(),
                    "steps" to arraySchema(
                        objSchema(
                            mapOf(
                                "step" to strSchema(),
                                "status" to strSchema(),
                                "message" to strSchema(),
                                "detail" to strSchema(),
                                "durationMs" to longSchema(),
                            ),
                        ),
                    ),
                ),
                required = listOf("ok", "summary", "steps"),
            ),
        )
        put(
            "InboundRouteRequest",
            objSchema(
                properties = mapOf(
                    "name" to strSchema(example = "Main Hotline"),
                    "trunkId" to intSchema(nullable = true),
                    "didPattern" to strSchema(example = "49613212345"),
                    "cidFilter" to strSchema(),
                    "cidPrefix" to strSchema(),
                    "priority" to intSchema(default = 10),
                    "destination" to refSchema("Destination"),
                    "enabled" to boolSchema(default = true),
                    "flow" to freeObjSchema("Optional visual CallFlowDefinition JSON object (version 1)"),
                ),
                required = listOf("name"),
            ),
        )
        put(
            "InboundRouteDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "name" to strSchema(),
                    "trunkId" to intSchema(nullable = true),
                    "didPattern" to strSchema(),
                    "cidFilter" to strSchema(),
                    "cidPrefix" to strSchema(),
                    "priority" to intSchema(),
                    "destination" to refSchema("Destination"),
                    "enabled" to boolSchema(),
                    "flow" to freeObjSchema("Optional visual CallFlowDefinition graph"),
                ),
                required = listOf("id", "name", "priority", "destination", "enabled"),
            ),
        )
        put(
            "OutboundRouteRequest",
            objSchema(
                properties = mapOf(
                    "name" to strSchema(example = "German National"),
                    "dialPattern" to strSchema(example = "_0."),
                    "stripDigits" to intSchema(default = 1),
                    "prependDigits" to strSchema(example = "49"),
                    "callerIdOverride" to strSchema(example = "49613212345"),
                    "trunkIds" to arraySchema(intSchema()),
                    "priority" to intSchema(default = 10),
                    "enabled" to boolSchema(default = true),
                ),
                required = listOf("name", "dialPattern", "trunkIds"),
            ),
        )
        put(
            "OutboundRouteDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "name" to strSchema(),
                    "dialPattern" to strSchema(),
                    "stripDigits" to intSchema(),
                    "prependDigits" to strSchema(),
                    "callerIdOverride" to strSchema(),
                    "trunkIds" to arraySchema(intSchema()),
                    "priority" to intSchema(),
                    "enabled" to boolSchema(),
                ),
                required = listOf("id", "name", "dialPattern", "trunkIds", "priority", "enabled"),
            ),
        )
        put(
            "RingGroupRequest",
            objSchema(
                properties = mapOf(
                    "number" to strSchema(example = "600"),
                    "name" to strSchema(example = "Sales Team"),
                    "strategy" to strSchema(enum = listOf("RING_ALL", "HUNT"), default = "RING_ALL"),
                    "memberExtensionIds" to arraySchema(intSchema()),
                    "ringTimeout" to intSchema(default = 30),
                    "cidPrefix" to strSchema(),
                    "mohClass" to strSchema(default = "default"),
                    "ringMusicMode" to strSchema(enum = listOf("RINGBACK", "MOH"), default = "RINGBACK"),
                    "connectingAudioId" to intSchema(nullable = true),
                    "unavailableAudioId" to intSchema(nullable = true),
                    "voicemailSkipGreeting" to boolSchema(default = true),
                    "failoverDest" to refSchema("Destination"),
                    "enabled" to boolSchema(default = true),
                ),
                required = listOf("number", "name", "memberExtensionIds"),
            ),
        )
        put(
            "RingGroupDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "number" to strSchema(),
                    "name" to strSchema(),
                    "strategy" to strSchema(),
                    "memberExtensionIds" to arraySchema(intSchema()),
                    "ringTimeout" to intSchema(),
                    "cidPrefix" to strSchema(),
                    "mohClass" to strSchema(),
                    "ringMusicMode" to strSchema(),
                    "connectingAudioId" to intSchema(nullable = true),
                    "unavailableAudioId" to intSchema(nullable = true),
                    "voicemailSkipGreeting" to boolSchema(),
                    "failoverDest" to refSchema("Destination"),
                    "enabled" to boolSchema(),
                ),
                required = listOf("id", "number", "name", "memberExtensionIds", "enabled"),
            ),
        )
        put(
            "IvrOptionDto",
            objSchema(
                properties = mapOf(
                    "digit" to strSchema(example = "1"),
                    "destination" to refSchema("Destination"),
                ),
                required = listOf("digit", "destination"),
            ),
        )
        put(
            "IvrMenuRequest",
            objSchema(
                properties = mapOf(
                    "number" to strSchema(nullable = true, example = "700"),
                    "name" to strSchema(example = "Main Menu"),
                    "greetingAudioId" to intSchema(nullable = true),
                    "invalidAudioId" to intSchema(nullable = true),
                    "timeoutAudioId" to intSchema(nullable = true),
                    "timeoutSeconds" to intSchema(default = 10),
                    "maxRetries" to intSchema(default = 3),
                    "directDialExtensions" to boolSchema(default = false),
                    "invalidDest" to refSchema("Destination"),
                    "timeoutDest" to refSchema("Destination"),
                    "options" to arraySchema(refSchema("IvrOptionDto")),
                    "enabled" to boolSchema(default = true),
                ),
                required = listOf("name"),
            ),
        )
        put(
            "IvrMenuDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "number" to strSchema(nullable = true),
                    "name" to strSchema(),
                    "greetingAudioId" to intSchema(nullable = true),
                    "invalidAudioId" to intSchema(nullable = true),
                    "timeoutAudioId" to intSchema(nullable = true),
                    "timeoutSeconds" to intSchema(),
                    "maxRetries" to intSchema(),
                    "directDialExtensions" to boolSchema(),
                    "invalidDest" to refSchema("Destination"),
                    "timeoutDest" to refSchema("Destination"),
                    "options" to arraySchema(refSchema("IvrOptionDto")),
                    "enabled" to boolSchema(),
                ),
                required = listOf("id", "name", "options", "enabled"),
            ),
        )
        put(
            "TimeRuleDto",
            objSchema(
                properties = mapOf(
                    "startTime" to strSchema(example = "09:00"),
                    "endTime" to strSchema(example = "17:00"),
                    "daysOfWeek" to strSchema(example = "mon-fri"),
                ),
                required = listOf("startTime", "endTime", "daysOfWeek"),
            ),
        )
        put(
            "TimeGroupRequest",
            objSchema(
                properties = mapOf(
                    "name" to strSchema(example = "Business Hours"),
                    "rules" to arraySchema(refSchema("TimeRuleDto")),
                ),
                required = listOf("name", "rules"),
            ),
        )
        put(
            "TimeGroupDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "name" to strSchema(),
                    "rules" to arraySchema(refSchema("TimeRuleDto")),
                ),
                required = listOf("id", "name", "rules"),
            ),
        )
        put(
            "HolidayRequest",
            objSchema(
                properties = mapOf(
                    "name" to strSchema(example = "New Year"),
                    "date" to strSchema(format = "date", example = "2027-01-01"),
                    "recurring" to boolSchema(default = false),
                ),
                required = listOf("name", "date"),
            ),
        )
        put(
            "HolidayDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "name" to strSchema(),
                    "date" to strSchema(format = "date"),
                    "recurring" to boolSchema(),
                ),
                required = listOf("id", "name", "date", "recurring"),
            ),
        )
        put(
            "TimeConditionRequest",
            objSchema(
                properties = mapOf(
                    "name" to strSchema(example = "Office Open"),
                    "timeGroupId" to intSchema(nullable = true),
                    "useHolidays" to boolSchema(default = true),
                    "manualOverride" to strSchema(enum = listOf("AUTO", "FORCE_OPEN", "FORCE_CLOSED"), default = "AUTO"),
                    "matchDest" to refSchema("Destination"),
                    "noMatchDest" to refSchema("Destination"),
                ),
                required = listOf("name", "matchDest", "noMatchDest"),
            ),
        )
        put(
            "TimeConditionDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "name" to strSchema(),
                    "timeGroupId" to intSchema(nullable = true),
                    "useHolidays" to boolSchema(),
                    "manualOverride" to strSchema(enum = listOf("AUTO", "FORCE_OPEN", "FORCE_CLOSED")),
                    "matchDest" to refSchema("Destination"),
                    "noMatchDest" to refSchema("Destination"),
                ),
                required = listOf("id", "name", "manualOverride", "matchDest", "noMatchDest"),
            ),
        )
        put(
            "TimeConditionOverrideRequest",
            objSchema(
                properties = mapOf(
                    "manualOverride" to strSchema(enum = listOf("AUTO", "FORCE_OPEN", "FORCE_CLOSED"), example = "FORCE_CLOSED"),
                ),
                required = listOf("manualOverride"),
            ),
        )
        put(
            "QueueMemberDto",
            objSchema(
                properties = mapOf(
                    "extensionId" to intSchema(example = 1),
                    "extensionNumber" to strSchema(nullable = true),
                    "extensionName" to strSchema(nullable = true),
                    "penalty" to intSchema(default = 0),
                    "paused" to boolSchema(default = false),
                ),
                required = listOf("extensionId"),
            ),
        )
        put(
            "QueueRequest",
            objSchema(
                properties = mapOf(
                    "number" to strSchema(example = "800"),
                    "name" to strSchema(example = "Support Queue"),
                    "strategy" to strSchema(default = "ringall"),
                    "mohClass" to strSchema(default = "default"),
                    "memberTimeout" to intSchema(default = 20),
                    "wrapupTime" to intSchema(default = 5),
                    "maxWaitSeconds" to intSchema(default = 300),
                    "announceFrequency" to intSchema(default = 60),
                    "announcePosition" to boolSchema(default = false),
                    "joinEmpty" to boolSchema(default = true),
                    "leaveWhenEmpty" to boolSchema(default = false),
                    "failoverDest" to refSchema("Destination"),
                    "members" to arraySchema(refSchema("QueueMemberDto")),
                    "enabled" to boolSchema(default = true),
                ),
                required = listOf("number", "name"),
            ),
        )
        put(
            "QueueDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "number" to strSchema(),
                    "name" to strSchema(),
                    "strategy" to strSchema(),
                    "mohClass" to strSchema(),
                    "memberTimeout" to intSchema(),
                    "wrapupTime" to intSchema(),
                    "maxWaitSeconds" to intSchema(),
                    "announceFrequency" to intSchema(),
                    "announcePosition" to boolSchema(),
                    "joinEmpty" to boolSchema(),
                    "leaveWhenEmpty" to boolSchema(),
                    "failoverDest" to refSchema("Destination"),
                    "members" to arraySchema(refSchema("QueueMemberDto")),
                    "enabled" to boolSchema(),
                ),
                required = listOf("id", "number", "name", "members", "enabled"),
            ),
        )
        put(
            "QueuePauseRequest",
            objSchema(
                properties = mapOf("paused" to boolSchema(example = true)),
                required = listOf("paused"),
            ),
        )
        put(
            "ConferenceRequest",
            objSchema(
                properties = mapOf(
                    "number" to strSchema(example = "900"),
                    "name" to strSchema(example = "All Hands"),
                    "userPin" to strSchema(),
                    "adminPin" to strSchema(),
                    "waitForAdmin" to boolSchema(default = false),
                    "startMuted" to boolSchema(default = false),
                    "maxMembers" to intSchema(default = 25),
                    "enabled" to boolSchema(default = true),
                ),
                required = listOf("number", "name"),
            ),
        )
        put(
            "ConferenceDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "number" to strSchema(),
                    "name" to strSchema(),
                    "userPin" to strSchema(),
                    "adminPin" to strSchema(),
                    "waitForAdmin" to boolSchema(),
                    "startMuted" to boolSchema(),
                    "maxMembers" to intSchema(),
                    "enabled" to boolSchema(),
                ),
                required = listOf("id", "number", "name", "enabled"),
            ),
        )
        put(
            "ConferenceMuteRequest",
            objSchema(
                properties = mapOf(
                    "channel" to strSchema(example = "PJSIP/100-0000001a"),
                    "muted" to boolSchema(example = true),
                ),
                required = listOf("channel", "muted"),
            ),
        )
        put(
            "ConferenceKickRequest",
            objSchema(
                properties = mapOf("channel" to strSchema(example = "PJSIP/100-0000001a")),
                required = listOf("channel"),
            ),
        )
        put(
            "AudioFileDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "name" to strSchema(),
                    "category" to strSchema(enum = listOf("ANNOUNCEMENT", "MOH")),
                    "mohClass" to strSchema(),
                    "storageKey" to strSchema(),
                    "originalFilename" to strSchema(),
                    "durationSeconds" to intSchema(),
                    "sizeBytes" to longSchema(),
                    "createdAt" to strSchema(format = "date-time"),
                    "highRes" to boolSchema(),
                ),
                required = listOf("id", "name", "category", "storageKey"),
            ),
        )
        put(
            "MohClassRequest",
            objSchema(
                properties = mapOf(
                    "name" to strSchema(example = "lobby"),
                    "mode" to strSchema(default = "files"),
                ),
                required = listOf("name"),
            ),
        )
        put(
            "MohClassDto",
            objSchema(
                properties = mapOf(
                    "id" to intSchema(),
                    "name" to strSchema(),
                    "mode" to strSchema(),
                ),
                required = listOf("id", "name", "mode"),
            ),
        )
        put(
            "VoicemailMessageDto",
            objSchema(
                properties = mapOf(
                    "mailbox" to strSchema(example = "100"),
                    "folder" to strSchema(enum = listOf("INBOX", "Old"), example = "INBOX"),
                    "msgId" to strSchema(example = "msg0000"),
                    "callerId" to strSchema(),
                    "origDate" to strSchema(),
                    "origTime" to longSchema(),
                    "durationSeconds" to intSchema(),
                    "hasAudio" to boolSchema(),
                ),
                required = listOf("mailbox", "folder", "msgId", "hasAudio"),
            ),
        )
        put(
            "VoicemailMoveRequest",
            objSchema(
                properties = mapOf("targetFolder" to strSchema(enum = listOf("INBOX", "Old"), example = "Old")),
                required = listOf("targetFolder"),
            ),
        )
        put(
            "CdrRecordDto",
            objSchema(
                properties = mapOf(
                    "id" to longSchema(),
                    "uniqueId" to strSchema(),
                    "startTime" to strSchema(format = "date-time"),
                    "answerTime" to strSchema(format = "date-time", nullable = true),
                    "endTime" to strSchema(format = "date-time", nullable = true),
                    "src" to strSchema(),
                    "dst" to strSchema(),
                    "direction" to strSchema(enum = listOf("INBOUND", "OUTBOUND", "INTERNAL")),
                    "disposition" to strSchema(example = "ANSWERED"),
                    "durationSeconds" to intSchema(),
                    "billsec" to intSchema(),
                    "trunkName" to strSchema(),
                    "userfield" to strSchema(),
                ),
                required = listOf("id", "uniqueId", "startTime", "src", "dst", "direction", "disposition"),
            ),
        )
        put(
            "PagedCdrResponse",
            objSchema(
                properties = mapOf(
                    "items" to arraySchema(refSchema("CdrRecordDto")),
                    "total" to longSchema(),
                    "page" to intSchema(),
                    "pageSize" to intSchema(),
                ),
                required = listOf("items", "total", "page", "pageSize"),
            ),
        )
        put(
            "LiveStateDto",
            objSchema(
                properties = mapOf(
                    "amiConnected" to boolSchema(),
                    "endpoints" to arraySchema(freeObjSchema("Registered SIP/WebRTC endpoints")),
                    "trunks" to arraySchema(freeObjSchema("Trunk registration state")),
                    "activeCalls" to arraySchema(freeObjSchema("Currently active Asterisk channels")),
                    "queues" to arraySchema(freeObjSchema("Live queue counters and members")),
                    "conferences" to arraySchema(freeObjSchema("Live conference rooms and participants")),
                    "updatedAt" to strSchema(format = "date-time"),
                ),
                required = listOf("amiConnected", "updatedAt"),
            ),
        )
        put(
            "HangupChannelRequest",
            objSchema(
                properties = mapOf("channel" to strSchema(example = "PJSIP/100-00000042")),
                required = listOf("channel"),
            ),
        )
        put(
            "ConfigStatusDto",
            objSchema(
                properties = mapOf(
                    "dirty" to boolSchema(),
                    "lastAppliedAt" to strSchema(format = "date-time", nullable = true),
                    "autoApply" to boolSchema(),
                ),
                required = listOf("dirty", "autoApply"),
            ),
        )
        put(
            "ConfigPreviewDto",
            objSchema(
                properties = mapOf(
                    "files" to arraySchema(
                        objSchema(
                            mapOf("name" to strSchema(), "content" to strSchema()),
                            required = listOf("name", "content"),
                        ),
                    ),
                ),
                required = listOf("files"),
            ),
        )
        put(
            "ConfigApplyResultDto",
            objSchema(
                properties = mapOf(
                    "ok" to boolSchema(),
                    "appliedAt" to strSchema(format = "date-time"),
                    "reloadedModules" to arraySchema(strSchema()),
                    "filesWritten" to arraySchema(strSchema()),
                    "failedCommands" to arraySchema(strSchema()),
                ),
                required = listOf("ok", "appliedAt", "reloadedModules", "filesWritten"),
            ),
        )
        put(
            "SystemSettingsDto",
            objSchema(
                properties = mapOf(
                    "sipUdpPort" to intSchema(default = 5060),
                    "sipTcpPort" to intSchema(default = 5060),
                    "sipTlsPort" to intSchema(default = 5061),
                    "sipUdpEnabled" to boolSchema(default = true),
                    "sipTcpEnabled" to boolSchema(default = true),
                    "sipTlsEnabled" to boolSchema(default = true),
                    "rtpStart" to intSchema(default = 10000),
                    "rtpEnd" to intSchema(default = 10199),
                    "localNets" to strSchema(),
                    "externalIp" to strSchema(),
                    "stunServer" to strSchema(),
                    "pbxDomain" to strSchema(),
                    "autoApply" to boolSchema(),
                    "configDirty" to boolSchema(),
                    "lastAppliedAt" to strSchema(format = "date-time", nullable = true),
                    "timezone" to strSchema(example = "Europe/Berlin"),
                ),
                required = listOf("sipUdpPort", "sipTcpPort", "sipTlsPort", "rtpStart", "rtpEnd", "timezone"),
            ),
        )
        put(
            "DetectedNetworkDto",
            objSchema(
                properties = mapOf(
                    "externalIp" to strSchema(nullable = true),
                    "source" to strSchema(nullable = true),
                    "detectedAt" to strSchema(format = "date-time"),
                ),
                required = listOf("detectedAt"),
            ),
        )
        put(
            "DiagnosticsDto",
            objSchema(
                properties = mapOf(
                    "amiConnected" to boolSchema(),
                    "asteriskVersion" to strSchema(),
                    "uptime" to strSchema(),
                    "pjsipEndpointsSummary" to strSchema(),
                    "pjsipRegistrationsSummary" to strSchema(),
                    "modulesSummary" to strSchema(),
                ),
                required = listOf("amiConnected"),
            ),
        )
        put(
            "AcmeTriggerRequest",
            objSchema(
                properties = mapOf(
                    "action" to strSchema(enum = listOf("issue", "renew", "force_renew"), default = "issue"),
                    "forceStaging" to boolSchema(default = false),
                ),
            ),
        )
    }
}
