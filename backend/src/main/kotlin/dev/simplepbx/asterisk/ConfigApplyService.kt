package dev.simplepbx.asterisk

import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.AudioFilesTable
import dev.simplepbx.db.ConferencesTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.db.ExtensionsTable
import dev.simplepbx.db.HolidaysTable
import dev.simplepbx.db.InboundRoutesTable
import dev.simplepbx.db.IvrMenusTable
import dev.simplepbx.db.IvrOptionsTable
import dev.simplepbx.db.MohClassesTable
import dev.simplepbx.db.OutboundRoutesTable
import dev.simplepbx.db.QueueMembersTable
import dev.simplepbx.db.QueuesTable
import dev.simplepbx.db.RingGroupsTable
import dev.simplepbx.db.SipTrunksTable
import dev.simplepbx.db.SystemSettingsTable
import dev.simplepbx.db.TimeConditionsTable
import dev.simplepbx.db.TimeGroupsTable
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.AudioFileDto
import dev.simplepbx.domain.CallFlowDefinition
import dev.simplepbx.domain.CallFlowValidator
import dev.simplepbx.domain.ConferenceDto
import dev.simplepbx.domain.ConfigApplyResultDto
import dev.simplepbx.domain.ConfigPreviewDto
import dev.simplepbx.domain.ConfigStatusDto
import dev.simplepbx.domain.Destination
import dev.simplepbx.domain.DestinationType
import dev.simplepbx.domain.ExtensionDto
import dev.simplepbx.domain.GeneratedFileDto
import dev.simplepbx.domain.HolidayDto
import dev.simplepbx.domain.InboundRouteDto
import dev.simplepbx.domain.IvrMenuDto
import dev.simplepbx.domain.IvrOptionDto
import dev.simplepbx.domain.MohClassDto
import dev.simplepbx.domain.OutboundRouteDto
import dev.simplepbx.domain.QueueDto
import dev.simplepbx.domain.QueueMemberDto
import dev.simplepbx.domain.RingGroupDto
import dev.simplepbx.domain.SipTrunkDto
import dev.simplepbx.domain.SystemSettingsDto
import dev.simplepbx.domain.TimeConditionDto
import dev.simplepbx.domain.TimeGroupDto
import dev.simplepbx.domain.TimeRuleDto
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant

class ConfigApplyService(
    private val config: AppConfig,
    private val db: DatabaseFactory,
    private val ami: AmiGateway,
    private val json: Json,
) {
    private val logger = LoggerFactory.getLogger(ConfigApplyService::class.java)
    private val applyMutex = Mutex()

    @Volatile
    var onApplied: (() -> Unit)? = null

    private val reloadCommands = listOf(
        "module reload res_pjsip.so",
        "dialplan reload",
        "module reload app_queue.so",
        "module reload app_voicemail.so",
        "module reload app_confbridge.so",
        "moh reload",
        "module reload res_parking.so",
        "module reload res_rtp_asterisk.so",
    )

    suspend fun getStatus(): ConfigStatusDto = db.dbQuery {
        val row = SystemSettingsTable.selectAll().single()
        ConfigStatusDto(
            dirty = row[SystemSettingsTable.configDirty],
            lastAppliedAt = row[SystemSettingsTable.lastAppliedAt],
            autoApply = row[SystemSettingsTable.autoApply],
        )
    }

    suspend fun markDirty() {
        val autoApply = db.dbQuery {
            SystemSettingsTable.update({ SystemSettingsTable.id eq 1 }) {
                it[configDirty] = true
            }
            SystemSettingsTable.selectAll().single()[SystemSettingsTable.autoApply]
        }
        if (autoApply && ami.connected.value) {
            runCatching { applyConfig() }
                .onFailure { logger.warn("Auto-apply failed: {}", it.message) }
        }
    }

    suspend fun loadSnapshot(): PbxSnapshot = db.dbQuery {
        loadSnapshotInTx()
    }

    fun loadSnapshotFromDatabase(targetDb: Database): PbxSnapshot = transaction(targetDb) {
        loadSnapshotInTx()
    }

    private fun loadSnapshotInTx(): PbxSnapshot {
        val sRow = SystemSettingsTable.selectAll().single()
        val settings = SystemSettingsDto(
            sipUdpPort = sRow[SystemSettingsTable.sipUdpPort],
            sipTcpPort = sRow[SystemSettingsTable.sipTcpPort],
            sipTlsPort = sRow[SystemSettingsTable.sipTlsPort],
            sipUdpEnabled = sRow[SystemSettingsTable.sipUdpEnabled],
            sipTcpEnabled = sRow[SystemSettingsTable.sipTcpEnabled],
            sipTlsEnabled = sRow[SystemSettingsTable.sipTlsEnabled],
            rtpStart = sRow[SystemSettingsTable.rtpStart],
            rtpEnd = sRow[SystemSettingsTable.rtpEnd],
            localNets = sRow[SystemSettingsTable.localNets],
            externalIp = sRow[SystemSettingsTable.externalIp],
            stunServer = sRow[SystemSettingsTable.stunServer],
            pbxDomain = sRow[SystemSettingsTable.pbxDomain],
            autoApply = sRow[SystemSettingsTable.autoApply],
            configDirty = sRow[SystemSettingsTable.configDirty],
            lastAppliedAt = sRow[SystemSettingsTable.lastAppliedAt],
            timezone = sRow[SystemSettingsTable.timezone],
        )

        val trunks = SipTrunksTable.selectAll().map { row ->
            val pw = row[SipTrunksTable.password]
            SipTrunkDto(
                id = row[SipTrunksTable.id],
                name = row[SipTrunksTable.name],
                providerPreset = row[SipTrunksTable.providerPreset],
                authMode = row[SipTrunksTable.authMode],
                host = row[SipTrunksTable.host],
                port = row[SipTrunksTable.port],
                transport = row[SipTrunksTable.transport],
                username = row[SipTrunksTable.username],
                authUsername = row[SipTrunksTable.authUsername],
                password = pw,
                hasPassword = pw.isNotEmpty(),
                fromUser = row[SipTrunksTable.fromUser],
                fromDomain = row[SipTrunksTable.fromDomain],
                contactUser = row[SipTrunksTable.contactUser],
                outboundProxy = row[SipTrunksTable.outboundProxy],
                matchHosts = row[SipTrunksTable.matchHosts],
                codecs = row[SipTrunksTable.codecs],
                dtmfMode = row[SipTrunksTable.dtmfMode],
                mediaEncryption = row[SipTrunksTable.mediaEncryption],
                sendPai = row[SipTrunksTable.sendPai],
                trustIdInbound = row[SipTrunksTable.trustIdInbound],
                qualifyFrequency = row[SipTrunksTable.qualifyFrequency],
                enabled = row[SipTrunksTable.enabled],
                notes = row[SipTrunksTable.notes],
            )
        }

        val extensions = ExtensionsTable.selectAll().map { row ->
            val pw = row[ExtensionsTable.password]
            val vmPin = row[ExtensionsTable.voicemailPin]
            ExtensionDto(
                id = row[ExtensionsTable.id],
                number = row[ExtensionsTable.number],
                name = row[ExtensionsTable.name],
                callerIdName = row[ExtensionsTable.callerIdName],
                callerIdNumber = row[ExtensionsTable.callerIdNumber],
                password = pw,
                hasPassword = pw.isNotEmpty(),
                endpointType = row[ExtensionsTable.endpointType],
                codecs = row[ExtensionsTable.codecs],
                mediaEncryption = row[ExtensionsTable.mediaEncryption],
                maxContacts = row[ExtensionsTable.maxContacts],
                mobilePushMode = row[ExtensionsTable.mobilePushMode],
                ringTimeout = row[ExtensionsTable.ringTimeout],
                voicemailEnabled = row[ExtensionsTable.voicemailEnabled],
                voicemailPin = vmPin,
                hasVoicemailPin = vmPin.isNotEmpty(),
                voicemailEmail = row[ExtensionsTable.voicemailEmail],
                voicemailAttach = row[ExtensionsTable.voicemailAttach],
                dndEnabled = row[ExtensionsTable.dndEnabled],
                cfUnconditional = row[ExtensionsTable.cfUnconditionalJson]?.let { json.decodeFromString<Destination>(it) },
                cfBusy = row[ExtensionsTable.cfBusyJson]?.let { json.decodeFromString<Destination>(it) },
                cfNoAnswer = row[ExtensionsTable.cfNoAnswerJson]?.let { json.decodeFromString<Destination>(it) },
                pickupGroup = row[ExtensionsTable.pickupGroup],
                callGroup = row[ExtensionsTable.callGroup],
                enabled = row[ExtensionsTable.enabled],
                notes = row[ExtensionsTable.notes],
            )
        }

        val inboundRoutes = InboundRoutesTable.selectAll().map { row ->
            InboundRouteDto(
                id = row[InboundRoutesTable.id],
                name = row[InboundRoutesTable.name],
                trunkId = row[InboundRoutesTable.trunkId],
                didPattern = row[InboundRoutesTable.didPattern],
                cidFilter = row[InboundRoutesTable.cidFilter],
                cidPrefix = row[InboundRoutesTable.cidPrefix],
                priority = row[InboundRoutesTable.priority],
                destination = json.decodeFromString(row[InboundRoutesTable.destinationJson]),
                enabled = row[InboundRoutesTable.enabled],
                flow = row[InboundRoutesTable.flowJson]?.let { json.decodeFromString<CallFlowDefinition>(it) },
            )
        }

        val outboundRoutes = OutboundRoutesTable.selectAll().map { row ->
            OutboundRouteDto(
                id = row[OutboundRoutesTable.id],
                name = row[OutboundRoutesTable.name],
                dialPattern = row[OutboundRoutesTable.dialPattern],
                stripDigits = row[OutboundRoutesTable.stripDigits],
                prependDigits = row[OutboundRoutesTable.prependDigits],
                callerIdOverride = row[OutboundRoutesTable.callerIdOverride],
                trunkIds = json.decodeFromString(row[OutboundRoutesTable.trunkIdsJson]),
                priority = row[OutboundRoutesTable.priority],
                enabled = row[OutboundRoutesTable.enabled],
            )
        }

        val ringGroups = RingGroupsTable.selectAll().map { row ->
            RingGroupDto(
                id = row[RingGroupsTable.id],
                number = row[RingGroupsTable.number],
                name = row[RingGroupsTable.name],
                strategy = row[RingGroupsTable.strategy],
                memberExtensionIds = json.decodeFromString(row[RingGroupsTable.memberExtensionIdsJson]),
                ringTimeout = row[RingGroupsTable.ringTimeout],
                cidPrefix = row[RingGroupsTable.cidPrefix],
                mohClass = row[RingGroupsTable.mohClass],
                ringMusicMode = row[RingGroupsTable.ringMusicMode],
                connectingAudioId = row[RingGroupsTable.connectingAudioId],
                unavailableAudioId = row[RingGroupsTable.unavailableAudioId],
                voicemailSkipGreeting = row[RingGroupsTable.voicemailSkipGreeting],
                failoverDest = json.decodeFromString(row[RingGroupsTable.failoverDestJson]),
                enabled = row[RingGroupsTable.enabled],
            )
        }

        val optionsByIvr = IvrOptionsTable.selectAll().groupBy(
            keySelector = { it[IvrOptionsTable.ivrId] },
            valueTransform = {
                IvrOptionDto(
                    digit = it[IvrOptionsTable.digit],
                    destination = json.decodeFromString(it[IvrOptionsTable.destinationJson]),
                )
            },
        )
        val ivrs = IvrMenusTable.selectAll().map { row ->
            val id = row[IvrMenusTable.id]
            IvrMenuDto(
                id = id,
                number = row[IvrMenusTable.number],
                name = row[IvrMenusTable.name],
                greetingAudioId = row[IvrMenusTable.greetingAudioId],
                invalidAudioId = row[IvrMenusTable.invalidAudioId],
                timeoutAudioId = row[IvrMenusTable.timeoutAudioId],
                timeoutSeconds = row[IvrMenusTable.timeoutSeconds],
                maxRetries = row[IvrMenusTable.maxRetries],
                directDialExtensions = row[IvrMenusTable.directDialExtensions],
                invalidDest = json.decodeFromString(row[IvrMenusTable.invalidDestJson]),
                timeoutDest = json.decodeFromString(row[IvrMenusTable.timeoutDestJson]),
                options = optionsByIvr[id].orEmpty(),
                enabled = row[IvrMenusTable.enabled],
            )
        }

        val timeGroups = TimeGroupsTable.selectAll().map { row ->
            TimeGroupDto(
                id = row[TimeGroupsTable.id],
                name = row[TimeGroupsTable.name],
                rules = json.decodeFromString<List<TimeRuleDto>>(row[TimeGroupsTable.rulesJson]),
            )
        }

        val holidays = HolidaysTable.selectAll().map { row ->
            HolidayDto(
                id = row[HolidaysTable.id],
                name = row[HolidaysTable.name],
                date = row[HolidaysTable.date],
                recurring = row[HolidaysTable.recurring],
            )
        }

        val timeConditions = TimeConditionsTable.selectAll().map { row ->
            TimeConditionDto(
                id = row[TimeConditionsTable.id],
                name = row[TimeConditionsTable.name],
                timeGroupId = row[TimeConditionsTable.timeGroupId],
                useHolidays = row[TimeConditionsTable.useHolidays],
                manualOverride = row[TimeConditionsTable.manualOverride],
                matchDest = json.decodeFromString(row[TimeConditionsTable.matchDestJson]),
                noMatchDest = json.decodeFromString(row[TimeConditionsTable.noMatchDestJson]),
            )
        }

        val extMap = extensions.associateBy { it.id }
        val membersByQueue = QueueMembersTable.selectAll().groupBy(
            keySelector = { it[QueueMembersTable.queueId] },
            valueTransform = {
                val extId = it[QueueMembersTable.extensionId]
                val ext = extMap[extId]
                QueueMemberDto(
                    extensionId = extId,
                    extensionNumber = ext?.number,
                    extensionName = ext?.name,
                    penalty = it[QueueMembersTable.penalty],
                )
            },
        )
        val queues = QueuesTable.selectAll().map { row ->
            val id = row[QueuesTable.id]
            QueueDto(
                id = id,
                number = row[QueuesTable.number],
                name = row[QueuesTable.name],
                strategy = row[QueuesTable.strategy],
                mohClass = row[QueuesTable.mohClass],
                memberTimeout = row[QueuesTable.memberTimeout],
                wrapupTime = row[QueuesTable.wrapupTime],
                maxWaitSeconds = row[QueuesTable.maxWaitSeconds],
                announceFrequency = row[QueuesTable.announceFrequency],
                announcePosition = row[QueuesTable.announcePosition],
                joinEmpty = row[QueuesTable.joinEmpty],
                leaveWhenEmpty = row[QueuesTable.leaveWhenEmpty],
                failoverDest = json.decodeFromString(row[QueuesTable.failoverDestJson]),
                members = membersByQueue[id].orEmpty(),
                enabled = row[QueuesTable.enabled],
            )
        }

        val conferences = ConferencesTable.selectAll().map { row ->
            ConferenceDto(
                id = row[ConferencesTable.id],
                number = row[ConferencesTable.number],
                name = row[ConferencesTable.name],
                userPin = row[ConferencesTable.userPin],
                adminPin = row[ConferencesTable.adminPin],
                waitForAdmin = row[ConferencesTable.waitForAdmin],
                startMuted = row[ConferencesTable.startMuted],
                maxMembers = row[ConferencesTable.maxMembers],
                enabled = row[ConferencesTable.enabled],
            )
        }

        val audioFiles = AudioFilesTable.selectAll().map { row ->
            AudioFileDto(
                id = row[AudioFilesTable.id],
                name = row[AudioFilesTable.name],
                category = row[AudioFilesTable.category],
                mohClass = row[AudioFilesTable.mohClass],
                storageKey = row[AudioFilesTable.storageKey],
                originalFilename = row[AudioFilesTable.originalFilename],
                durationSeconds = row[AudioFilesTable.durationSeconds],
                sizeBytes = row[AudioFilesTable.sizeBytes],
                createdAt = row[AudioFilesTable.createdAt],
            )
        }

        val mohClasses = MohClassesTable.selectAll().map { row ->
            MohClassDto(
                id = row[MohClassesTable.id],
                name = row[MohClassesTable.name],
                mode = row[MohClassesTable.mode],
            )
        }

        return PbxSnapshot(
            settings = settings,
            trunks = trunks,
            extensions = extensions,
            inboundRoutes = inboundRoutes,
            outboundRoutes = outboundRoutes,
            ringGroups = ringGroups,
            ivrs = ivrs,
            timeGroups = timeGroups,
            holidays = holidays,
            timeConditions = timeConditions,
            queues = queues,
            conferences = conferences,
            audioFiles = audioFiles,
            mohClasses = mohClasses,
        )
    }

    /**
     * SEC-01: Re-validates every persisted field before generating/writing Asterisk config files (fail closed).
     * Shared with BackupService.restoreBackup() so tampered DB backups are rejected before swapping.
     */
    fun validateSnapshot(snapshot: PbxSnapshot) {
        val s = snapshot.settings
        if (s.sipUdpPort !in 1024..65535) throw ApiException.BadRequest("Invalid sipUdpPort in database")
        if (s.sipTcpPort !in 1024..65535) throw ApiException.BadRequest("Invalid sipTcpPort in database")
        if (s.sipTlsPort !in 1024..65535) throw ApiException.BadRequest("Invalid sipTlsPort in database")
        if (s.sipTcpEnabled && s.sipTlsEnabled && s.sipTcpPort == s.sipTlsPort) {
            throw ApiException.BadRequest("sipTcpPort and sipTlsPort cannot be the same in database")
        }
        val reservedTcpPorts = setOf(5038, 8088, 8089)
        if (s.sipTcpEnabled && s.sipTcpPort in reservedTcpPorts) {
            throw ApiException.BadRequest("Invalid reserved sipTcpPort in database")
        }
        if (s.sipTlsEnabled && s.sipTlsPort in reservedTcpPorts) {
            throw ApiException.BadRequest("Invalid reserved sipTlsPort in database")
        }
        if (s.rtpStart !in 1024..65534 || s.rtpEnd !in (s.rtpStart + 10)..65535) {
            throw ApiException.BadRequest("Invalid RTP port range in database")
        }
        AsteriskSanitizer.validateCidrList(s.localNets, "settings.localNets")
        AsteriskSanitizer.validateHost(s.externalIp, "settings.externalIp", allowEmpty = true)
        AsteriskSanitizer.validateHostPort(s.stunServer, "settings.stunServer", allowEmpty = true)
        AsteriskSanitizer.validateHost(s.pbxDomain, "settings.pbxDomain", allowEmpty = true)
        AsteriskSanitizer.validateTimezone(s.timezone)

        val allowedAuthModes = setOf("REGISTRATION", "IP_AUTH")
        val allowedTransports = setOf("udp", "tcp", "tls")
        val allowedDtmf = setOf("rfc4733", "auto", "info", "inband")
        val allowedMediaEncryption = setOf("none", "sdes")
        snapshot.trunks.forEach { t ->
            AsteriskSanitizer.validateName(t.name, "trunk.name")
            if (t.authMode !in allowedAuthModes) throw ApiException.BadRequest("Invalid trunk.authMode")
            AsteriskSanitizer.validateHost(t.host, "trunk.host")
            if (t.port !in 1..65535) throw ApiException.BadRequest("Invalid trunk.port")
            if (t.transport.lowercase() !in allowedTransports) throw ApiException.BadRequest("Invalid trunk.transport")
            if (t.enabled) {
                val transportEnabled = when (t.transport.lowercase()) {
                    "udp" -> s.sipUdpEnabled
                    "tcp" -> s.sipTcpEnabled
                    "tls" -> s.sipTlsEnabled
                    else -> false
                }
                if (!transportEnabled) {
                    throw ApiException.BadRequest("Enabled trunk '${t.name}' uses disabled SIP transport '${t.transport.uppercase()}'")
                }
            }
            AsteriskSanitizer.validateUsername(t.username, "trunk.username", allowEmpty = t.authMode == "IP_AUTH")
            AsteriskSanitizer.validateUsername(t.authUsername, "trunk.authUsername", allowEmpty = true)
            AsteriskSanitizer.validatePassword(t.password, "trunk.password", allowEmpty = t.authMode == "IP_AUTH")
            AsteriskSanitizer.validateUsername(t.fromUser, "trunk.fromUser", allowEmpty = true)
            AsteriskSanitizer.validateHost(t.fromDomain, "trunk.fromDomain", allowEmpty = true)
            AsteriskSanitizer.validateUsername(t.contactUser, "trunk.contactUser", allowEmpty = true)
            AsteriskSanitizer.validateHostPort(t.outboundProxy, "trunk.outboundProxy", allowEmpty = true)
            AsteriskSanitizer.validateMatchHosts(t.matchHosts, "trunk.matchHosts")
            AsteriskSanitizer.validateCodecList(t.codecs, "trunk.codecs")
            if (t.dtmfMode.lowercase() !in allowedDtmf) throw ApiException.BadRequest("Invalid trunk.dtmfMode")
            if (t.mediaEncryption.lowercase() !in allowedMediaEncryption) throw ApiException.BadRequest("Invalid trunk.mediaEncryption")
            if (t.qualifyFrequency !in 0..600) throw ApiException.BadRequest("Invalid trunk.qualifyFrequency")
        }

        val allowedExtTypes = setOf("SIP", "WEBRTC", "BOTH")
        snapshot.extensions.forEach { e ->
            AsteriskSanitizer.validateExtensionNumber(e.number, "extension.number")
            AsteriskSanitizer.validateName(e.name, "extension.name")
            AsteriskSanitizer.validateCallerIdName(e.callerIdName, "extension.callerIdName")
            if (e.callerIdNumber.isNotBlank()) AsteriskSanitizer.validateExternalNumber(e.callerIdNumber, "extension.callerIdNumber")
            AsteriskSanitizer.validatePassword(e.password, "extension.password")
            if (e.endpointType !in allowedExtTypes) throw ApiException.BadRequest("Invalid extension.endpointType")
            AsteriskSanitizer.validateCodecList(e.codecs, "extension.codecs")
            if (e.mediaEncryption.lowercase() !in allowedMediaEncryption) throw ApiException.BadRequest("Invalid extension.mediaEncryption")
            if (e.maxContacts !in 1..10) throw ApiException.BadRequest("Invalid extension.maxContacts")
            if (e.ringTimeout !in 5..120) throw ApiException.BadRequest("Invalid extension.ringTimeout")
            AsteriskSanitizer.validatePin(e.voicemailPin, "extension.voicemailPin")
            AsteriskSanitizer.validateEmail(e.voicemailEmail, "extension.voicemailEmail")
            AsteriskSanitizer.validateGroupList(e.pickupGroup, "extension.pickupGroup")
            AsteriskSanitizer.validateGroupList(e.callGroup, "extension.callGroup")
            listOfNotNull(e.cfUnconditional, e.cfBusy, e.cfNoAnswer).forEach { validateDest(it) }
        }

        snapshot.inboundRoutes.forEach { r ->
            AsteriskSanitizer.validateName(r.name, "inboundRoute.name")
            AsteriskSanitizer.validateDidPattern(r.didPattern, "inboundRoute.didPattern")
            AsteriskSanitizer.validateCidFilter(r.cidFilter, "inboundRoute.cidFilter")
            AsteriskSanitizer.validateCidPrefix(r.cidPrefix, "inboundRoute.cidPrefix")
            validateDest(r.destination)
            r.flow?.let { flow ->
                CallFlowValidator.validateStructure(flow)
                CallFlowValidator.validateReferencesAgainstSnapshot(flow, snapshot)
            }
        }

        snapshot.outboundRoutes.forEach { r ->
            AsteriskSanitizer.validateName(r.name, "outboundRoute.name")
            AsteriskSanitizer.validateDialPattern(r.dialPattern, "outboundRoute.dialPattern")
            if (r.stripDigits !in 0..20) throw ApiException.BadRequest("Invalid outboundRoute.stripDigits")
            AsteriskSanitizer.validateDigits(r.prependDigits, "outboundRoute.prependDigits")
            if (r.callerIdOverride.isNotBlank()) AsteriskSanitizer.validateExternalNumber(r.callerIdOverride, "outboundRoute.callerIdOverride")
        }

        val allowedRgStrategies = setOf("RING_ALL", "HUNT", "MEMORY_HUNT", "RANDOM")
        val allowedRingMusicModes = setOf("RINGBACK", "MOH")
        val audioById = snapshot.audioFiles.associateBy { it.id }
        snapshot.ringGroups.forEach { rg ->
            AsteriskSanitizer.validateExtensionNumber(rg.number, "ringGroup.number")
            AsteriskSanitizer.validateName(rg.name, "ringGroup.name")
            if (rg.strategy !in allowedRgStrategies) throw ApiException.BadRequest("Invalid ringGroup.strategy")
            AsteriskSanitizer.validateCidPrefix(rg.cidPrefix, "ringGroup.cidPrefix")
            AsteriskSanitizer.validateMohClass(rg.mohClass, "ringGroup.mohClass")
            if (rg.ringMusicMode !in allowedRingMusicModes) throw ApiException.BadRequest("Invalid ringGroup.ringMusicMode")
            rg.connectingAudioId?.let { audioId ->
                val audio = audioById[audioId] ?: throw ApiException.BadRequest("ringGroup.connectingAudioId references non-existent audio file id $audioId")
                if (audio.category != "ANNOUNCEMENT") throw ApiException.BadRequest("ringGroup.connectingAudioId must reference an ANNOUNCEMENT audio file")
            }
            rg.unavailableAudioId?.let { audioId ->
                val audio = audioById[audioId] ?: throw ApiException.BadRequest("ringGroup.unavailableAudioId references non-existent audio file id $audioId")
                if (audio.category != "ANNOUNCEMENT") throw ApiException.BadRequest("ringGroup.unavailableAudioId must reference an ANNOUNCEMENT audio file")
            }
            validateDest(rg.failoverDest)
        }

        snapshot.ivrs.forEach { ivr ->
            if (!ivr.number.isNullOrBlank()) AsteriskSanitizer.validateExtensionNumber(ivr.number, "ivr.number")
            AsteriskSanitizer.validateName(ivr.name, "ivr.name")
            if (ivr.timeoutSeconds !in 2..60) throw ApiException.BadRequest("Invalid ivr.timeoutSeconds")
            if (ivr.maxRetries !in 1..10) throw ApiException.BadRequest("Invalid ivr.maxRetries")
            validateDest(ivr.invalidDest)
            validateDest(ivr.timeoutDest)
            ivr.options.forEach {
                AsteriskSanitizer.validateIvrDigit(it.digit)
                validateDest(it.destination)
            }
        }

        snapshot.timeGroups.forEach { tg ->
            AsteriskSanitizer.validateName(tg.name, "timeGroup.name")
            tg.rules.forEach {
                AsteriskSanitizer.validateTimeHHMM(it.startTime, "timeRule.startTime")
                AsteriskSanitizer.validateTimeHHMM(it.endTime, "timeRule.endTime")
                AsteriskSanitizer.validateDaysOfWeek(it.daysOfWeek)
            }
        }

        snapshot.holidays.forEach { h ->
            AsteriskSanitizer.validateName(h.name, "holiday.name")
            AsteriskSanitizer.validateIsoDate(h.date, "holiday.date")
        }

        val allowedOverrides = setOf("AUTO", "FORCE_OPEN", "FORCE_CLOSED")
        snapshot.timeConditions.forEach { tc ->
            AsteriskSanitizer.validateName(tc.name, "timeCondition.name")
            if (tc.manualOverride !in allowedOverrides) throw ApiException.BadRequest("Invalid timeCondition.manualOverride")
            validateDest(tc.matchDest)
            validateDest(tc.noMatchDest)
        }

        val allowedQStrategies = setOf("ringall", "leastrecent", "fewestcalls", "random", "rrmemory", "linear")
        snapshot.queues.forEach { q ->
            AsteriskSanitizer.validateExtensionNumber(q.number, "queue.number")
            AsteriskSanitizer.validateName(q.name, "queue.name")
            if (q.strategy !in allowedQStrategies) throw ApiException.BadRequest("Invalid queue.strategy")
            AsteriskSanitizer.validateMohClass(q.mohClass, "queue.mohClass")
            validateDest(q.failoverDest)
        }

        snapshot.conferences.forEach { c ->
            AsteriskSanitizer.validateExtensionNumber(c.number, "conference.number")
            AsteriskSanitizer.validateName(c.name, "conference.name")
            AsteriskSanitizer.validatePin(c.userPin, "conference.userPin")
            AsteriskSanitizer.validatePin(c.adminPin, "conference.adminPin")
            if (c.maxMembers !in 2..500) throw ApiException.BadRequest("Invalid conference.maxMembers")
        }

        snapshot.audioFiles.forEach { a ->
            AsteriskSanitizer.validateName(a.name, "audio.name")
            AsteriskSanitizer.validateStorageKey(a.storageKey)
            AsteriskSanitizer.validateMohClass(a.mohClass, "audio.mohClass")
        }

        val allowedMohModes = setOf("files", "sort=alpha", "sort=random", "custom")
        snapshot.mohClasses.forEach { m ->
            AsteriskSanitizer.validateMohClass(m.name, "moh.name")
            if (m.mode !in allowedMohModes) throw ApiException.BadRequest("Invalid moh.mode")
        }
    }

    private fun validateDest(dest: Destination) {
        if (dest.type == DestinationType.EXTERNAL && !dest.value.isNullOrBlank()) {
            AsteriskSanitizer.validateExternalNumber(dest.value, "destination.value")
        }
    }

    /**
     * BUG-25 / SEC-12: Redact secrets in preview responses (export bundle retains full credentials).
     */
    suspend fun previewConfig(): ConfigPreviewDto {
        val snapshot = loadSnapshot()
        validateSnapshot(snapshot)
        val files = AsteriskConfigCompiler.compile(snapshot).map { file ->
            when (file.name) {
                "pjsip_simplepbx.conf" -> file.copy(
                    content = file.content.replace(Regex("(?m)^password=.*$"), "password=***REDACTED***"),
                )
                "voicemail_simplepbx.conf" -> file.copy(
                    content = file.content.replace(Regex("(?m)^(\\d+) => [^,]*,"), "$1 => ***,"),
                )
                else -> file
            }
        }
        return ConfigPreviewDto(files)
    }

    /**
     * BUG-14: Inspect reload outputs, track failures, and clear configDirty only when all reloads succeed.
     */
    suspend fun applyConfig(): ConfigApplyResultDto = applyMutex.withLock {
        val snapshot = loadSnapshot()
        validateSnapshot(snapshot)
        val files = AsteriskConfigCompiler.compile(snapshot)
        writeFilesAtomically(files)

        val reloaded = mutableListOf<String>()
        val failed = mutableListOf<String>()
        if (ami.connected.value) {
            for (cmd in reloadCommands) {
                runCatching {
                    val out = ami.sendCommand(cmd)
                    if (out.contains("Unable to load", ignoreCase = true) ||
                        out.contains("No such module", ignoreCase = true) ||
                        out.contains("Failed to reload", ignoreCase = true) ||
                        out.contains("error parsing", ignoreCase = true)
                    ) {
                        throw IllegalStateException(out.trim().take(200))
                    }
                    reloaded.add(cmd)
                }.onFailure {
                    logger.warn("Reload command '{}' failed: {}", cmd, it.message)
                    failed.add("$cmd: ${it.message}")
                }
            }
        } else {
            logger.info("Asterisk AMI not connected; wrote {} config files without reload", files.size)
        }

        val allOk = failed.isEmpty()
        val appliedAt = Instant.now().toString()
        if (allOk) {
            db.dbQuery {
                SystemSettingsTable.update({ SystemSettingsTable.id eq 1 }) {
                    it[configDirty] = false
                    it[lastAppliedAt] = appliedAt
                }
            }
        } else {
            logger.warn("Config apply had {} failed reload command(s); keeping configDirty=true", failed.size)
        }

        if (ami.connected.value) {
            onApplied?.invoke()
        }

        ConfigApplyResultDto(
            ok = allOk,
            appliedAt = appliedAt,
            reloadedModules = reloaded,
            filesWritten = files.map { it.name },
            failedCommands = failed,
        )
    }

    suspend fun exportTarGz(): ByteArray {
        val snapshot = loadSnapshot()
        validateSnapshot(snapshot)
        val files = AsteriskConfigCompiler.compile(snapshot)
        return withContext(Dispatchers.IO) {
            val baos = ByteArrayOutputStream()
            GzipCompressorOutputStream(baos).use { gzip ->
                TarArchiveOutputStream(gzip).use { tar ->
                    tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    files.forEach { file ->
                        addTarEntry(tar, "simplepbx/${file.name}", file.content.toByteArray(StandardCharsets.UTF_8))
                    }
                    addTarEntry(tar, "README-NATIVE.md", buildNativeReadme(files).toByteArray(StandardCharsets.UTF_8))
                }
            }
            baos.toByteArray()
        }
    }

    /**
     * BUG-31: Write files atomically with POSIX 0660 permissions and clean up .tmp on failure.
     */
    private suspend fun writeFilesAtomically(files: List<GeneratedFileDto>) = withContext(Dispatchers.IO) {
        Files.createDirectories(config.asteriskConfDir)
        files.forEach { file ->
            val target = config.asteriskConfDir.resolve(file.name).normalize()
            val tmp = config.asteriskConfDir.resolve(".${file.name}.tmp")
            try {
                Files.writeString(tmp, file.content, StandardCharsets.UTF_8)
                runCatching {
                    Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-rw----"))
                }
                try {
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (e: Exception) {
                runCatching { Files.deleteIfExists(tmp) }
                throw e
            }
        }
    }

    private fun addTarEntry(tar: TarArchiveOutputStream, name: String, content: ByteArray) {
        val entry = TarArchiveEntry(name)
        entry.size = content.size.toLong()
        entry.mode = 0b110_100_000 // 0640
        tar.putArchiveEntry(entry)
        tar.write(content)
        tar.closeArchiveEntry()
    }

    private fun buildNativeReadme(files: List<GeneratedFileDto>): String = buildString {
        appendLine("# SimplePBX Native Asterisk Configuration Export")
        appendLine()
        appendLine("Copy the `simplepbx/` directory into `/etc/asterisk/simplepbx/` on your Linux Asterisk 20/22 host.")
        appendLine("Ensure the files are readable by the `asterisk` user (`chown -R asterisk:asterisk /etc/asterisk/simplepbx`).")
        appendLine()
        appendLine("Add the following `#include` directives to your base `/etc/asterisk/*.conf` files:")
        appendLine()
        files.forEach { file ->
            val base = file.name.replace("_simplepbx.conf", ".conf")
            appendLine("- `/etc/asterisk/$base`: `#include simplepbx/${file.name}`")
        }
        appendLine()
        appendLine("Then run `asterisk -rx 'core reload'` and verify with `asterisk -rx 'pjsip show endpoints'`.")
    }
}
