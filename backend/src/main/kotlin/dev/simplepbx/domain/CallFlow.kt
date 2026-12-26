package dev.simplepbx.domain

import dev.simplepbx.asterisk.PbxSnapshot
import dev.simplepbx.db.AudioFilesTable
import dev.simplepbx.db.ConferencesTable
import dev.simplepbx.db.ExtensionsTable
import dev.simplepbx.db.MohClassesTable
import dev.simplepbx.db.QueuesTable
import dev.simplepbx.db.RingGroupsTable
import dev.simplepbx.db.TimeGroupsTable
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll

@Serializable
enum class CallFlowNodeType {
    START,
    TIME_CONDITION,
    AVAILABILITY_CHECK,
    IVR_MENU,
    RING_GROUP,
    EXTENSION,
    QUEUE,
    ANNOUNCEMENT,
    VOICEMAIL,
    CONFERENCE,
    EXTERNAL,
    END,
}

@Serializable
data class CallFlowPosition(
    val x: Double,
    val y: Double,
)

@Serializable
data class CallFlowIvrBranch(
    val digit: String,
    val label: String = "",
)

@Serializable
data class CallFlowNodeConfig(
    val ringGroupId: Int? = null,
    val memberExtensionIds: List<Int> = emptyList(),
    val strategy: String = "RING_ALL",
    val ringTimeout: Int = 30,
    val cidPrefix: String = "",
    val ringMusicMode: String = "RINGBACK",
    val mohClass: String = "default",
    val connectingAudioId: Int? = null,
    val unavailableAudioId: Int? = null,
    val splitOfflineBranch: Boolean = false,
    val audioId: Int? = null,
    val greetingAudioId: Int? = null,
    val invalidAudioId: Int? = null,
    val timeoutAudioId: Int? = null,
    val timeoutSeconds: Int = 10,
    val maxRetries: Int = 3,
    val directDialExtensions: Boolean = false,
    val ivrBranches: List<CallFlowIvrBranch> = emptyList(),
    val timeGroupId: Int? = null,
    val useHolidays: Boolean = true,
    val manualOverride: String = "AUTO",
    val extensionId: Int? = null,
    val voicemailGreeting: String = "SKIP",
    val queueId: Int? = null,
    val conferenceId: Int? = null,
    val externalNumber: String = "",
    val endAction: String = "HANGUP",
)

@Serializable
data class CallFlowNode(
    val id: String,
    val type: CallFlowNodeType,
    val label: String = "",
    val position: CallFlowPosition,
    val config: CallFlowNodeConfig = CallFlowNodeConfig(),
)

@Serializable
data class CallFlowEdge(
    val id: String,
    val source: String,
    val sourceHandle: String,
    val target: String,
)

@Serializable
data class CallFlowDefinition(
    val version: Int = 1,
    val nodes: List<CallFlowNode>,
    val edges: List<CallFlowEdge>,
)

object CallFlowValidator {
    private val NODE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,32}$")
    private val ALLOWED_RG_STRATEGIES = setOf("RING_ALL", "HUNT", "MEMORY_HUNT", "RANDOM")
    private val ALLOWED_RING_MUSIC_MODES = setOf("RINGBACK", "MOH")
    private val ALLOWED_OVERRIDES = setOf("AUTO", "FORCE_OPEN", "FORCE_CLOSED")
    private val ALLOWED_VM_GREETINGS = setOf("SKIP", "UNAVAILABLE", "BUSY")
    private val ALLOWED_END_ACTIONS = setOf("HANGUP", "BUSY")
    private val GUARDED_CYCLE_TYPES = setOf(
        CallFlowNodeType.IVR_MENU,
        CallFlowNodeType.RING_GROUP,
        CallFlowNodeType.EXTENSION,
        CallFlowNodeType.QUEUE,
    )
    private const val MAX_NODES = 100
    private const val MAX_EDGES = 200
    private const val MAX_LABEL_LEN = 100
    private const val MAX_IVR_BRANCH_LABEL_LEN = 40

    fun ivrBranchHandle(digit: String): String = when (digit) {
        "*" -> "digit_star"
        "#" -> "digit_hash"
        else -> "digit_$digit"
    }

    fun allowedSourceHandles(node: CallFlowNode): Set<String> = when (node.type) {
        CallFlowNodeType.START, CallFlowNodeType.ANNOUNCEMENT -> setOf("next")
        CallFlowNodeType.TIME_CONDITION -> setOf("open", "closed")
        CallFlowNodeType.AVAILABILITY_CHECK -> setOf("available", "offline")
        CallFlowNodeType.RING_GROUP -> if (node.config.splitOfflineBranch) {
            setOf("offline", "noanswer")
        } else {
            setOf("unavailable")
        }
        CallFlowNodeType.IVR_MENU -> node.config.ivrBranches.map { ivrBranchHandle(it.digit) }.toSet() +
            setOf("invalid", "timeout")
        CallFlowNodeType.EXTENSION -> setOf("unavailable")
        CallFlowNodeType.QUEUE -> setOf("failover")
        CallFlowNodeType.VOICEMAIL,
        CallFlowNodeType.CONFERENCE,
        CallFlowNodeType.EXTERNAL,
        CallFlowNodeType.END,
        -> emptySet()
    }

    fun validateStructure(flow: CallFlowDefinition) {
        if (flow.version != 1) {
            throw ApiException.BadRequest("Unsupported call flow version ${flow.version}")
        }
        if (flow.nodes.isEmpty() || flow.nodes.size > MAX_NODES) {
            throw ApiException.BadRequest("Call flow must contain between 1 and $MAX_NODES nodes")
        }
        if (flow.edges.size > MAX_EDGES) {
            throw ApiException.BadRequest("Call flow must contain at most $MAX_EDGES edges")
        }

        val nodeById = LinkedHashMap<String, CallFlowNode>(flow.nodes.size)
        for (node in flow.nodes) {
            if (!NODE_ID_REGEX.matches(node.id)) {
                throw ApiException.BadRequest("Invalid flow node id '${node.id}' (must match ^[a-zA-Z0-9_-]{1,32}$)")
            }
            if (nodeById.put(node.id, node) != null) {
                throw ApiException.BadRequest("Duplicate flow node id '${node.id}'")
            }
            if (!node.position.x.isFinite() || !node.position.y.isFinite()) {
                throw ApiException.BadRequest("Flow node '${node.id}' has invalid position coordinates")
            }
            val label = AsteriskSanitizer.rejectControlChars(node.label, "flow.node[${node.id}].label")
            if (label.length > MAX_LABEL_LEN) {
                throw ApiException.BadRequest("flow.node[${node.id}].label must be at most $MAX_LABEL_LEN characters")
            }
            validateNodeConfig(node)
        }

        val startNodes = flow.nodes.filter { it.type == CallFlowNodeType.START }
        if (startNodes.size != 1) {
            throw ApiException.BadRequest("Call flow must contain exactly one START node")
        }
        val startNodeId = startNodes.single().id

        val seenEdgeIds = mutableSetOf<String>()
        val seenSourceHandles = mutableSetOf<Pair<String, String>>()
        val unguardedAdj = mutableMapOf<String, MutableList<String>>()

        for (edge in flow.edges) {
            val edgeId = AsteriskSanitizer.rejectControlChars(edge.id, "flow.edge.id").trim()
            if (edgeId.isEmpty()) {
                throw ApiException.BadRequest("Flow edge id must not be blank")
            }
            if (!seenEdgeIds.add(edgeId)) {
                throw ApiException.BadRequest("Duplicate flow edge id '$edgeId'")
            }
            val sourceNode = nodeById[edge.source]
                ?: throw ApiException.BadRequest("Flow edge '$edgeId' references unknown source node '${edge.source}'")
            if (!nodeById.containsKey(edge.target)) {
                throw ApiException.BadRequest("Flow edge '$edgeId' references unknown target node '${edge.target}'")
            }
            if (edge.target == startNodeId) {
                throw ApiException.BadRequest("Flow edge '$edgeId' cannot target the START node")
            }
            val allowed = allowedSourceHandles(sourceNode)
            if (edge.sourceHandle !in allowed) {
                throw ApiException.BadRequest(
                    "Flow edge '$edgeId' uses invalid sourceHandle '${edge.sourceHandle}' for ${sourceNode.type} node '${sourceNode.id}'",
                )
            }
            if (!seenSourceHandles.add(edge.source to edge.sourceHandle)) {
                throw ApiException.BadRequest(
                    "Flow node '${edge.source}' already has an outgoing edge on handle '${edge.sourceHandle}'",
                )
            }
            if (sourceNode.type !in GUARDED_CYCLE_TYPES) {
                unguardedAdj.getOrPut(edge.source) { mutableListOf() }.add(edge.target)
            }
        }

        detectUnguardedCycle(flow.nodes, unguardedAdj)
    }

    private fun validateNodeConfig(node: CallFlowNode) {
        val field = "flow.node[${node.id}].config"
        val cfg = node.config
        when (node.type) {
            CallFlowNodeType.START -> Unit
            CallFlowNodeType.RING_GROUP -> {
                if (cfg.ringGroupId == null && cfg.memberExtensionIds.isEmpty()) {
                    throw ApiException.BadRequest("$field requires ringGroupId or at least one memberExtensionIds entry")
                }
                if (cfg.ringGroupId != null && cfg.ringGroupId <= 0) {
                    throw ApiException.BadRequest("$field.ringGroupId must be positive")
                }
                cfg.memberExtensionIds.forEach { extId ->
                    if (extId <= 0) throw ApiException.BadRequest("$field.memberExtensionIds contains invalid id $extId")
                }
                if (cfg.strategy !in ALLOWED_RG_STRATEGIES) {
                    throw ApiException.BadRequest("$field.strategy must be one of ${ALLOWED_RG_STRATEGIES.joinToString(",")}")
                }
                if (cfg.ringTimeout !in 5..180) {
                    throw ApiException.BadRequest("$field.ringTimeout must be between 5 and 180")
                }
                AsteriskSanitizer.validateCidPrefix(cfg.cidPrefix, "$field.cidPrefix")
                if (cfg.ringMusicMode !in ALLOWED_RING_MUSIC_MODES) {
                    throw ApiException.BadRequest("$field.ringMusicMode must be RINGBACK or MOH")
                }
                AsteriskSanitizer.validateMohClass(cfg.mohClass.ifBlank { "default" }, "$field.mohClass")
                if (cfg.connectingAudioId != null && cfg.connectingAudioId <= 0) {
                    throw ApiException.BadRequest("$field.connectingAudioId must be positive")
                }
                if (cfg.unavailableAudioId != null && cfg.unavailableAudioId <= 0) {
                    throw ApiException.BadRequest("$field.unavailableAudioId must be positive")
                }
            }
            CallFlowNodeType.AVAILABILITY_CHECK -> {
                if (cfg.ringGroupId == null && cfg.memberExtensionIds.isEmpty()) {
                    throw ApiException.BadRequest("$field requires ringGroupId or at least one memberExtensionIds entry")
                }
                if (cfg.ringGroupId != null && cfg.ringGroupId <= 0) {
                    throw ApiException.BadRequest("$field.ringGroupId must be positive")
                }
                cfg.memberExtensionIds.forEach { extId ->
                    if (extId <= 0) throw ApiException.BadRequest("$field.memberExtensionIds contains invalid id $extId")
                }
            }
            CallFlowNodeType.ANNOUNCEMENT -> {
                if (cfg.audioId == null || cfg.audioId <= 0) {
                    throw ApiException.BadRequest("$field.audioId is required for ANNOUNCEMENT node")
                }
            }
            CallFlowNodeType.IVR_MENU -> {
                if (cfg.timeoutSeconds !in 2..60) {
                    throw ApiException.BadRequest("$field.timeoutSeconds must be between 2 and 60")
                }
                if (cfg.maxRetries !in 1..10) {
                    throw ApiException.BadRequest("$field.maxRetries must be between 1 and 10")
                }
                if (cfg.greetingAudioId != null && cfg.greetingAudioId <= 0) {
                    throw ApiException.BadRequest("$field.greetingAudioId must be positive")
                }
                if (cfg.invalidAudioId != null && cfg.invalidAudioId <= 0) {
                    throw ApiException.BadRequest("$field.invalidAudioId must be positive")
                }
                if (cfg.timeoutAudioId != null && cfg.timeoutAudioId <= 0) {
                    throw ApiException.BadRequest("$field.timeoutAudioId must be positive")
                }
                val seenDigits = mutableSetOf<String>()
                cfg.ivrBranches.forEach { branch ->
                    val digit = AsteriskSanitizer.validateIvrDigit(branch.digit)
                    if (digit != branch.digit) {
                        throw ApiException.BadRequest("$field.ivrBranches digit '${branch.digit}' must not contain surrounding whitespace")
                    }
                    if (!seenDigits.add(digit)) {
                        throw ApiException.BadRequest("$field.ivrBranches contains duplicate digit '$digit'")
                    }
                    val branchLabel = AsteriskSanitizer.rejectControlChars(branch.label, "$field.ivrBranches[$digit].label")
                    if (branchLabel.length > MAX_IVR_BRANCH_LABEL_LEN) {
                        throw ApiException.BadRequest("$field.ivrBranches[$digit].label must be at most $MAX_IVR_BRANCH_LABEL_LEN characters")
                    }
                }
            }
            CallFlowNodeType.TIME_CONDITION -> {
                if (cfg.timeGroupId != null && cfg.timeGroupId <= 0) {
                    throw ApiException.BadRequest("$field.timeGroupId must be positive")
                }
                if (cfg.manualOverride !in ALLOWED_OVERRIDES) {
                    throw ApiException.BadRequest("$field.manualOverride must be AUTO, FORCE_OPEN, or FORCE_CLOSED")
                }
            }
            CallFlowNodeType.EXTENSION -> {
                if (cfg.extensionId == null || cfg.extensionId <= 0) {
                    throw ApiException.BadRequest("$field.extensionId is required for EXTENSION node")
                }
                if (cfg.ringTimeout !in 5..120) {
                    throw ApiException.BadRequest("$field.ringTimeout must be between 5 and 120")
                }
                if (cfg.ringMusicMode !in ALLOWED_RING_MUSIC_MODES) {
                    throw ApiException.BadRequest("$field.ringMusicMode must be RINGBACK or MOH")
                }
                AsteriskSanitizer.validateMohClass(cfg.mohClass.ifBlank { "default" }, "$field.mohClass")
            }
            CallFlowNodeType.QUEUE -> {
                if (cfg.queueId == null || cfg.queueId <= 0) {
                    throw ApiException.BadRequest("$field.queueId is required for QUEUE node")
                }
            }
            CallFlowNodeType.VOICEMAIL -> {
                if (cfg.extensionId == null || cfg.extensionId <= 0) {
                    throw ApiException.BadRequest("$field.extensionId is required for VOICEMAIL node")
                }
                if (cfg.voicemailGreeting !in ALLOWED_VM_GREETINGS) {
                    throw ApiException.BadRequest("$field.voicemailGreeting must be SKIP, UNAVAILABLE, or BUSY")
                }
            }
            CallFlowNodeType.CONFERENCE -> {
                if (cfg.conferenceId == null || cfg.conferenceId <= 0) {
                    throw ApiException.BadRequest("$field.conferenceId is required for CONFERENCE node")
                }
            }
            CallFlowNodeType.EXTERNAL -> {
                AsteriskSanitizer.validateExternalNumber(cfg.externalNumber, "$field.externalNumber")
            }
            CallFlowNodeType.END -> {
                if (cfg.endAction !in ALLOWED_END_ACTIONS) {
                    throw ApiException.BadRequest("$field.endAction must be HANGUP or BUSY")
                }
            }
        }
    }

    private fun detectUnguardedCycle(nodes: List<CallFlowNode>, adj: Map<String, List<String>>) {
        val state = mutableMapOf<String, Int>() // 0=unvisited, 1=visiting, 2=done

        fun dfs(nodeId: String) {
            state[nodeId] = 1
            adj[nodeId].orEmpty().forEach { next ->
                when (state[next] ?: 0) {
                    1 -> throw ApiException.BadRequest(
                        "Call flow contains an unguarded cycle involving node '$next'",
                    )
                    0 -> dfs(next)
                }
            }
            state[nodeId] = 2
        }

        nodes.forEach { node ->
            if ((state[node.id] ?: 0) == 0) {
                dfs(node.id)
            }
        }
    }

    fun validateReferencesInTx(flow: CallFlowDefinition) {
        fun assertAnnouncementAudio(audioId: Int, field: String) {
            val row = AudioFilesTable.selectAll().where { AudioFilesTable.id eq audioId }.singleOrNull()
                ?: throw ApiException.BadRequest("$field references non-existent audio file id $audioId")
            if (row[AudioFilesTable.category] != "ANNOUNCEMENT") {
                throw ApiException.BadRequest("$field must reference an ANNOUNCEMENT audio file, not MOH")
            }
        }

        fun assertMohClass(mohClass: String, field: String) {
            val name = mohClass.ifBlank { "default" }
            if (MohClassesTable.selectAll().where { MohClassesTable.name eq name }.empty()) {
                throw ApiException.BadRequest("$field references non-existent MoH class '$name'")
            }
        }

        fun assertExtension(extId: Int, field: String) {
            if (ExtensionsTable.selectAll().where { ExtensionsTable.id eq extId }.empty()) {
                throw ApiException.BadRequest("$field references non-existent extension id $extId")
            }
        }

        fun assertRingGroup(rgId: Int, field: String) {
            if (RingGroupsTable.selectAll().where { RingGroupsTable.id eq rgId }.empty()) {
                throw ApiException.BadRequest("$field references non-existent ring group id $rgId")
            }
        }

        flow.nodes.forEach { node ->
            val field = "flow.node[${node.id}].config"
            val cfg = node.config
            when (node.type) {
                CallFlowNodeType.RING_GROUP -> {
                    cfg.ringGroupId?.let { assertRingGroup(it, "$field.ringGroupId") }
                    cfg.memberExtensionIds.forEach { assertExtension(it, "$field.memberExtensionIds") }
                    if (cfg.ringMusicMode == "MOH") assertMohClass(cfg.mohClass, "$field.mohClass")
                    cfg.connectingAudioId?.let { assertAnnouncementAudio(it, "$field.connectingAudioId") }
                    cfg.unavailableAudioId?.let { assertAnnouncementAudio(it, "$field.unavailableAudioId") }
                }
                CallFlowNodeType.AVAILABILITY_CHECK -> {
                    cfg.ringGroupId?.let { assertRingGroup(it, "$field.ringGroupId") }
                    cfg.memberExtensionIds.forEach { assertExtension(it, "$field.memberExtensionIds") }
                }
                CallFlowNodeType.ANNOUNCEMENT -> {
                    cfg.audioId?.let { assertAnnouncementAudio(it, "$field.audioId") }
                }
                CallFlowNodeType.IVR_MENU -> {
                    cfg.greetingAudioId?.let { assertAnnouncementAudio(it, "$field.greetingAudioId") }
                    cfg.invalidAudioId?.let { assertAnnouncementAudio(it, "$field.invalidAudioId") }
                    cfg.timeoutAudioId?.let { assertAnnouncementAudio(it, "$field.timeoutAudioId") }
                }
                CallFlowNodeType.TIME_CONDITION -> {
                    cfg.timeGroupId?.let { tgId ->
                        if (TimeGroupsTable.selectAll().where { TimeGroupsTable.id eq tgId }.empty()) {
                            throw ApiException.BadRequest("$field.timeGroupId references non-existent time group id $tgId")
                        }
                    }
                }
                CallFlowNodeType.EXTENSION -> {
                    cfg.extensionId?.let { assertExtension(it, "$field.extensionId") }
                    if (cfg.ringMusicMode == "MOH") assertMohClass(cfg.mohClass, "$field.mohClass")
                }
                CallFlowNodeType.QUEUE -> {
                    cfg.queueId?.let { qId ->
                        if (QueuesTable.selectAll().where { QueuesTable.id eq qId }.empty()) {
                            throw ApiException.BadRequest("$field.queueId references non-existent queue id $qId")
                        }
                    }
                }
                CallFlowNodeType.VOICEMAIL -> {
                    cfg.extensionId?.let { assertExtension(it, "$field.extensionId") }
                }
                CallFlowNodeType.CONFERENCE -> {
                    cfg.conferenceId?.let { cId ->
                        if (ConferencesTable.selectAll().where { ConferencesTable.id eq cId }.empty()) {
                            throw ApiException.BadRequest("$field.conferenceId references non-existent conference id $cId")
                        }
                    }
                }
                CallFlowNodeType.START, CallFlowNodeType.EXTERNAL, CallFlowNodeType.END -> Unit
            }
        }
    }

    fun validateReferencesAgainstSnapshot(flow: CallFlowDefinition, snapshot: PbxSnapshot) {
        val extIds = snapshot.extensions.map { it.id }.toSet()
        val rgIds = snapshot.ringGroups.map { it.id }.toSet()
        val queueIds = snapshot.queues.map { it.id }.toSet()
        val confIds = snapshot.conferences.map { it.id }.toSet()
        val timeGroupIds = snapshot.timeGroups.map { it.id }.toSet()
        val audioById = snapshot.audioFiles.associateBy { it.id }
        val mohNames = snapshot.mohClasses.map { it.name }.toSet()

        fun assertAnnouncementAudio(audioId: Int, field: String) {
            val audio = audioById[audioId]
                ?: throw ApiException.BadRequest("$field references non-existent audio file id $audioId")
            if (audio.category != "ANNOUNCEMENT") {
                throw ApiException.BadRequest("$field must reference an ANNOUNCEMENT audio file, not MOH")
            }
        }

        fun assertMohClass(mohClass: String, field: String) {
            val name = mohClass.ifBlank { "default" }
            if (name !in mohNames) {
                throw ApiException.BadRequest("$field references non-existent MoH class '$name'")
            }
        }

        flow.nodes.forEach { node ->
            val field = "flow.node[${node.id}].config"
            val cfg = node.config
            when (node.type) {
                CallFlowNodeType.RING_GROUP -> {
                    cfg.ringGroupId?.let {
                        if (it !in rgIds) throw ApiException.BadRequest("$field.ringGroupId references non-existent ring group id $it")
                    }
                    cfg.memberExtensionIds.forEach {
                        if (it !in extIds) throw ApiException.BadRequest("$field.memberExtensionIds references non-existent extension id $it")
                    }
                    if (cfg.ringMusicMode == "MOH") assertMohClass(cfg.mohClass, "$field.mohClass")
                    cfg.connectingAudioId?.let { assertAnnouncementAudio(it, "$field.connectingAudioId") }
                    cfg.unavailableAudioId?.let { assertAnnouncementAudio(it, "$field.unavailableAudioId") }
                }
                CallFlowNodeType.AVAILABILITY_CHECK -> {
                    cfg.ringGroupId?.let {
                        if (it !in rgIds) throw ApiException.BadRequest("$field.ringGroupId references non-existent ring group id $it")
                    }
                    cfg.memberExtensionIds.forEach {
                        if (it !in extIds) throw ApiException.BadRequest("$field.memberExtensionIds references non-existent extension id $it")
                    }
                }
                CallFlowNodeType.ANNOUNCEMENT -> {
                    cfg.audioId?.let { assertAnnouncementAudio(it, "$field.audioId") }
                }
                CallFlowNodeType.IVR_MENU -> {
                    cfg.greetingAudioId?.let { assertAnnouncementAudio(it, "$field.greetingAudioId") }
                    cfg.invalidAudioId?.let { assertAnnouncementAudio(it, "$field.invalidAudioId") }
                    cfg.timeoutAudioId?.let { assertAnnouncementAudio(it, "$field.timeoutAudioId") }
                }
                CallFlowNodeType.TIME_CONDITION -> {
                    cfg.timeGroupId?.let {
                        if (it !in timeGroupIds) throw ApiException.BadRequest("$field.timeGroupId references non-existent time group id $it")
                    }
                }
                CallFlowNodeType.EXTENSION -> {
                    cfg.extensionId?.let {
                        if (it !in extIds) throw ApiException.BadRequest("$field.extensionId references non-existent extension id $it")
                    }
                    if (cfg.ringMusicMode == "MOH") assertMohClass(cfg.mohClass, "$field.mohClass")
                }
                CallFlowNodeType.QUEUE -> {
                    cfg.queueId?.let {
                        if (it !in queueIds) throw ApiException.BadRequest("$field.queueId references non-existent queue id $it")
                    }
                }
                CallFlowNodeType.VOICEMAIL -> {
                    cfg.extensionId?.let {
                        if (it !in extIds) throw ApiException.BadRequest("$field.extensionId references non-existent extension id $it")
                    }
                }
                CallFlowNodeType.CONFERENCE -> {
                    cfg.conferenceId?.let {
                        if (it !in confIds) throw ApiException.BadRequest("$field.conferenceId references non-existent conference id $it")
                    }
                }
                CallFlowNodeType.START, CallFlowNodeType.EXTERNAL, CallFlowNodeType.END -> Unit
            }
        }
    }
}
