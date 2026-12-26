package dev.simplepbx.asterisk

import dev.simplepbx.db.CdrRecordsTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.db.ExtensionsTable
import dev.simplepbx.db.SipTrunksTable
import dev.simplepbx.db.SystemSettingsTable
import dev.simplepbx.domain.ActiveCallDto
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.LiveConferenceDto
import dev.simplepbx.domain.LiveConferenceMemberDto
import dev.simplepbx.domain.LiveEndpointDto
import dev.simplepbx.domain.LiveQueueDto
import dev.simplepbx.domain.LiveQueueMemberDto
import dev.simplepbx.domain.LiveStateDto
import dev.simplepbx.domain.LiveTrunkDto
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.slf4j.LoggerFactory
import java.io.Closeable
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

class LiveStateService(
    private val ami: AmiGateway,
    private val db: DatabaseFactory,
    private val json: Json,
) : Closeable {
    private val logger = LoggerFactory.getLogger(LiveStateService::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val rawEndpointState = ConcurrentHashMap<String, EndpointStatus>()
    private val rawTrunkState = ConcurrentHashMap<Int, String>()
    private val activeChannels = ConcurrentHashMap<String, ActiveCallDto>()
    private val queuesMap = ConcurrentHashMap<String, MutableQueueState>()
    private val conferencesMap = ConcurrentHashMap<String, ConcurrentHashMap<String, LiveConferenceMemberDto>>()

    // Dedicated bounded CDR channel so CDR persistence is never dropped by slow UI WebSocket consumers (BUG-32)
    private val cdrChannel = Channel<AmiMessage>(capacity = 1024)

    @Volatile
    private var regRefreshJob: Job? = null

    @Volatile
    private var postApplyRefreshJob: Job? = null

    private val _state = MutableStateFlow(emptyState())
    val state: StateFlow<LiveStateDto> = _state.asStateFlow()

    // DROP_OLDEST prevents slow browsers from stalling live updates (BUG-32)
    private val _wsEvents = MutableSharedFlow<String>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val wsEvents: SharedFlow<String> = _wsEvents.asSharedFlow()

    private data class EndpointStatus(
        val deviceState: String = "Unavailable",
        val online: Boolean = false,
        val contactAddress: String = "",
    )

    private data class MutableQueueState(
        val queueName: String,
        var callsWaiting: Int = 0,
        var holdTime: Int = 0,
        var completed: Int = 0,
        var abandoned: Int = 0,
        val members: ConcurrentHashMap<String, LiveQueueMemberDto> = ConcurrentHashMap(),
    )

    fun start() {
        scope.launch {
            for (cdrMsg in cdrChannel) {
                runCatching { persistCdr(cdrMsg) }
                    .onFailure { logger.warn("Failed to persist CDR: {}", it.message) }
            }
        }

        scope.launch {
            ami.connected.collect { isConnected ->
                if (isConnected) {
                    runCatching { syncInitialState() }
                        .onFailure { logger.warn("Initial AMI state sync failed: {}", it.message) }
                } else {
                    rawEndpointState.clear()
                    rawTrunkState.clear()
                    activeChannels.clear()
                    queuesMap.clear()
                    conferencesMap.clear()
                    publishSnapshot("ami_status", buildJsonObject { put("connected", false) })
                }
            }
        }

        scope.launch {
            ami.events.collect { event ->
                if (event.event == "Cdr") {
                    cdrChannel.trySend(event)
                } else {
                    runCatching { handleAmiEvent(event) }
                        .onFailure { logger.debug("Failed to process AMI event {}: {}", event.event, it.message) }
                }
            }
        }
    }

    suspend fun refreshSnapshot(queryAmi: Boolean = false): LiveStateDto {
        if (queryAmi && ami.connected.value) {
            runCatching { refreshTrunkRegistrations() }
                .onFailure { logger.debug("On-demand trunk registration refresh failed: {}", it.message) }
        }
        return rebuildSnapshot()
    }

    fun onConfigApplied() {
        postApplyRefreshJob?.cancel()
        postApplyRefreshJob = scope.launch {
            for (waitMs in listOf(300L, 1_500L, 4_000L)) {
                delay(waitMs)
                if (!ami.connected.value) break
                runCatching {
                    refreshFromAsterisk()
                    val snap = rebuildSnapshot()
                    emitEnvelope("trunk_update", json.encodeToJsonElement(snap.trunks))
                    emitEnvelope("endpoint_update", json.encodeToJsonElement(snap.endpoints))
                }.onFailure { logger.debug("Post-apply live state refresh failed: {}", it.message) }
            }
        }
    }

    private suspend fun refreshFromAsterisk() {
        val endpoints = runCatching { ami.sendListAction("PJSIPShowEndpoints") }
            .onFailure { logger.debug("PJSIPShowEndpoints refresh skipped: {}", it.message) }
            .getOrDefault(emptyList())
        if (endpoints.isNotEmpty()) {
            rawEndpointState.clear()
            endpoints.forEach { msg ->
                if (!msg.event.equals("EndpointList", ignoreCase = true)) return@forEach
                val objectName = msg.get("ObjectName") ?: return@forEach
                val devState = msg.get("DeviceState") ?: "Unavailable"
                val online = !devState.equals("Unavailable", ignoreCase = true) &&
                    !devState.equals("Unknown", ignoreCase = true) &&
                    !devState.equals("Invalid", ignoreCase = true)
                rawEndpointState[objectName] = EndpointStatus(
                    deviceState = devState,
                    online = online,
                    contactAddress = msg.get("Contacts").orEmpty(),
                )
            }
        }
        refreshTrunkRegistrations()
    }

    /**
     * BUG-05: Guard each sendListAction individually because Asterisk 22 returns Response: Error when a list is empty.
     * Always emit state_sync at the end!
     */
    private suspend fun syncInitialState() {
        val endpoints = runCatching { ami.sendListAction("PJSIPShowEndpoints") }
            .onFailure { logger.debug("PJSIPShowEndpoints sync skipped: {}", it.message) }
            .getOrDefault(emptyList())
        rawEndpointState.clear()
        endpoints.forEach { msg ->
            if (!msg.event.equals("EndpointList", ignoreCase = true)) return@forEach
            val objectName = msg.get("ObjectName") ?: return@forEach
            val devState = msg.get("DeviceState") ?: "Unavailable"
            val online = !devState.equals("Unavailable", ignoreCase = true) &&
                !devState.equals("Unknown", ignoreCase = true) &&
                !devState.equals("Invalid", ignoreCase = true)
            rawEndpointState[objectName] = EndpointStatus(
                deviceState = devState,
                online = online,
                contactAddress = msg.get("Contacts").orEmpty(),
            )
        }

        refreshTrunkRegistrations()

        val channels = runCatching { ami.sendListAction("CoreShowChannels") }
            .onFailure { logger.debug("CoreShowChannels sync skipped: {}", it.message) }
            .getOrDefault(emptyList())
        activeChannels.clear()
        channels.forEach { msg ->
            if (!msg.event.equals("CoreShowChannel", ignoreCase = true)) return@forEach
            val channel = msg.get("Channel") ?: return@forEach
            activeChannels[channel] = ActiveCallDto(
                channel = channel,
                uniqueId = msg.get("Uniqueid").orEmpty(),
                callerIdNum = msg.get("CallerIDNum").orEmpty(),
                callerIdName = msg.get("CallerIDName").orEmpty(),
                connectedLineNum = msg.get("ConnectedLineNum").orEmpty(),
                extension = msg.get("Exten").orEmpty(),
                context = msg.get("Context").orEmpty(),
                state = msg.get("ChannelStateDesc").orEmpty(),
                startedAt = Instant.now().toString(),
                durationSeconds = parseDuration(msg.get("Duration")),
            )
        }

        val queueMsgs = runCatching { ami.sendListAction("QueueStatus") }
            .onFailure { logger.debug("QueueStatus sync skipped: {}", it.message) }
            .getOrDefault(emptyList())
        queuesMap.clear()
        queueMsgs.forEach { msg ->
            val ev = msg.event ?: return@forEach
            if (ev.equals("QueueParams", ignoreCase = true) ||
                ev.equals("QueueMember", ignoreCase = true) ||
                ev.equals("QueueEntry", ignoreCase = true)
            ) {
                applyQueueEvent(msg)
            }
        }

        val confMsgs = runCatching { ami.sendListAction("ConfbridgeList") }
            .onFailure { logger.debug("ConfbridgeList sync skipped: {}", it.message) }
            .getOrDefault(emptyList())
        conferencesMap.clear()
        confMsgs.forEach { msg ->
            if (msg.event.equals("ConfbridgeList", ignoreCase = true)) {
                applyConfListEvent(msg)
            }
        }

        publishSnapshot("state_sync", json.encodeToJsonElement(rebuildSnapshot()))
    }

    /**
     * BUG-12: Query PJSIPShowRegistrationsOutbound, filtering strictly to OutboundRegistrationDetail
     * so companion AuthDetail frames never overwrite Registered status with Unknown.
     */
    private suspend fun refreshTrunkRegistrations() {
        val regs = runCatching { ami.sendListAction("PJSIPShowRegistrationsOutbound") }
            .onFailure { logger.debug("PJSIPShowRegistrationsOutbound sync skipped: {}", it.message) }
            .getOrDefault(emptyList())
        if (regs.isEmpty()) return

        val trunkLookup = db.dbQuery {
            SipTrunksTable.selectAll().map {
                Triple(it[SipTrunksTable.id], it[SipTrunksTable.username], it[SipTrunksTable.fromDomain].ifBlank { it[SipTrunksTable.host] })
            }
        }
        val validIds = trunkLookup.map { it.first }.toSet()
        rawTrunkState.keys.retainAll(validIds)
        parseOutboundRegistrations(regs, trunkLookup).forEach { (trunkId, status) ->
            rawTrunkState[trunkId] = status
        }
    }

    internal companion object {
        fun extractSipUsername(raw: String): String =
            raw.trim()
                .removePrefix("sips:")
                .removePrefix("sip:")
                .substringBefore('@')
                .substringBefore(';')
                .trim()

        fun parseOutboundRegistrations(
            messages: List<AmiMessage>,
            trunkLookup: List<Triple<Int, String, String>>,
        ): Map<Int, String> {
            val result = mutableMapOf<Int, String>()
            messages.forEach { msg ->
                if (!msg.event.equals("OutboundRegistrationDetail", ignoreCase = true)) return@forEach
                val objectName = msg.get("ObjectName").orEmpty()
                val clientUri = msg.get("ClientUri").orEmpty()
                val status = msg.get("Status")?.takeIf { it.isNotBlank() } ?: "Unknown"
                val trunkId = extractTrunkId(objectName)
                    ?: trunkLookup.firstOrNull { (_, user, domain) ->
                        user.isNotBlank() && clientUri.contains("$user@$domain", ignoreCase = true)
                    }?.first
                if (trunkId != null) {
                    result[trunkId] = status
                }
            }
            return result
        }

        private fun extractTrunkId(name: String): Int? =
            Regex("^trunk-(\\d+)").find(name)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun scheduleThrottledRegRefresh() {
        if (regRefreshJob?.isActive == true) return
        regRefreshJob = scope.launch {
            delay(500L)
            refreshTrunkRegistrations()
            publishSnapshot("trunk_update", json.encodeToJsonElement(rebuildSnapshot().trunks))
        }
    }

    private suspend fun handleAmiEvent(msg: AmiMessage) {
        when (msg.event) {
            "ContactStatus" -> {
                val aor = msg.get("AOR") ?: return
                // Supports both new `[100]` / `[100-webrtc]` AOR names and legacy `[100-aor]`
                val endpointName = aor.removeSuffix("-aor")
                val status = msg.get("ContactStatus").orEmpty()
                val online = status.equals("Reachable", ignoreCase = true) ||
                    status.equals("Created", ignoreCase = true) ||
                    status.equals("NonQualified", ignoreCase = true)
                val uri = msg.get("URI").orEmpty()
                if (endpointName.startsWith("trunk-")) {
                    // BUG-12: Do not overwrite Rejected/Failed/Unregistered status on REGISTRATION trunks
                    extractTrunkId(endpointName)?.let { trunkId ->
                        val authMode = db.dbQuery {
                            SipTrunksTable.selectAll().firstOrNull { it[SipTrunksTable.id] == trunkId }
                                ?.get(SipTrunksTable.authMode)
                        }
                        if (authMode == "IP_AUTH") {
                            rawTrunkState[trunkId] = if (online) "Reachable" else status
                        }
                    }
                } else {
                    val prev = rawEndpointState[endpointName]
                    rawEndpointState[endpointName] = EndpointStatus(
                        deviceState = if (online) (prev?.deviceState?.takeUnless { it == "Unavailable" } ?: "Not in use") else "Unavailable",
                        online = online,
                        contactAddress = uri,
                    )
                }
                publishSnapshot("endpoint_update", json.encodeToJsonElement(rebuildSnapshot().endpoints))
            }

            "DeviceStateChange" -> {
                val device = msg.get("Device") ?: return
                if (!device.startsWith("PJSIP/")) return
                val ep = device.removePrefix("PJSIP/")
                val stateStr = msg.get("State") ?: "UNKNOWN"
                val online = !stateStr.equals("UNAVAILABLE", ignoreCase = true) &&
                    !stateStr.equals("INVALID", ignoreCase = true) &&
                    !stateStr.equals("UNKNOWN", ignoreCase = true)
                if (ep.startsWith("trunk-")) {
                    extractTrunkId(ep)?.let { trunkId ->
                        if (rawTrunkState[trunkId].isNullOrBlank()) {
                            rawTrunkState[trunkId] = stateStr
                        }
                    }
                } else {
                    val prev = rawEndpointState[ep]
                    rawEndpointState[ep] = EndpointStatus(
                        deviceState = stateStr,
                        online = online,
                        contactAddress = prev?.contactAddress.orEmpty(),
                    )
                }
                publishSnapshot("endpoint_update", json.encodeToJsonElement(rebuildSnapshot().endpoints))
            }

            "Registry" -> {
                // Immediately reflect matching status if present, then re-query authoritative OutboundRegistrationDetail list
                val status = msg.get("Status")?.takeIf { it.isNotBlank() }
                val regName = msg.get("RegistrationName").orEmpty()
                val username = extractSipUsername(msg.get("Username").orEmpty())
                val clientUri = msg.get("ClientUri").orEmpty()
                if (status != null) {
                    val directId = extractTrunkId(regName) ?: db.dbQuery {
                        SipTrunksTable.selectAll().firstOrNull { row ->
                            val u = row[SipTrunksTable.username]
                            val d = row[SipTrunksTable.fromDomain].ifBlank { row[SipTrunksTable.host] }
                            (username.isNotBlank() && u.equals(username, ignoreCase = true)) ||
                                (u.isNotBlank() && clientUri.contains("$u@$d", ignoreCase = true))
                        }?.get(SipTrunksTable.id)
                    }
                    if (directId != null) {
                        rawTrunkState[directId] = status
                        publishSnapshot("trunk_update", json.encodeToJsonElement(rebuildSnapshot().trunks))
                    }
                }
                scheduleThrottledRegRefresh()
            }

            "Newchannel" -> {
                val channel = msg.get("Channel") ?: return
                activeChannels[channel] = ActiveCallDto(
                    channel = channel,
                    uniqueId = msg.get("Uniqueid").orEmpty(),
                    callerIdNum = msg.get("CallerIDNum").orEmpty(),
                    callerIdName = msg.get("CallerIDName").orEmpty(),
                    connectedLineNum = msg.get("ConnectedLineNum").orEmpty(),
                    extension = msg.get("Exten").orEmpty(),
                    context = msg.get("Context").orEmpty(),
                    state = msg.get("ChannelStateDesc").orEmpty(),
                    startedAt = Instant.now().toString(),
                    durationSeconds = 0,
                )
                publishSnapshot("calls_update", json.encodeToJsonElement(activeChannels.values.toList()))
            }

            "Newstate" -> {
                val channel = msg.get("Channel") ?: return
                val existing = activeChannels[channel]
                if (existing != null) {
                    activeChannels[channel] = existing.copy(
                        callerIdNum = msg.get("CallerIDNum")?.takeIf { it.isNotBlank() } ?: existing.callerIdNum,
                        callerIdName = msg.get("CallerIDName")?.takeIf { it.isNotBlank() } ?: existing.callerIdName,
                        connectedLineNum = msg.get("ConnectedLineNum")?.takeIf { it.isNotBlank() } ?: existing.connectedLineNum,
                        state = msg.get("ChannelStateDesc") ?: existing.state,
                    )
                    publishSnapshot("calls_update", json.encodeToJsonElement(activeChannels.values.toList()))
                }
            }

            "Hangup" -> {
                val channel = msg.get("Channel") ?: return
                if (activeChannels.remove(channel) != null) {
                    publishSnapshot("calls_update", json.encodeToJsonElement(activeChannels.values.toList()))
                }
            }

            "QueueParams", "QueueMember", "QueueMemberStatus", "QueueMemberPause",
            "QueueCallerJoin", "QueueCallerLeave" -> {
                applyQueueEvent(msg)
                publishSnapshot("queues_update", json.encodeToJsonElement(buildLiveQueues()))
            }

            "ConfbridgeJoin", "ConfbridgeLeave", "ConfbridgeMute", "ConfbridgeUnmute", "ConfbridgeTalking" -> {
                applyConfLiveEvent(msg)
                publishSnapshot("conferences_update", json.encodeToJsonElement(buildLiveConferences()))
            }
        }
    }

    private fun applyQueueEvent(msg: AmiMessage) {
        val queueName = msg.get("Queue") ?: return
        val q = queuesMap.computeIfAbsent(queueName) { MutableQueueState(queueName) }
        when (msg.event) {
            "QueueParams" -> {
                q.callsWaiting = msg.get("Calls")?.toIntOrNull() ?: q.callsWaiting
                q.holdTime = msg.get("Holdtime")?.toIntOrNull() ?: q.holdTime
                q.completed = msg.get("Completed")?.toIntOrNull() ?: q.completed
                q.abandoned = msg.get("Abandoned")?.toIntOrNull() ?: q.abandoned
            }
            "QueueMember", "QueueMemberStatus", "QueueMemberPause" -> {
                val location = msg.get("Location") ?: msg.get("Interface") ?: return
                q.members[location] = LiveQueueMemberDto(
                    name = msg.get("Name") ?: msg.get("MemberName") ?: location,
                    location = location,
                    membership = msg.get("Membership") ?: "static",
                    status = msg.get("Status") ?: "0",
                    paused = msg.get("Paused") == "1",
                    callsTaken = msg.get("CallsTaken")?.toIntOrNull() ?: 0,
                )
            }
            "QueueCallerJoin" -> q.callsWaiting = msg.get("Count")?.toIntOrNull() ?: (q.callsWaiting + 1)
            "QueueCallerLeave" -> q.callsWaiting = msg.get("Count")?.toIntOrNull() ?: (q.callsWaiting - 1).coerceAtLeast(0)
        }
    }

    private fun applyConfListEvent(msg: AmiMessage) {
        if (!msg.event.equals("ConfbridgeList", ignoreCase = true)) return
        val conf = msg.get("Conference") ?: return
        val channel = msg.get("Channel") ?: return
        val members = conferencesMap.computeIfAbsent(conf) { ConcurrentHashMap() }
        members[channel] = LiveConferenceMemberDto(
            channel = channel,
            callerIdNum = msg.get("CallerIDNum").orEmpty(),
            callerIdName = msg.get("CallerIDName").orEmpty(),
            muted = msg.get("Muted").equals("Yes", ignoreCase = true),
            admin = msg.get("Admin").equals("Yes", ignoreCase = true),
            talking = msg.get("Talking").equals("Yes", ignoreCase = true),
        )
    }

    private fun applyConfLiveEvent(msg: AmiMessage) {
        val conf = msg.get("Conference") ?: return
        val channel = msg.get("Channel") ?: return
        val members = conferencesMap.computeIfAbsent(conf) { ConcurrentHashMap() }
        when (msg.event) {
            "ConfbridgeJoin" -> {
                members[channel] = LiveConferenceMemberDto(
                    channel = channel,
                    callerIdNum = msg.get("CallerIDNum").orEmpty(),
                    callerIdName = msg.get("CallerIDName").orEmpty(),
                    muted = msg.get("Muted").equals("Yes", ignoreCase = true),
                    admin = msg.get("Admin").equals("Yes", ignoreCase = true),
                    talking = false,
                )
            }
            "ConfbridgeLeave" -> {
                members.remove(channel)
                if (members.isEmpty()) conferencesMap.remove(conf)
            }
            "ConfbridgeMute" -> members[channel]?.let { members[channel] = it.copy(muted = true) }
            "ConfbridgeUnmute" -> members[channel]?.let { members[channel] = it.copy(muted = false) }
            "ConfbridgeTalking" -> members[channel]?.let {
                members[channel] = it.copy(talking = msg.get("TalkingStatus").equals("on", ignoreCase = true))
            }
        }
    }

    private suspend fun persistCdr(msg: AmiMessage) {
        val uniqueId = msg.get("UniqueID") ?: msg.get("Uniqueid") ?: return
        val startTime = msg.get("StartTime")?.takeIf { it.isNotBlank() } ?: Instant.now().toString()
        val userfield = msg.get("UserField") ?: msg.get("Userfield") ?: ""
        val parsed = AmiProtocol.parseCdrDirection(userfield)

        db.dbQuery {
            CdrRecordsTable.insertIgnore {
                it[CdrRecordsTable.uniqueId] = uniqueId
                it[CdrRecordsTable.startTime] = startTime
                it[CdrRecordsTable.answerTime] = msg.get("AnswerTime")?.takeIf { s -> s.isNotBlank() }
                it[CdrRecordsTable.endTime] = msg.get("EndTime")?.takeIf { s -> s.isNotBlank() }
                it[CdrRecordsTable.src] = msg.get("Source") ?: msg.get("CallerID").orEmpty()
                it[CdrRecordsTable.dst] = msg.get("Destination").orEmpty()
                it[CdrRecordsTable.direction] = parsed.direction
                it[CdrRecordsTable.disposition] = msg.get("Disposition").orEmpty()
                it[CdrRecordsTable.durationSeconds] = msg.get("Duration")?.toIntOrNull() ?: 0
                it[CdrRecordsTable.billsec] = msg.get("BillableSeconds")?.toIntOrNull() ?: 0
                it[CdrRecordsTable.trunkName] = parsed.trunkName
                it[CdrRecordsTable.userfield] = userfield
            }
        }
        emitEnvelope("cdr_new", buildJsonObject {
            put("uniqueId", uniqueId)
            put("direction", parsed.direction)
            put("disposition", msg.get("Disposition").orEmpty())
        })
    }

    /**
     * BUG-54: Filter disabled extensions and include endpointType in LiveEndpointDto.
     */
    private suspend fun rebuildSnapshot(): LiveStateDto {
        val (extensions, trunks, configDirty) = db.dbQuery {
            val exts = ExtensionsTable.selectAll()
                .filter { it[ExtensionsTable.enabled] }
                .map { it[ExtensionsTable.number] to it[ExtensionsTable.endpointType] }
            val trks = SipTrunksTable.selectAll().map {
                listOf(it[SipTrunksTable.id], it[SipTrunksTable.name], it[SipTrunksTable.authMode], it[SipTrunksTable.enabled])
            }
            val dirty = SystemSettingsTable.selectAll().singleOrNull()?.get(SystemSettingsTable.configDirty) ?: false
            Triple(exts, trks, dirty)
        }

        val endpointDtos = extensions.sortedBy { it.first }.map { (num, epType) ->
            val sipStatus = rawEndpointState[num]
            val webrtcStatus = rawEndpointState["$num-webrtc"]
            val sipOnline = when (epType) {
                "SIP", "BOTH" -> sipStatus?.online ?: false
                else -> false
            }
            val webrtcOnline = when (epType) {
                "WEBRTC" -> sipStatus?.online ?: false
                "BOTH" -> webrtcStatus?.online ?: false
                else -> false
            }
            val anyOnline = sipOnline || webrtcOnline
            val statusLabel = when {
                !ami.connected.value -> "UNKNOWN"
                anyOnline -> "ONLINE"
                else -> "OFFLINE"
            }
            val deviceState = when {
                sipStatus?.online == true -> sipStatus.deviceState
                webrtcStatus?.online == true -> webrtcStatus.deviceState
                else -> sipStatus?.deviceState ?: webrtcStatus?.deviceState ?: "Unavailable"
            }
            val contact = sipStatus?.contactAddress?.takeIf { it.isNotBlank() }
                ?: webrtcStatus?.contactAddress.orEmpty()
            LiveEndpointDto(
                number = num,
                endpointType = epType,
                status = statusLabel,
                sipOnline = sipOnline,
                webrtcOnline = webrtcOnline,
                deviceState = deviceState,
                contactAddress = contact,
            )
        }

        val trunkDtos = trunks.sortedBy { it[0] as Int }.map { row ->
            val id = row[0] as Int
            val name = row[1] as String
            val authMode = row[2] as String
            val enabled = row[3] as Boolean
            val status = when {
                !enabled -> "DISABLED"
                !ami.connected.value -> "UNKNOWN"
                rawTrunkState[id] != null -> rawTrunkState[id]!!
                configDirty -> "PENDING"
                authMode == "IP_AUTH" -> "READY"
                else -> "REGISTERING"
            }
            LiveTrunkDto(trunkId = id, name = name, status = status, authMode = authMode)
        }

        val snap = LiveStateDto(
            amiConnected = ami.connected.value,
            endpoints = endpointDtos,
            trunks = trunkDtos,
            activeCalls = activeChannels.values.sortedByDescending { it.startedAt },
            queues = buildLiveQueues(),
            conferences = buildLiveConferences(),
            updatedAt = Instant.now().toString(),
        )
        _state.value = snap
        return snap
    }

    private fun buildLiveQueues(): List<LiveQueueDto> =
        queuesMap.values.sortedBy { it.queueName }.map { q ->
            LiveQueueDto(
                queueName = q.queueName,
                callsWaiting = q.callsWaiting,
                holdTime = q.holdTime,
                completed = q.completed,
                abandoned = q.abandoned,
                members = q.members.values.sortedBy { it.name },
            )
        }

    private fun buildLiveConferences(): List<LiveConferenceDto> =
        conferencesMap.entries.sortedBy { it.key }.map { (conf, members) ->
            LiveConferenceDto(conference = conf, members = members.values.sortedBy { it.callerIdNum })
        }

    private suspend fun publishSnapshot(eventType: String, payload: JsonElement) {
        rebuildSnapshot()
        emitEnvelope(eventType, payload)
    }

    private fun emitEnvelope(eventType: String, payload: JsonElement) {
        val envelope = buildJsonObject {
            put("type", eventType)
            put("payload", payload)
        }
        _wsEvents.tryEmit(json.encodeToString(JsonElement.serializer(), envelope))
    }

    suspend fun hangupChannel(channel: String) {
        val safeChannel = AsteriskSanitizer.validateChannelName(channel)
        val resp = ami.sendAction("Hangup", mapOf("Channel" to safeChannel))
        if (!resp.isSuccess) {
            throw ApiException.BadRequest("Hangup failed: ${resp.message ?: "unknown error"}")
        }
    }

    suspend fun pauseQueueMember(queueId: Int, extNumber: String, paused: Boolean) {
        val safeExt = AsteriskSanitizer.validateExtensionNumber(extNumber)
        val iface = "Local/$safeExt@from-internal-extensions/n"
        val resp = ami.sendAction(
            "QueuePause",
            mapOf(
                "Queue" to "queue-$queueId",
                "Interface" to iface,
                "Paused" to if (paused) "true" else "false",
            ),
        )
        if (!resp.isSuccess) {
            throw ApiException.BadRequest("QueuePause failed: ${resp.message ?: "unknown error"}")
        }
    }

    suspend fun muteConferenceParticipant(confId: Int, channel: String, muted: Boolean) {
        val safeChannel = AsteriskSanitizer.validateChannelName(channel)
        val action = if (muted) "ConfbridgeMute" else "ConfbridgeUnmute"
        val resp = ami.sendAction(
            action,
            mapOf("Conference" to "conf-$confId", "Channel" to safeChannel),
        )
        if (!resp.isSuccess) {
            throw ApiException.BadRequest("$action failed: ${resp.message ?: "unknown error"}")
        }
    }

    suspend fun kickConferenceParticipant(confId: Int, channel: String) {
        val safeChannel = AsteriskSanitizer.validateChannelName(channel)
        val resp = ami.sendAction(
            "ConfbridgeKick",
            mapOf("Conference" to "conf-$confId", "Channel" to safeChannel),
        )
        if (!resp.isSuccess) {
            throw ApiException.BadRequest("ConfbridgeKick failed: ${resp.message ?: "unknown error"}")
        }
    }

    suspend fun refreshVoicemail() {
        if (!ami.connected.value) return
        runCatching { ami.sendAction("VoicemailRefresh") }
            .onFailure { logger.debug("VoicemailRefresh failed: {}", it.message) }
    }

    private fun parseDuration(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        val parts = raw.split(":").mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            1 -> parts[0]
            else -> 0
        }
    }

    private fun emptyState() = LiveStateDto(
        amiConnected = false,
        endpoints = emptyList(),
        trunks = emptyList(),
        activeCalls = emptyList(),
        queues = emptyList(),
        conferences = emptyList(),
        updatedAt = Instant.now().toString(),
    )

    override fun close() {
        cdrChannel.close()
        scope.cancel()
    }
}
