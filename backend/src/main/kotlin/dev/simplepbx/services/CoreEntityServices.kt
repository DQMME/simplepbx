package dev.simplepbx.services

import dev.simplepbx.asterisk.ConfigApplyService
import dev.simplepbx.asterisk.LiveStateService
import dev.simplepbx.asterisk.TrunkConnectionTester
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.db.ExtensionsTable
import dev.simplepbx.db.InboundRoutesTable
import dev.simplepbx.db.OutboundRoutesTable
import dev.simplepbx.db.SipTrunksTable
import dev.simplepbx.db.SystemSettingsTable
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.CallFlowDefinition
import dev.simplepbx.domain.CallFlowValidator
import dev.simplepbx.domain.Destination
import dev.simplepbx.domain.DestinationType
import dev.simplepbx.domain.ExtensionCredentialsDto
import dev.simplepbx.domain.ExtensionDto
import dev.simplepbx.domain.ExtensionRequest
import dev.simplepbx.domain.InboundRouteDto
import dev.simplepbx.domain.InboundRouteRequest
import dev.simplepbx.domain.OutboundRouteDto
import dev.simplepbx.domain.OutboundRouteRequest
import dev.simplepbx.domain.SipTrunkDto
import dev.simplepbx.domain.SipTrunkRequest
import dev.simplepbx.domain.SystemSettingsDto
import dev.simplepbx.domain.TrunkTestRequest
import dev.simplepbx.domain.TrunkTestResponse
import dev.simplepbx.domain.UpdateSystemSettingsRequest
import dev.simplepbx.domain.WebRtcConfigDto
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.security.SecureRandom

private val random = SecureRandom()

fun generateSafeSipSecret(length: Int = 24): String {
    val alphabet = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    return buildString(length) {
        repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
    }
}

fun generateSafeVoicemailPin(length: Int = 6): String =
    buildString(length) {
        repeat(length) { append(random.nextInt(10)) }
    }

fun validateDestination(dest: Destination, field: String = "destination"): Destination {
    return when (dest.type) {
        DestinationType.EXTENSION,
        DestinationType.RING_GROUP,
        DestinationType.IVR,
        DestinationType.QUEUE,
        DestinationType.VOICEMAIL,
        DestinationType.CONFERENCE,
        DestinationType.TIME_CONDITION,
        DestinationType.ANNOUNCEMENT,
        -> {
            if (dest.id == null || dest.id <= 0) {
                throw ApiException.BadRequest("$field.id is required for type ${dest.type}")
            }
            Destination(dest.type, id = dest.id, value = null)
        }
        DestinationType.EXTERNAL -> {
            val raw = dest.value?.takeIf { it.isNotBlank() }
                ?: throw ApiException.BadRequest("$field.value is required for EXTERNAL destination")
            Destination(dest.type, id = null, value = AsteriskSanitizer.validateExternalNumber(raw, "$field.value"))
        }
        DestinationType.HANGUP, DestinationType.BUSY -> Destination(dest.type)
    }
}

class SystemSettingsService(
    private val db: DatabaseFactory,
    private val configApply: ConfigApplyService,
) {
    suspend fun get(): SystemSettingsDto = db.dbQuery {
        SystemSettingsTable.selectAll().single().toSettingsDto()
    }

    suspend fun update(req: UpdateSystemSettingsRequest): SystemSettingsDto {
        if (req.sipUdpPort !in 1024..65535) throw ApiException.BadRequest("sipUdpPort must be between 1024 and 65535")
        if (req.sipTcpPort !in 1024..65535) throw ApiException.BadRequest("sipTcpPort must be between 1024 and 65535")
        if (req.sipTlsPort !in 1024..65535) throw ApiException.BadRequest("sipTlsPort must be between 1024 and 65535")
        if (req.sipTcpEnabled && req.sipTlsEnabled && req.sipTcpPort == req.sipTlsPort) {
            throw ApiException.BadRequest("sipTcpPort and sipTlsPort cannot be the same when both TCP and TLS are enabled")
        }
        val reservedTcpPorts = setOf(5038, 8088, 8089)
        if (req.sipTcpEnabled && req.sipTcpPort in reservedTcpPorts) {
            throw ApiException.BadRequest("sipTcpPort ${req.sipTcpPort} is reserved for internal Asterisk services (5038, 8088, 8089)")
        }
        if (req.sipTlsEnabled && req.sipTlsPort in reservedTcpPorts) {
            throw ApiException.BadRequest("sipTlsPort ${req.sipTlsPort} is reserved for internal Asterisk services (5038, 8088, 8089)")
        }
        if (req.rtpStart !in 1024..65534 || req.rtpEnd !in (req.rtpStart + 10)..65535) {
            throw ApiException.BadRequest("Invalid RTP port range")
        }
        val localNets = AsteriskSanitizer.validateCidrList(req.localNets, "localNets")
        val externalIp = AsteriskSanitizer.validateHost(req.externalIp, "externalIp", allowEmpty = true)
        val stunServer = AsteriskSanitizer.validateHostPort(req.stunServer, "stunServer", allowEmpty = true)
        val pbxDomain = AsteriskSanitizer.validateHost(req.pbxDomain, "pbxDomain", allowEmpty = true)
        val timezone = AsteriskSanitizer.validateTimezone(req.timezone)

        val updated = db.dbQuery {
            val activeTrunks = SipTrunksTable.selectAll().where { SipTrunksTable.enabled eq true }.toList()
            val transportChecks = listOf(
                "udp" to req.sipUdpEnabled,
                "tcp" to req.sipTcpEnabled,
                "tls" to req.sipTlsEnabled,
            )
            for ((tr, enabled) in transportChecks) {
                if (!enabled) {
                    val names = activeTrunks
                        .filter { it[SipTrunksTable.transport].lowercase() == tr }
                        .map { it[SipTrunksTable.name] }
                    if (names.isNotEmpty()) {
                        throw ApiException.Conflict("Cannot disable SIP ${tr.uppercase()} while active trunk(s) use it: ${names.joinToString(", ")}")
                    }
                }
            }
            if (!req.sipUdpEnabled && !req.sipTcpEnabled && !req.sipTlsEnabled) {
                val hasActiveSipOnlyExt = ExtensionsTable.selectAll()
                    .where { ExtensionsTable.enabled eq true }
                    .any { it[ExtensionsTable.endpointType] == "SIP" }
                if (hasActiveSipOnlyExt) {
                    throw ApiException.Conflict("Cannot disable all SIP transports (UDP, TCP, TLS) while SIP-only extensions are active")
                }
            }

            SystemSettingsTable.update({ SystemSettingsTable.id eq 1 }) {
                it[sipUdpPort] = req.sipUdpPort
                it[sipTcpPort] = req.sipTcpPort
                it[sipTlsPort] = req.sipTlsPort
                it[sipUdpEnabled] = req.sipUdpEnabled
                it[sipTcpEnabled] = req.sipTcpEnabled
                it[sipTlsEnabled] = req.sipTlsEnabled
                it[rtpStart] = req.rtpStart
                it[rtpEnd] = req.rtpEnd
                it[SystemSettingsTable.localNets] = localNets
                it[SystemSettingsTable.externalIp] = externalIp
                it[SystemSettingsTable.stunServer] = stunServer
                it[SystemSettingsTable.pbxDomain] = pbxDomain
                it[autoApply] = req.autoApply
                it[SystemSettingsTable.timezone] = timezone
                it[configDirty] = true
            }
            SystemSettingsTable.selectAll().single().toSettingsDto()
        }
        configApply.markDirty()
        return updated
    }

    private fun ResultRow.toSettingsDto() = SystemSettingsDto(
        sipUdpPort = this[SystemSettingsTable.sipUdpPort],
        sipTcpPort = this[SystemSettingsTable.sipTcpPort],
        sipTlsPort = this[SystemSettingsTable.sipTlsPort],
        sipUdpEnabled = this[SystemSettingsTable.sipUdpEnabled],
        sipTcpEnabled = this[SystemSettingsTable.sipTcpEnabled],
        sipTlsEnabled = this[SystemSettingsTable.sipTlsEnabled],
        rtpStart = this[SystemSettingsTable.rtpStart],
        rtpEnd = this[SystemSettingsTable.rtpEnd],
        localNets = this[SystemSettingsTable.localNets],
        externalIp = this[SystemSettingsTable.externalIp],
        stunServer = this[SystemSettingsTable.stunServer],
        pbxDomain = this[SystemSettingsTable.pbxDomain],
        autoApply = this[SystemSettingsTable.autoApply],
        configDirty = this[SystemSettingsTable.configDirty],
        lastAppliedAt = this[SystemSettingsTable.lastAppliedAt],
        timezone = this[SystemSettingsTable.timezone],
    )
}

class ExtensionService(
    private val db: DatabaseFactory,
    private val json: Json,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
    private val liveState: LiveStateService,
) {
    private val allowedTypes = setOf("SIP", "WEBRTC", "BOTH")
    private val allowedMediaEncryption = setOf("none", "sdes")

    suspend fun list(): List<ExtensionDto> {
        val liveByNum = liveState.state.value.endpoints.associateBy { it.number }
        return db.dbQuery {
            ExtensionsTable.selectAll()
                .map { it.toDto(liveByNum) }
                .sortedBy { it.number }
        }
    }

    suspend fun get(id: Int): ExtensionDto {
        val liveByNum = liveState.state.value.endpoints.associateBy { it.number }
        return db.dbQuery {
            ExtensionsTable.selectAll().where { ExtensionsTable.id eq id }
                .singleOrNull()?.toDto(liveByNum) ?: throw ApiException.NotFound("Extension not found")
        }
    }

    suspend fun getWebRtcConfig(id: Int, requestHost: String): WebRtcConfigDto = db.dbQuery {
        val row = ExtensionsTable.selectAll().where { ExtensionsTable.id eq id }
            .singleOrNull() ?: throw ApiException.NotFound("Extension not found")
        val epType = row[ExtensionsTable.endpointType]
        if (epType == "SIP") {
            throw ApiException.BadRequest("Extension ${row[ExtensionsTable.number]} is configured as SIP-only")
        }
        val settings = SystemSettingsTable.selectAll().single()
        val number = row[ExtensionsTable.number]
        val authUser = if (epType == "BOTH") "$number-webrtc" else number
        val domain = settings[SystemSettingsTable.pbxDomain].ifBlank { requestHost }
        WebRtcConfigDto(
            extension = number,
            authUsername = authUser,
            password = row[ExtensionsTable.password],
            wsPath = "/ws/sip",
            domain = domain,
            stunServer = settings[SystemSettingsTable.stunServer],
            displayName = row[ExtensionsTable.callerIdName].ifBlank { row[ExtensionsTable.name] },
        )
    }

    /**
     * BUG-25 / SEC-12: Explicit on-demand credentials endpoint (masked in normal list/get responses).
     */
    suspend fun getCredentials(id: Int, requestHost: String): ExtensionCredentialsDto = db.dbQuery {
        val row = ExtensionsTable.selectAll().where { ExtensionsTable.id eq id }
            .singleOrNull() ?: throw ApiException.NotFound("Extension not found")
        val settings = SystemSettingsTable.selectAll().single()
        val number = row[ExtensionsTable.number]
        val epType = row[ExtensionsTable.endpointType]
        val webrtcUser = when (epType) {
            "BOTH" -> "$number-webrtc"
            "WEBRTC" -> number
            else -> null
        }
        val domain = settings[SystemSettingsTable.pbxDomain].ifBlank { requestHost }
        ExtensionCredentialsDto(
            extension = number,
            authUsername = number,
            webrtcAuthUsername = webrtcUser,
            password = row[ExtensionsTable.password],
            voicemailPin = row[ExtensionsTable.voicemailPin],
            domain = domain,
            sipUdpPort = settings[SystemSettingsTable.sipUdpPort],
            sipTcpPort = settings[SystemSettingsTable.sipTcpPort],
            sipTlsPort = settings[SystemSettingsTable.sipTlsPort],
            sipUdpEnabled = settings[SystemSettingsTable.sipUdpEnabled],
            sipTcpEnabled = settings[SystemSettingsTable.sipTcpEnabled],
            sipTlsEnabled = settings[SystemSettingsTable.sipTlsEnabled],
            wsPath = "/ws/sip",
            stunServer = settings[SystemSettingsTable.stunServer],
            displayName = row[ExtensionsTable.callerIdName].ifBlank { row[ExtensionsTable.name] },
        )
    }

    suspend fun create(req: ExtensionRequest): ExtensionDto {
        val number = AsteriskSanitizer.validateExtensionNumber(req.number)
        val name = AsteriskSanitizer.validateName(req.name)
        val cidName = AsteriskSanitizer.validateCallerIdName(req.callerIdName)
        val cidNum = if (req.callerIdNumber.isBlank()) "" else AsteriskSanitizer.validateExternalNumber(req.callerIdNumber, "callerIdNumber")
        val epType = req.endpointType.uppercase()
        if (epType !in allowedTypes) throw ApiException.BadRequest("endpointType must be SIP, WEBRTC, or BOTH")
        val password = if (req.password.isBlank()) generateSafeSipSecret() else AsteriskSanitizer.validatePassword(req.password)
        val codecs = AsteriskSanitizer.validateCodecList(req.codecs)
        val mediaEncryption = req.mediaEncryption.trim().lowercase().ifBlank { "none" }
        if (mediaEncryption !in allowedMediaEncryption) {
            throw ApiException.BadRequest("mediaEncryption must be 'none' or 'sdes'")
        }
        if (req.maxContacts !in 1..10) throw ApiException.BadRequest("maxContacts must be between 1 and 10")
        if (req.ringTimeout !in 5..120) throw ApiException.BadRequest("ringTimeout must be between 5 and 120")
        val vmPin = if (req.voicemailPin.isBlank()) {
            if (req.voicemailEnabled) generateSafeVoicemailPin() else ""
        } else {
            AsteriskSanitizer.validatePin(req.voicemailPin, "voicemailPin")
        }
        val vmEmail = AsteriskSanitizer.validateEmail(req.voicemailEmail, "voicemailEmail")
        val pickup = AsteriskSanitizer.validateGroupList(req.pickupGroup, "pickupGroup")
        val callGrp = AsteriskSanitizer.validateGroupList(req.callGroup, "callGroup")
        val notes = AsteriskSanitizer.validateNotes(req.notes)
        val cfU = req.cfUnconditional?.let { validateDestination(it, "cfUnconditional") }
        val cfB = req.cfBusy?.let { validateDestination(it, "cfBusy") }
        val cfN = req.cfNoAnswer?.let { validateDestination(it, "cfNoAnswer") }

        val createdId = db.dbQuery {
            NumberConflictChecker.assertNumberFree(number)
            cfU?.let { assertDestinationTargetExists(it, "cfUnconditional") }
            cfB?.let { assertDestinationTargetExists(it, "cfBusy") }
            cfN?.let { assertDestinationTargetExists(it, "cfNoAnswer") }
            ExtensionsTable.insert {
                it[ExtensionsTable.number] = number
                it[ExtensionsTable.name] = name
                it[ExtensionsTable.callerIdName] = cidName
                it[ExtensionsTable.callerIdNumber] = cidNum
                it[ExtensionsTable.password] = password
                it[ExtensionsTable.endpointType] = epType
                it[ExtensionsTable.codecs] = codecs
                it[ExtensionsTable.mediaEncryption] = mediaEncryption
                it[ExtensionsTable.maxContacts] = req.maxContacts
                it[ExtensionsTable.mobilePushMode] = req.mobilePushMode
                it[ExtensionsTable.ringTimeout] = req.ringTimeout
                it[ExtensionsTable.voicemailEnabled] = req.voicemailEnabled
                it[ExtensionsTable.voicemailPin] = vmPin
                it[ExtensionsTable.voicemailEmail] = vmEmail
                it[ExtensionsTable.voicemailAttach] = req.voicemailAttach
                it[ExtensionsTable.dndEnabled] = req.dndEnabled
                it[cfUnconditionalJson] = cfU?.let { d -> json.encodeToString(d) }
                it[cfBusyJson] = cfB?.let { d -> json.encodeToString(d) }
                it[cfNoAnswerJson] = cfN?.let { d -> json.encodeToString(d) }
                it[pickupGroup] = pickup
                it[callGroup] = callGrp
                it[enabled] = req.enabled
                it[ExtensionsTable.notes] = notes
            } get ExtensionsTable.id
        }
        configApply.markDirty()
        return get(createdId)
    }

    suspend fun update(id: Int, req: ExtensionRequest): ExtensionDto {
        val number = AsteriskSanitizer.validateExtensionNumber(req.number)
        val name = AsteriskSanitizer.validateName(req.name)
        val cidName = AsteriskSanitizer.validateCallerIdName(req.callerIdName)
        val cidNum = if (req.callerIdNumber.isBlank()) "" else AsteriskSanitizer.validateExternalNumber(req.callerIdNumber, "callerIdNumber")
        val epType = req.endpointType.uppercase()
        if (epType !in allowedTypes) throw ApiException.BadRequest("endpointType must be SIP, WEBRTC, or BOTH")
        val codecs = AsteriskSanitizer.validateCodecList(req.codecs)
        val mediaEncryption = req.mediaEncryption.trim().lowercase().ifBlank { "none" }
        if (mediaEncryption !in allowedMediaEncryption) {
            throw ApiException.BadRequest("mediaEncryption must be 'none' or 'sdes'")
        }
        if (req.maxContacts !in 1..10) throw ApiException.BadRequest("maxContacts must be between 1 and 10")
        if (req.ringTimeout !in 5..120) throw ApiException.BadRequest("ringTimeout must be between 5 and 120")
        val vmPin = AsteriskSanitizer.validatePin(req.voicemailPin, "voicemailPin")
        val vmEmail = AsteriskSanitizer.validateEmail(req.voicemailEmail, "voicemailEmail")
        val pickup = AsteriskSanitizer.validateGroupList(req.pickupGroup, "pickupGroup")
        val callGrp = AsteriskSanitizer.validateGroupList(req.callGroup, "callGroup")
        val notes = AsteriskSanitizer.validateNotes(req.notes)
        val cfU = req.cfUnconditional?.let { validateDestination(it, "cfUnconditional") }
        val cfB = req.cfBusy?.let { validateDestination(it, "cfBusy") }
        val cfN = req.cfNoAnswer?.let { validateDestination(it, "cfNoAnswer") }

        db.dbQuery {
            val existing = ExtensionsTable.selectAll().where { ExtensionsTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("Extension not found")
            NumberConflictChecker.assertNumberFree(number, excludeExtensionId = id)
            cfU?.let { assertDestinationTargetExists(it, "cfUnconditional") }
            cfB?.let { assertDestinationTargetExists(it, "cfBusy") }
            cfN?.let { assertDestinationTargetExists(it, "cfNoAnswer") }
            val newPassword = if (req.password.isBlank()) {
                existing[ExtensionsTable.password]
            } else {
                AsteriskSanitizer.validatePassword(req.password)
            }
            val newVmPin = when {
                req.voicemailPin.isNotBlank() -> AsteriskSanitizer.validatePin(req.voicemailPin, "voicemailPin")
                existing[ExtensionsTable.voicemailPin].isNotBlank() -> existing[ExtensionsTable.voicemailPin]
                req.voicemailEnabled -> generateSafeVoicemailPin()
                else -> ""
            }
            ExtensionsTable.update({ ExtensionsTable.id eq id }) {
                it[ExtensionsTable.number] = number
                it[ExtensionsTable.name] = name
                it[ExtensionsTable.callerIdName] = cidName
                it[ExtensionsTable.callerIdNumber] = cidNum
                it[ExtensionsTable.password] = newPassword
                it[ExtensionsTable.endpointType] = epType
                it[ExtensionsTable.codecs] = codecs
                it[ExtensionsTable.mediaEncryption] = mediaEncryption
                it[ExtensionsTable.maxContacts] = req.maxContacts
                it[ExtensionsTable.mobilePushMode] = req.mobilePushMode
                it[ExtensionsTable.ringTimeout] = req.ringTimeout
                it[ExtensionsTable.voicemailEnabled] = req.voicemailEnabled
                it[ExtensionsTable.voicemailPin] = newVmPin
                it[ExtensionsTable.voicemailEmail] = vmEmail
                it[ExtensionsTable.voicemailAttach] = req.voicemailAttach
                it[ExtensionsTable.dndEnabled] = req.dndEnabled
                it[cfUnconditionalJson] = cfU?.let { d -> json.encodeToString(d) }
                it[cfBusyJson] = cfB?.let { d -> json.encodeToString(d) }
                it[cfNoAnswerJson] = cfN?.let { d -> json.encodeToString(d) }
                it[pickupGroup] = pickup
                it[callGroup] = callGrp
                it[enabled] = req.enabled
                it[ExtensionsTable.notes] = notes
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            ExtensionsTable.selectAll().where { ExtensionsTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("Extension not found")
            refs.assertNoReferences("Extension", refs.referencesToExtension(id))
            ExtensionsTable.deleteWhere { ExtensionsTable.id eq id }
        }
        configApply.markDirty()
    }

    private fun ResultRow.toDto(liveByNum: Map<String, dev.simplepbx.domain.LiveEndpointDto>): ExtensionDto {
        val num = this[ExtensionsTable.number]
        val live = liveByNum[num]
        return ExtensionDto(
            id = this[ExtensionsTable.id],
            number = num,
            name = this[ExtensionsTable.name],
            callerIdName = this[ExtensionsTable.callerIdName],
            callerIdNumber = this[ExtensionsTable.callerIdNumber],
            password = "",
            hasPassword = this[ExtensionsTable.password].isNotEmpty(),
            endpointType = this[ExtensionsTable.endpointType],
            codecs = this[ExtensionsTable.codecs],
            mediaEncryption = this[ExtensionsTable.mediaEncryption],
            maxContacts = this[ExtensionsTable.maxContacts],
            mobilePushMode = this[ExtensionsTable.mobilePushMode],
            ringTimeout = this[ExtensionsTable.ringTimeout],
            voicemailEnabled = this[ExtensionsTable.voicemailEnabled],
            voicemailPin = "",
            hasVoicemailPin = this[ExtensionsTable.voicemailPin].isNotEmpty(),
            voicemailEmail = this[ExtensionsTable.voicemailEmail],
            voicemailAttach = this[ExtensionsTable.voicemailAttach],
            dndEnabled = this[ExtensionsTable.dndEnabled],
            cfUnconditional = this[ExtensionsTable.cfUnconditionalJson]?.let { json.decodeFromString<Destination>(it) },
            cfBusy = this[ExtensionsTable.cfBusyJson]?.let { json.decodeFromString<Destination>(it) },
            cfNoAnswer = this[ExtensionsTable.cfNoAnswerJson]?.let { json.decodeFromString<Destination>(it) },
            pickupGroup = this[ExtensionsTable.pickupGroup],
            callGroup = this[ExtensionsTable.callGroup],
            enabled = this[ExtensionsTable.enabled],
            notes = this[ExtensionsTable.notes],
            onlineStatus = live?.status ?: "UNKNOWN",
            sipOnline = live?.sipOnline ?: false,
            webrtcOnline = live?.webrtcOnline ?: false,
        )
    }
}

class TrunkService(
    private val db: DatabaseFactory,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
    private val liveState: LiveStateService,
    private val connectionTester: TrunkConnectionTester,
) {
    private val allowedAuthModes = setOf("REGISTRATION", "IP_AUTH")
    private val allowedTransports = setOf("udp", "tcp", "tls")
    private val allowedDtmf = setOf("rfc4733", "auto", "info", "inband")
    private val allowedMediaEncryption = setOf("none", "sdes")

    suspend fun list(): List<SipTrunkDto> {
        val statusById = liveState.state.value.trunks.associate { it.trunkId to it.status }
        return db.dbQuery {
            SipTrunksTable.selectAll().map { it.toMaskedDto(statusById) }.sortedBy { it.name.lowercase() }
        }
    }

    suspend fun get(id: Int): SipTrunkDto {
        val statusById = liveState.state.value.trunks.associate { it.trunkId to it.status }
        return db.dbQuery {
            SipTrunksTable.selectAll().where { SipTrunksTable.id eq id }
                .singleOrNull()?.toMaskedDto(statusById) ?: throw ApiException.NotFound("SIP trunk not found")
        }
    }

    private fun assertTransportEnabledInTx(transport: String) {
        val settings = SystemSettingsTable.selectAll().single()
        val enabled = when (transport.lowercase()) {
            "udp" -> settings[SystemSettingsTable.sipUdpEnabled]
            "tcp" -> settings[SystemSettingsTable.sipTcpEnabled]
            "tls" -> settings[SystemSettingsTable.sipTlsEnabled]
            else -> false
        }
        if (!enabled) {
            throw ApiException.BadRequest("SIP transport '${transport.uppercase()}' is disabled in Network & NAT settings. Enable it first or choose another transport.")
        }
    }

    suspend fun create(req: SipTrunkRequest): SipTrunkDto {
        val v = validateTrunk(req, existingPassword = null)
        val id = db.dbQuery {
            if (v.enabled) assertTransportEnabledInTx(v.transport)
            if (!SipTrunksTable.selectAll().where { SipTrunksTable.name eq v.name }.empty()) {
                throw ApiException.Conflict("A SIP trunk named '${v.name}' already exists")
            }
            SipTrunksTable.insert {
                it[name] = v.name
                it[providerPreset] = v.providerPreset
                it[authMode] = v.authMode
                it[host] = v.host
                it[port] = v.port
                it[transport] = v.transport
                it[username] = v.username
                it[authUsername] = v.authUsername
                it[password] = v.password
                it[fromUser] = v.fromUser
                it[fromDomain] = v.fromDomain
                it[contactUser] = v.contactUser
                it[outboundProxy] = v.outboundProxy
                it[matchHosts] = v.matchHosts
                it[codecs] = v.codecs
                it[dtmfMode] = v.dtmfMode
                it[mediaEncryption] = v.mediaEncryption
                it[sendPai] = v.sendPai
                it[trustIdInbound] = v.trustIdInbound
                it[qualifyFrequency] = v.qualifyFrequency
                it[enabled] = v.enabled
                it[notes] = v.notes
            } get SipTrunksTable.id
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun update(id: Int, req: SipTrunkRequest): SipTrunkDto {
        db.dbQuery {
            val existing = SipTrunksTable.selectAll().where { SipTrunksTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("SIP trunk not found")
            val v = validateTrunk(req, existingPassword = existing[SipTrunksTable.password])
            if (v.enabled) assertTransportEnabledInTx(v.transport)
            SipTrunksTable.selectAll().where { SipTrunksTable.name eq v.name }.firstOrNull()?.let {
                if (it[SipTrunksTable.id] != id) {
                    throw ApiException.Conflict("A SIP trunk named '${v.name}' already exists")
                }
            }
            SipTrunksTable.update({ SipTrunksTable.id eq id }) {
                it[name] = v.name
                it[providerPreset] = v.providerPreset
                it[authMode] = v.authMode
                it[host] = v.host
                it[port] = v.port
                it[transport] = v.transport
                it[username] = v.username
                it[authUsername] = v.authUsername
                it[password] = v.password
                it[fromUser] = v.fromUser
                it[fromDomain] = v.fromDomain
                it[contactUser] = v.contactUser
                it[outboundProxy] = v.outboundProxy
                it[matchHosts] = v.matchHosts
                it[codecs] = v.codecs
                it[dtmfMode] = v.dtmfMode
                it[mediaEncryption] = v.mediaEncryption
                it[sendPai] = v.sendPai
                it[trustIdInbound] = v.trustIdInbound
                it[qualifyFrequency] = v.qualifyFrequency
                it[enabled] = v.enabled
                it[notes] = v.notes
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            SipTrunksTable.selectAll().where { SipTrunksTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("SIP trunk not found")
            refs.assertNoReferences("SIP trunk", refs.referencesToTrunk(id))
            SipTrunksTable.deleteWhere { SipTrunksTable.id eq id }
        }
        configApply.markDirty()
    }

    private data class ValidatedTrunk(
        val name: String,
        val providerPreset: String,
        val authMode: String,
        val host: String,
        val port: Int,
        val transport: String,
        val username: String,
        val authUsername: String,
        val password: String,
        val fromUser: String,
        val fromDomain: String,
        val contactUser: String,
        val outboundProxy: String,
        val matchHosts: String,
        val codecs: String,
        val dtmfMode: String,
        val mediaEncryption: String,
        val sendPai: Boolean,
        val trustIdInbound: Boolean,
        val qualifyFrequency: Int,
        val enabled: Boolean,
        val notes: String,
    )

    private fun validateTrunk(req: SipTrunkRequest, existingPassword: String?): ValidatedTrunk {
        val name = AsteriskSanitizer.validateName(req.name)
        val preset = AsteriskSanitizer.validateMohClass(req.providerPreset.ifBlank { "generic" }, "providerPreset")
        val authMode = req.authMode.uppercase()
        if (authMode !in allowedAuthModes) throw ApiException.BadRequest("authMode must be REGISTRATION or IP_AUTH")
        val host = AsteriskSanitizer.validateHost(req.host)
        if (req.port !in 1..65535) throw ApiException.BadRequest("port must be between 1 and 65535")
        val transport = req.transport.lowercase()
        if (transport !in allowedTransports) throw ApiException.BadRequest("transport must be udp, tcp, or tls")
        val username = AsteriskSanitizer.validateUsername(req.username, "username", allowEmpty = authMode == "IP_AUTH")
        val authUsername = AsteriskSanitizer.validateUsername(req.authUsername, "authUsername", allowEmpty = true)
        val password = if (!req.password.isNullOrBlank()) {
            AsteriskSanitizer.validatePassword(req.password, "password")
        } else if (existingPassword != null) {
            existingPassword
        } else if (authMode == "REGISTRATION") {
            throw ApiException.BadRequest("password is required for REGISTRATION trunks")
        } else {
            ""
        }
        val fromUser = AsteriskSanitizer.validateUsername(req.fromUser, "fromUser", allowEmpty = true)
        val fromDomain = AsteriskSanitizer.validateHost(req.fromDomain, "fromDomain", allowEmpty = true)
        val contactUser = AsteriskSanitizer.validateUsername(req.contactUser, "contactUser", allowEmpty = true)
        val outboundProxy = AsteriskSanitizer.validateHostPort(req.outboundProxy, "outboundProxy", allowEmpty = true)
        val matchHosts = AsteriskSanitizer.validateMatchHosts(req.matchHosts)
        val codecs = AsteriskSanitizer.validateCodecList(req.codecs)
        val dtmfMode = req.dtmfMode.lowercase()
        if (dtmfMode !in allowedDtmf) throw ApiException.BadRequest("Unsupported dtmfMode")
        val mediaEncryption = req.mediaEncryption.lowercase()
        if (mediaEncryption !in allowedMediaEncryption) throw ApiException.BadRequest("Unsupported mediaEncryption (allowed: none, sdes)")
        if (req.qualifyFrequency !in 0..600) throw ApiException.BadRequest("qualifyFrequency must be between 0 and 600")
        val notes = AsteriskSanitizer.validateNotes(req.notes)

        return ValidatedTrunk(
            name = name,
            providerPreset = preset,
            authMode = authMode,
            host = host,
            port = req.port,
            transport = transport,
            username = username,
            authUsername = authUsername,
            password = password,
            fromUser = fromUser,
            fromDomain = fromDomain,
            contactUser = contactUser,
            outboundProxy = outboundProxy,
            matchHosts = matchHosts,
            codecs = codecs,
            dtmfMode = dtmfMode,
            mediaEncryption = mediaEncryption,
            sendPai = req.sendPai,
            trustIdInbound = req.trustIdInbound,
            qualifyFrequency = req.qualifyFrequency,
            enabled = req.enabled,
            notes = notes,
        )
    }

    suspend fun testConnection(req: TrunkTestRequest): TrunkTestResponse {
        val resolvedPassword = if (!req.password.isNullOrBlank()) {
            req.password
        } else if (req.existingTrunkId != null) {
            db.dbQuery {
                SipTrunksTable.selectAll().where { SipTrunksTable.id eq req.existingTrunkId }
                    .singleOrNull()?.get(SipTrunksTable.password)
                    ?: throw ApiException.NotFound("SIP trunk not found")
            }
        } else {
            ""
        }
        return connectionTester.test(req.copy(password = resolvedPassword))
    }

    private fun ResultRow.toMaskedDto(statusById: Map<Int, String>): SipTrunkDto {
        val id = this[SipTrunksTable.id]
        val hasPw = this[SipTrunksTable.password].isNotEmpty()
        return SipTrunkDto(
            id = id,
            name = this[SipTrunksTable.name],
            providerPreset = this[SipTrunksTable.providerPreset],
            authMode = this[SipTrunksTable.authMode],
            host = this[SipTrunksTable.host],
            port = this[SipTrunksTable.port],
            transport = this[SipTrunksTable.transport],
            username = this[SipTrunksTable.username],
            authUsername = this[SipTrunksTable.authUsername],
            password = "",
            hasPassword = hasPw,
            fromUser = this[SipTrunksTable.fromUser],
            fromDomain = this[SipTrunksTable.fromDomain],
            contactUser = this[SipTrunksTable.contactUser],
            outboundProxy = this[SipTrunksTable.outboundProxy],
            matchHosts = this[SipTrunksTable.matchHosts],
            codecs = this[SipTrunksTable.codecs],
            dtmfMode = this[SipTrunksTable.dtmfMode],
            mediaEncryption = this[SipTrunksTable.mediaEncryption],
            sendPai = this[SipTrunksTable.sendPai],
            trustIdInbound = this[SipTrunksTable.trustIdInbound],
            qualifyFrequency = this[SipTrunksTable.qualifyFrequency],
            enabled = this[SipTrunksTable.enabled],
            notes = this[SipTrunksTable.notes],
            registrationStatus = statusById[id] ?: "UNKNOWN",
        )
    }
}

class InboundRouteService(
    private val db: DatabaseFactory,
    private val json: Json,
    private val configApply: ConfigApplyService,
) {
    suspend fun list(): List<InboundRouteDto> = db.dbQuery {
        InboundRoutesTable.selectAll()
            .map { it.toDto() }
            .sortedWith(compareBy({ it.priority }, { it.id }))
    }

    suspend fun get(id: Int): InboundRouteDto = db.dbQuery {
        InboundRoutesTable.selectAll().where { InboundRoutesTable.id eq id }
            .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Inbound route not found")
    }

    suspend fun create(req: InboundRouteRequest): InboundRouteDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val didPattern = AsteriskSanitizer.validateDidPattern(req.didPattern)
        val cidFilter = AsteriskSanitizer.validateCidFilter(req.cidFilter)
        val cidPrefix = AsteriskSanitizer.validateCidPrefix(req.cidPrefix)
        val dest = validateDestination(req.destination)
        req.flow?.let { CallFlowValidator.validateStructure(it) }
        val id = db.dbQuery {
            if (req.trunkId != null && SipTrunksTable.selectAll().where { SipTrunksTable.id eq req.trunkId }.empty()) {
                throw ApiException.BadRequest("Referenced trunk does not exist")
            }
            assertDestinationTargetExists(dest, "destination")
            req.flow?.let { CallFlowValidator.validateReferencesInTx(it) }
            InboundRoutesTable.insert {
                it[InboundRoutesTable.name] = name
                it[trunkId] = req.trunkId
                it[InboundRoutesTable.didPattern] = didPattern
                it[InboundRoutesTable.cidFilter] = cidFilter
                it[InboundRoutesTable.cidPrefix] = cidPrefix
                it[priority] = req.priority
                it[destinationJson] = json.encodeToString(dest)
                it[flowJson] = req.flow?.let { flow -> json.encodeToString(flow) }
                it[enabled] = req.enabled
            } get InboundRoutesTable.id
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun update(id: Int, req: InboundRouteRequest): InboundRouteDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val didPattern = AsteriskSanitizer.validateDidPattern(req.didPattern)
        val cidFilter = AsteriskSanitizer.validateCidFilter(req.cidFilter)
        val cidPrefix = AsteriskSanitizer.validateCidPrefix(req.cidPrefix)
        val dest = validateDestination(req.destination)
        req.flow?.let { CallFlowValidator.validateStructure(it) }
        db.dbQuery {
            if (InboundRoutesTable.selectAll().where { InboundRoutesTable.id eq id }.empty()) {
                throw ApiException.NotFound("Inbound route not found")
            }
            if (req.trunkId != null && SipTrunksTable.selectAll().where { SipTrunksTable.id eq req.trunkId }.empty()) {
                throw ApiException.BadRequest("Referenced trunk does not exist")
            }
            assertDestinationTargetExists(dest, "destination")
            req.flow?.let { CallFlowValidator.validateReferencesInTx(it) }
            InboundRoutesTable.update({ InboundRoutesTable.id eq id }) {
                it[InboundRoutesTable.name] = name
                it[trunkId] = req.trunkId
                it[InboundRoutesTable.didPattern] = didPattern
                it[InboundRoutesTable.cidFilter] = cidFilter
                it[InboundRoutesTable.cidPrefix] = cidPrefix
                it[priority] = req.priority
                it[destinationJson] = json.encodeToString(dest)
                it[flowJson] = req.flow?.let { flow -> json.encodeToString(flow) }
                it[enabled] = req.enabled
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            val deleted = InboundRoutesTable.deleteWhere { InboundRoutesTable.id eq id }
            if (deleted == 0) throw ApiException.NotFound("Inbound route not found")
        }
        configApply.markDirty()
    }

    private fun ResultRow.toDto() = InboundRouteDto(
        id = this[InboundRoutesTable.id],
        name = this[InboundRoutesTable.name],
        trunkId = this[InboundRoutesTable.trunkId],
        didPattern = this[InboundRoutesTable.didPattern],
        cidFilter = this[InboundRoutesTable.cidFilter],
        cidPrefix = this[InboundRoutesTable.cidPrefix],
        priority = this[InboundRoutesTable.priority],
        destination = json.decodeFromString(this[InboundRoutesTable.destinationJson]),
        enabled = this[InboundRoutesTable.enabled],
        flow = this[InboundRoutesTable.flowJson]?.let { json.decodeFromString<CallFlowDefinition>(it) },
    )
}

class OutboundRouteService(
    private val db: DatabaseFactory,
    private val json: Json,
    private val configApply: ConfigApplyService,
) {
    suspend fun list(): List<OutboundRouteDto> = db.dbQuery {
        OutboundRoutesTable.selectAll()
            .map { it.toDto() }
            .sortedWith(compareBy({ it.priority }, { it.id }))
    }

    suspend fun get(id: Int): OutboundRouteDto = db.dbQuery {
        OutboundRoutesTable.selectAll().where { OutboundRoutesTable.id eq id }
            .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Outbound route not found")
    }

    suspend fun create(req: OutboundRouteRequest): OutboundRouteDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val pattern = AsteriskSanitizer.validateDialPattern(req.dialPattern)
        if (req.stripDigits !in 0..20) throw ApiException.BadRequest("stripDigits must be between 0 and 20")
        val prepend = AsteriskSanitizer.validateDigits(req.prependDigits, "prependDigits")
        val cidOverride = if (req.callerIdOverride.isBlank()) "" else AsteriskSanitizer.validateExternalNumber(req.callerIdOverride, "callerIdOverride")
        if (req.trunkIds.isEmpty()) throw ApiException.BadRequest("At least one trunkId is required")

        val id = db.dbQuery {
            validateTrunkIds(req.trunkIds)
            OutboundRoutesTable.insert {
                it[OutboundRoutesTable.name] = name
                it[dialPattern] = pattern
                it[stripDigits] = req.stripDigits
                it[prependDigits] = prepend
                it[callerIdOverride] = cidOverride
                it[trunkIdsJson] = json.encodeToString(req.trunkIds.distinct())
                it[priority] = req.priority
                it[enabled] = req.enabled
            } get OutboundRoutesTable.id
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun update(id: Int, req: OutboundRouteRequest): OutboundRouteDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val pattern = AsteriskSanitizer.validateDialPattern(req.dialPattern)
        if (req.stripDigits !in 0..20) throw ApiException.BadRequest("stripDigits must be between 0 and 20")
        val prepend = AsteriskSanitizer.validateDigits(req.prependDigits, "prependDigits")
        val cidOverride = if (req.callerIdOverride.isBlank()) "" else AsteriskSanitizer.validateExternalNumber(req.callerIdOverride, "callerIdOverride")
        if (req.trunkIds.isEmpty()) throw ApiException.BadRequest("At least one trunkId is required")

        db.dbQuery {
            if (OutboundRoutesTable.selectAll().where { OutboundRoutesTable.id eq id }.empty()) {
                throw ApiException.NotFound("Outbound route not found")
            }
            validateTrunkIds(req.trunkIds)
            OutboundRoutesTable.update({ OutboundRoutesTable.id eq id }) {
                it[OutboundRoutesTable.name] = name
                it[dialPattern] = pattern
                it[stripDigits] = req.stripDigits
                it[prependDigits] = prepend
                it[callerIdOverride] = cidOverride
                it[trunkIdsJson] = json.encodeToString(req.trunkIds.distinct())
                it[priority] = req.priority
                it[enabled] = req.enabled
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            val deleted = OutboundRoutesTable.deleteWhere { OutboundRoutesTable.id eq id }
            if (deleted == 0) throw ApiException.NotFound("Outbound route not found")
        }
        configApply.markDirty()
    }

    private fun validateTrunkIds(trunkIds: List<Int>) {
        val existing = SipTrunksTable.selectAll().map { it[SipTrunksTable.id] }.toSet()
        trunkIds.forEach { tid ->
            if (tid !in existing) throw ApiException.BadRequest("Trunk id $tid does not exist")
        }
    }

    private fun ResultRow.toDto() = OutboundRouteDto(
        id = this[OutboundRoutesTable.id],
        name = this[OutboundRoutesTable.name],
        dialPattern = this[OutboundRoutesTable.dialPattern],
        stripDigits = this[OutboundRoutesTable.stripDigits],
        prependDigits = this[OutboundRoutesTable.prependDigits],
        callerIdOverride = this[OutboundRoutesTable.callerIdOverride],
        trunkIds = json.decodeFromString(this[OutboundRoutesTable.trunkIdsJson]),
        priority = this[OutboundRoutesTable.priority],
        enabled = this[OutboundRoutesTable.enabled],
    )
}
