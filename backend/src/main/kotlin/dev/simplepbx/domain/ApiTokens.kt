package dev.simplepbx.domain

import kotlinx.serialization.Serializable

enum class ApiScope(
    val id: String,
    val group: String,
    val riskLevel: String,
    val labelDe: String,
    val labelEn: String,
    val descriptionDe: String,
    val descriptionEn: String,
    val endpoints: List<String>,
) {
    DASHBOARD_READ(
        id = "dashboard:read",
        group = "dashboard",
        riskLevel = "read",
        labelDe = "Dashboard & Live-Status lesen",
        labelEn = "Read dashboard & live state",
        descriptionDe = "Kennzahlen, aktive Anrufe, Registrierungen, Warteschlangen- und Konferenzstatus abrufen.",
        descriptionEn = "Read summary metrics, active calls, registrations, queue and conference state.",
        endpoints = listOf(
            "GET /api/dashboard",
            "GET /api/live/state",
        ),
    ),
    LIVE_CONTROL(
        id = "live:control",
        group = "dashboard",
        riskLevel = "write",
        labelDe = "Live-Anrufe & Konferenzen steuern",
        labelEn = "Control live calls & conferences",
        descriptionDe = "Aktive Kanäle auflegen, Agenten in Warteschlangen pausieren sowie Konferenzteilnehmer stummschalten oder entfernen.",
        descriptionEn = "Hang up active channels, pause/unpause queue members, and mute or kick conference participants.",
        endpoints = listOf(
            "POST /api/live/channels/hangup",
            "POST /api/queues/{id}/members/{extNumber}/pause",
            "POST /api/conferences/{number}/mute",
            "POST /api/conferences/{number}/kick",
        ),
    ),
    EXTENSIONS_READ(
        id = "extensions:read",
        group = "extensions",
        riskLevel = "read",
        labelDe = "Nebenstellen lesen",
        labelEn = "Read extensions",
        descriptionDe = "Nebenstellen inkl. Online-Status auflisten und abrufen (ohne SIP-Passwörter).",
        descriptionEn = "List and fetch extensions including online status (without SIP passwords).",
        endpoints = listOf(
            "GET /api/extensions",
            "GET /api/extensions/{id}",
        ),
    ),
    EXTENSIONS_CREDENTIALS(
        id = "extensions:credentials",
        group = "extensions",
        riskLevel = "sensitive",
        labelDe = "SIP- & WebRTC-Zugangsdaten lesen",
        labelEn = "Read SIP & WebRTC credentials",
        descriptionDe = "Sensibel: Liest Klartext-SIP-Passwörter, Voicemail-PINs und WebRTC-Konfigurationen für Endgeräte.",
        descriptionEn = "Sensitive: Reads plaintext SIP passwords, voicemail PINs, and WebRTC configuration.",
        endpoints = listOf(
            "GET /api/extensions/{id}/credentials",
            "GET /api/extensions/{id}/webrtc-config",
        ),
    ),
    EXTENSIONS_WRITE(
        id = "extensions:write",
        group = "extensions",
        riskLevel = "write",
        labelDe = "Nebenstellen verwalten",
        labelEn = "Manage extensions",
        descriptionDe = "Nebenstellen erstellen, bearbeiten und löschen.",
        descriptionEn = "Create, update, and delete extensions.",
        endpoints = listOf(
            "POST /api/extensions",
            "PUT /api/extensions/{id}",
            "DELETE /api/extensions/{id}",
        ),
    ),
    TRUNKS_READ(
        id = "trunks:read",
        group = "trunks",
        riskLevel = "read",
        labelDe = "SIP-Trunks lesen",
        labelEn = "Read SIP trunks",
        descriptionDe = "Konfigurierte SIP-Trunks, Registrierungsstatus und Anbieter-Presets abrufen.",
        descriptionEn = "Read configured SIP trunks, registration status, and provider presets.",
        endpoints = listOf(
            "GET /api/trunks",
            "GET /api/trunks/{id}",
            "GET /api/trunks/presets",
        ),
    ),
    TRUNKS_WRITE(
        id = "trunks:write",
        group = "trunks",
        riskLevel = "write",
        labelDe = "SIP-Trunks verwalten & testen",
        labelEn = "Manage & test SIP trunks",
        descriptionDe = "SIP-Trunks erstellen, ändern, löschen und Verbindungstests ausführen.",
        descriptionEn = "Create, update, delete SIP trunks and run connection tests.",
        endpoints = listOf(
            "POST /api/trunks",
            "PUT /api/trunks/{id}",
            "DELETE /api/trunks/{id}",
            "POST /api/trunks/test",
        ),
    ),
    ROUTING_READ(
        id = "routing:read",
        group = "routing",
        riskLevel = "read",
        labelDe = "Routing, IVR & Dienste lesen",
        labelEn = "Read routing, IVR & services",
        descriptionDe = "Ein-/Ausgehende Routen, Call Flows, Rufgruppen, IVRs, Zeitregeln, Feiertage, Warteschlangen und Konferenzen lesen.",
        descriptionEn = "Read inbound/outbound routes, call flows, ring groups, IVRs, time rules, holidays, queues, and conferences.",
        endpoints = listOf(
            "GET /api/routes/inbound",
            "GET /api/routes/inbound/{id}",
            "GET /api/routes/outbound",
            "GET /api/routes/outbound/{id}",
            "GET /api/ring-groups",
            "GET /api/ring-groups/{id}",
            "GET /api/ivrs",
            "GET /api/ivrs/{id}",
            "GET /api/time-groups",
            "GET /api/time-groups/{id}",
            "GET /api/holidays",
            "GET /api/time-conditions",
            "GET /api/time-conditions/{id}",
            "GET /api/queues",
            "GET /api/queues/{id}",
            "GET /api/conferences",
            "GET /api/conferences/{id}",
        ),
    ),
    ROUTING_WRITE(
        id = "routing:write",
        group = "routing",
        riskLevel = "write",
        labelDe = "Routing, IVR & Dienste verwalten",
        labelEn = "Manage routing, IVR & services",
        descriptionDe = "Ein-/Ausgehende Routen, Call Flows, Rufgruppen, IVRs, Zeitbedingungen, Feiertage, Warteschlangen und Konferenzen ändern.",
        descriptionEn = "Create, update, override, and delete routes, call flows, ring groups, IVRs, time rules, holidays, queues, and conferences.",
        endpoints = listOf(
            "POST /api/routes/inbound",
            "PUT /api/routes/inbound/{id}",
            "DELETE /api/routes/inbound/{id}",
            "POST /api/routes/outbound",
            "PUT /api/routes/outbound/{id}",
            "DELETE /api/routes/outbound/{id}",
            "POST /api/ring-groups",
            "PUT /api/ring-groups/{id}",
            "DELETE /api/ring-groups/{id}",
            "POST /api/ivrs",
            "PUT /api/ivrs/{id}",
            "DELETE /api/ivrs/{id}",
            "POST /api/time-groups",
            "PUT /api/time-groups/{id}",
            "DELETE /api/time-groups/{id}",
            "POST /api/holidays",
            "POST /api/holidays/preset/de/{year}",
            "PUT /api/holidays/{id}",
            "DELETE /api/holidays/{id}",
            "POST /api/time-conditions",
            "PUT /api/time-conditions/{id}",
            "PATCH /api/time-conditions/{id}/override",
            "DELETE /api/time-conditions/{id}",
            "POST /api/queues",
            "PUT /api/queues/{id}",
            "DELETE /api/queues/{id}",
            "POST /api/conferences",
            "PUT /api/conferences/{id}",
            "DELETE /api/conferences/{id}",
        ),
    ),
    CDRS_READ(
        id = "cdrs:read",
        group = "cdrs",
        riskLevel = "read",
        labelDe = "Anrufliste (CDR) lesen & exportieren",
        labelEn = "Read & export call logs (CDR)",
        descriptionDe = "Gefilterte Gesprächsdaten abrufen und als CSV exportieren.",
        descriptionEn = "Query filtered call detail records and export them as CSV.",
        endpoints = listOf(
            "GET /api/cdrs",
            "GET /api/cdrs/export",
        ),
    ),
    VOICEMAIL_READ(
        id = "voicemail:read",
        group = "voicemail",
        riskLevel = "read",
        labelDe = "Voicemails lesen & abspielen",
        labelEn = "Read & stream voicemails",
        descriptionDe = "Voicemail-Nachrichten auflisten und WAV-Audiodateien herunterladen/streamen.",
        descriptionEn = "List voicemail messages and download or stream WAV audio.",
        endpoints = listOf(
            "GET /api/voicemail",
            "GET /api/voicemail/{mailbox}/{folder}/{msgId}/audio",
        ),
    ),
    VOICEMAIL_WRITE(
        id = "voicemail:write",
        group = "voicemail",
        riskLevel = "write",
        labelDe = "Voicemails verschieben & löschen",
        labelEn = "Move & delete voicemails",
        descriptionDe = "Voicemail-Nachrichten zwischen INBOX und Old verschieben oder endgültig löschen.",
        descriptionEn = "Move voicemail messages between INBOX and Old or delete them permanently.",
        endpoints = listOf(
            "POST /api/voicemail/{mailbox}/{folder}/{msgId}/move",
            "DELETE /api/voicemail/{mailbox}/{folder}/{msgId}",
        ),
    ),
    AUDIO_READ(
        id = "audio:read",
        group = "audio",
        riskLevel = "read",
        labelDe = "Audiodateien & Wartemusik lesen",
        labelEn = "Read audio files & MoH classes",
        descriptionDe = "Ansagen, Wartemusik-Dateien und Klassen auflisten sowie Audiodateien streamen.",
        descriptionEn = "List announcements, Music-on-Hold files and classes, and stream audio.",
        endpoints = listOf(
            "GET /api/audio",
            "GET /api/audio/{id}/stream",
            "GET /api/moh-classes",
        ),
    ),
    AUDIO_WRITE(
        id = "audio:write",
        group = "audio",
        riskLevel = "write",
        labelDe = "Audiodateien & Wartemusik verwalten",
        labelEn = "Manage audio files & MoH classes",
        descriptionDe = "Ansagen/Wartemusik hochladen, löschen und MoH-Klassen anlegen oder entfernen.",
        descriptionEn = "Upload and delete announcements/MoH audio and create or delete MoH classes.",
        endpoints = listOf(
            "POST /api/audio",
            "DELETE /api/audio/{id}",
            "POST /api/moh-classes",
            "DELETE /api/moh-classes/{id}",
        ),
    ),
    CONFIG_READ(
        id = "config:read",
        group = "config",
        riskLevel = "read",
        labelDe = "Asterisk-Konfiguration prüfen",
        labelEn = "Inspect Asterisk config",
        descriptionDe = "Apply-Status, geschwärzte Konfigurationsvorschau und Konfigurationsarchiv abrufen.",
        descriptionEn = "Read apply status, redacted config preview, and export the Asterisk config archive.",
        endpoints = listOf(
            "GET /api/config/status",
            "GET /api/config/preview",
            "GET /api/config/export",
        ),
    ),
    CONFIG_APPLY(
        id = "config:apply",
        group = "config",
        riskLevel = "write",
        labelDe = "Asterisk-Konfiguration anwenden",
        labelEn = "Apply Asterisk config",
        descriptionDe = "Erzeugt die Asterisk-Dateien atomar und lädt betroffene Module über AMI neu.",
        descriptionEn = "Atomically writes Asterisk configuration files and reloads affected modules via AMI.",
        endpoints = listOf(
            "POST /api/config/apply",
        ),
    ),
    SYSTEM_READ(
        id = "system:read",
        group = "system",
        riskLevel = "read",
        labelDe = "Systemeinstellungen & Diagnose lesen",
        labelEn = "Read system settings & diagnostics",
        descriptionDe = "Netzwerk-/NAT-Einstellungen, öffentliche IP-Erkennung, ACME-Status und Asterisk-Diagnose lesen.",
        descriptionEn = "Read network/NAT settings, public IP detection, ACME status, and Asterisk diagnostics.",
        endpoints = listOf(
            "GET /api/settings",
            "GET /api/settings/detect-ip",
            "GET /api/system/diagnostics",
            "GET /api/acme/providers",
            "GET /api/acme/status",
        ),
    ),
    SYSTEM_WRITE(
        id = "system:write",
        group = "system",
        riskLevel = "sensitive",
        labelDe = "System, ACME & Backups verwalten",
        labelEn = "Manage system, ACME & backups",
        descriptionDe = "Sensibel: Ändert globale Einstellungen und ACME-Konfiguration, erstellt oder stellt vollständige Backups wieder her.",
        descriptionEn = "Sensitive: Updates global settings and ACME config, creates or restores full PBX backups.",
        endpoints = listOf(
            "PUT /api/settings",
            "PUT /api/acme/config",
            "POST /api/acme/trigger",
            "POST /api/acme/reload",
            "POST /api/system/backup",
            "POST /api/system/restore",
        ),
    ),
    ;

    fun toDto() = ApiScopeDefinitionDto(
        id = id,
        group = group,
        riskLevel = riskLevel,
        labelDe = labelDe,
        labelEn = labelEn,
        descriptionDe = descriptionDe,
        descriptionEn = descriptionEn,
        endpoints = endpoints,
    )

    companion object {
        private val byId: Map<String, ApiScope> = entries.associateBy { it.id }

        fun fromId(id: String): ApiScope? = byId[id]
    }
}

object ApiScopeCatalog {
    val allScopes: List<ApiScopeDefinitionDto> = ApiScope.entries.map { it.toDto() }

    val presets: List<ApiTokenPresetDto> = listOf(
        ApiTokenPresetDto(
            id = "readonly_monitoring",
            labelDe = "Monitoring (Nur Lesen)",
            labelEn = "Monitoring (Read-only)",
            descriptionDe = "Ideal für Dashboards, Status-Checks, Uptime-Kuma oder CDR-Auswertungen.",
            descriptionEn = "Ideal for dashboards, status checks, uptime monitors, and CDR analytics.",
            scopes = listOf(
                ApiScope.DASHBOARD_READ.id,
                ApiScope.EXTENSIONS_READ.id,
                ApiScope.TRUNKS_READ.id,
                ApiScope.ROUTING_READ.id,
                ApiScope.CDRS_READ.id,
                ApiScope.CONFIG_READ.id,
                ApiScope.SYSTEM_READ.id,
            ),
        ),
        ApiTokenPresetDto(
            id = "call_control",
            labelDe = "Live-Steuerung & CRM",
            labelEn = "Call Control & CRM",
            descriptionDe = "Lesen von Nebenstellen, Anruflisten und Voicemails sowie Steuern aktiver Gespräche.",
            descriptionEn = "Read extensions, call logs, and voicemail, plus control active calls and queues.",
            scopes = listOf(
                ApiScope.DASHBOARD_READ.id,
                ApiScope.LIVE_CONTROL.id,
                ApiScope.EXTENSIONS_READ.id,
                ApiScope.CDRS_READ.id,
                ApiScope.VOICEMAIL_READ.id,
            ),
        ),
        ApiTokenPresetDto(
            id = "provisioning",
            labelDe = "Provisioning & Automatisierung",
            labelEn = "Provisioning & Automation",
            descriptionDe = "Automatisches Anlegen von Nebenstellen, Routen und Anwenden der Asterisk-Konfiguration.",
            descriptionEn = "Automate extension, routing, and audio provisioning plus Asterisk config reloads.",
            scopes = listOf(
                ApiScope.EXTENSIONS_READ.id,
                ApiScope.EXTENSIONS_WRITE.id,
                ApiScope.TRUNKS_READ.id,
                ApiScope.TRUNKS_WRITE.id,
                ApiScope.ROUTING_READ.id,
                ApiScope.ROUTING_WRITE.id,
                ApiScope.AUDIO_READ.id,
                ApiScope.AUDIO_WRITE.id,
                ApiScope.CONFIG_READ.id,
                ApiScope.CONFIG_APPLY.id,
            ),
        ),
        ApiTokenPresetDto(
            id = "full_access",
            labelDe = "Vollzugriff (Alle Scopes)",
            labelEn = "Full Access (All Scopes)",
            descriptionDe = "Gewährt alle verfügbaren API-Berechtigungen außer Browser-Session-Only-Endpunkten.",
            descriptionEn = "Grants every available API scope except browser-session-only endpoints.",
            scopes = ApiScope.entries.map { it.id },
        ),
    )

    fun toResponse() = ApiScopeCatalogResponse(scopes = allScopes, presets = presets)
}

@Serializable
data class ApiScopeDefinitionDto(
    val id: String,
    val group: String,
    val riskLevel: String,
    val labelDe: String,
    val labelEn: String,
    val descriptionDe: String,
    val descriptionEn: String,
    val endpoints: List<String>,
)

@Serializable
data class ApiTokenPresetDto(
    val id: String,
    val labelDe: String,
    val labelEn: String,
    val descriptionDe: String,
    val descriptionEn: String,
    val scopes: List<String>,
)

@Serializable
data class ApiScopeCatalogResponse(
    val scopes: List<ApiScopeDefinitionDto>,
    val presets: List<ApiTokenPresetDto>,
)

@Serializable
data class ApiTokenDto(
    val id: Int,
    val name: String,
    val prefix: String,
    val scopes: List<String>,
    val expiresAt: String? = null,
    val lastUsedAt: String? = null,
    val lastUsedIp: String? = null,
    val createdAt: String,
    val expired: Boolean,
)

@Serializable
data class CreateApiTokenRequest(
    val name: String,
    val scopes: List<String>,
    val expiresAt: String? = null,
    val expiresInDays: Int? = null,
)

@Serializable
data class CreateApiTokenResponse(
    val token: String,
    val item: ApiTokenDto,
)

@Serializable
data class UpdateApiTokenRequest(
    val name: String? = null,
    val scopes: List<String>? = null,
    val expiresAt: String? = null,
    val clearExpiry: Boolean = false,
)

@Serializable
data class WhoamiResponse(
    val authType: String,
    val username: String,
    val userId: Int,
    val tokenId: Int? = null,
    val tokenName: String? = null,
    val tokenPrefix: String? = null,
    val scopes: List<String>,
    val expiresAt: String? = null,
)
