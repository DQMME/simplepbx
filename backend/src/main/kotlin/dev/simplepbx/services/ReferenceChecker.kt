package dev.simplepbx.services

import dev.simplepbx.db.AudioFilesTable
import dev.simplepbx.db.ConferencesTable
import dev.simplepbx.db.ExtensionsTable
import dev.simplepbx.db.InboundRoutesTable
import dev.simplepbx.db.IvrMenusTable
import dev.simplepbx.db.IvrOptionsTable
import dev.simplepbx.db.OutboundRoutesTable
import dev.simplepbx.db.QueueMembersTable
import dev.simplepbx.db.QueuesTable
import dev.simplepbx.db.RingGroupsTable
import dev.simplepbx.db.TimeConditionsTable
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.CallFlowDefinition
import dev.simplepbx.domain.CallFlowNodeType
import dev.simplepbx.domain.Destination
import dev.simplepbx.domain.DestinationType
import dev.simplepbx.domain.ReferenceItem
import dev.simplepbx.domain.ReferencesDetails
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll

/**
 * Finds all references to an entity before deletion. Must be called inside an active Exposed transaction.
 */
class ReferenceChecker(private val json: Json) {
    fun assertNoReferences(entityLabel: String, refs: List<ReferenceItem>) {
        if (refs.isNotEmpty()) {
            throw ApiException.Conflict(
                message = "$entityLabel is still referenced and cannot be deleted",
                code = "ENTITY_IN_USE",
                details = json.encodeToJsonElement(ReferencesDetails(refs)),
            )
        }
    }

    fun referencesToDestination(targetType: DestinationType, targetId: Int): List<ReferenceItem> {
        val refs = mutableListOf<ReferenceItem>()
        fun check(destJson: String?, ownerType: String, ownerId: Int, ownerName: String, field: String) {
            if (destJson.isNullOrBlank()) return
            val dest = runCatching { json.decodeFromString<Destination>(destJson) }.getOrNull() ?: return
            if (dest.type == targetType && dest.id == targetId) {
                refs.add(ReferenceItem(ownerType, ownerId, ownerName, field))
            }
        }

        ExtensionsTable.selectAll().forEach { row ->
            val id = row[ExtensionsTable.id]
            val name = "${row[ExtensionsTable.number]} ${row[ExtensionsTable.name]}"
            check(row[ExtensionsTable.cfUnconditionalJson], "extension", id, name, "cfUnconditional")
            check(row[ExtensionsTable.cfBusyJson], "extension", id, name, "cfBusy")
            check(row[ExtensionsTable.cfNoAnswerJson], "extension", id, name, "cfNoAnswer")
        }
        InboundRoutesTable.selectAll().forEach { row ->
            val routeId = row[InboundRoutesTable.id]
            val routeName = row[InboundRoutesTable.name]
            check(row[InboundRoutesTable.destinationJson], "inboundRoute", routeId, routeName, "destination")
            val flow = decodeFlow(row[InboundRoutesTable.flowJson]) ?: return@forEach
            flow.nodes.forEach { node ->
                val label = node.label.ifBlank { node.id }
                val cfg = node.config
                when (targetType) {
                    DestinationType.RING_GROUP -> {
                        if ((node.type == CallFlowNodeType.RING_GROUP || node.type == CallFlowNodeType.AVAILABILITY_CHECK) &&
                            cfg.ringGroupId == targetId
                        ) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.ringGroupId"))
                        }
                    }
                    DestinationType.QUEUE -> {
                        if (node.type == CallFlowNodeType.QUEUE && cfg.queueId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.queueId"))
                        }
                    }
                    DestinationType.CONFERENCE -> {
                        if (node.type == CallFlowNodeType.CONFERENCE && cfg.conferenceId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.conferenceId"))
                        }
                    }
                    DestinationType.EXTENSION -> {
                        if (node.type == CallFlowNodeType.EXTENSION && cfg.extensionId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.extensionId"))
                        }
                    }
                    DestinationType.VOICEMAIL -> {
                        if (node.type == CallFlowNodeType.VOICEMAIL && cfg.extensionId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.extensionId"))
                        }
                    }
                    DestinationType.ANNOUNCEMENT -> {
                        if (node.type == CallFlowNodeType.ANNOUNCEMENT && cfg.audioId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.audioId"))
                        }
                        if (node.type == CallFlowNodeType.RING_GROUP && cfg.connectingAudioId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.connectingAudioId"))
                        }
                        if (node.type == CallFlowNodeType.RING_GROUP && cfg.unavailableAudioId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.unavailableAudioId"))
                        }
                        if (node.type == CallFlowNodeType.IVR_MENU && cfg.greetingAudioId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.greetingAudioId"))
                        }
                        if (node.type == CallFlowNodeType.IVR_MENU && cfg.invalidAudioId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.invalidAudioId"))
                        }
                        if (node.type == CallFlowNodeType.IVR_MENU && cfg.timeoutAudioId == targetId) {
                            refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.timeoutAudioId"))
                        }
                    }
                    else -> Unit
                }
            }
        }
        RingGroupsTable.selectAll().forEach { row ->
            check(row[RingGroupsTable.failoverDestJson], "ringGroup", row[RingGroupsTable.id], row[RingGroupsTable.name], "failoverDest")
        }
        val ivrNames = IvrMenusTable.selectAll().associate { it[IvrMenusTable.id] to it[IvrMenusTable.name] }
        IvrMenusTable.selectAll().forEach { row ->
            val id = row[IvrMenusTable.id]
            val name = row[IvrMenusTable.name]
            check(row[IvrMenusTable.invalidDestJson], "ivr", id, name, "invalidDest")
            check(row[IvrMenusTable.timeoutDestJson], "ivr", id, name, "timeoutDest")
        }
        IvrOptionsTable.selectAll().forEach { row ->
            val ivrId = row[IvrOptionsTable.ivrId]
            check(row[IvrOptionsTable.destinationJson], "ivr", ivrId, ivrNames[ivrId] ?: "IVR #$ivrId", "option:${row[IvrOptionsTable.digit]}")
        }
        TimeConditionsTable.selectAll().forEach { row ->
            val id = row[TimeConditionsTable.id]
            val name = row[TimeConditionsTable.name]
            check(row[TimeConditionsTable.matchDestJson], "timeCondition", id, name, "matchDest")
            check(row[TimeConditionsTable.noMatchDestJson], "timeCondition", id, name, "noMatchDest")
        }
        QueuesTable.selectAll().forEach { row ->
            check(row[QueuesTable.failoverDestJson], "queue", row[QueuesTable.id], row[QueuesTable.name], "failoverDest")
        }
        return refs
    }

    fun referencesToExtension(extId: Int): List<ReferenceItem> {
        val refs = mutableListOf<ReferenceItem>()
        refs.addAll(referencesToDestination(DestinationType.EXTENSION, extId))
        refs.addAll(referencesToDestination(DestinationType.VOICEMAIL, extId))
        RingGroupsTable.selectAll().forEach { row ->
            val members = runCatching { json.decodeFromString<List<Int>>(row[RingGroupsTable.memberExtensionIdsJson]) }.getOrDefault(emptyList())
            if (extId in members) {
                refs.add(ReferenceItem("ringGroup", row[RingGroupsTable.id], row[RingGroupsTable.name], "memberExtensionIds"))
            }
        }
        val queueNames = QueuesTable.selectAll().associate { it[QueuesTable.id] to it[QueuesTable.name] }
        QueueMembersTable.selectAll().where { QueueMembersTable.extensionId eq extId }.forEach { row ->
            val qId = row[QueueMembersTable.queueId]
            refs.add(ReferenceItem("queue", qId, queueNames[qId] ?: "Queue #$qId", "members"))
        }
        InboundRoutesTable.selectAll().forEach { row ->
            val routeId = row[InboundRoutesTable.id]
            val routeName = row[InboundRoutesTable.name]
            val flow = decodeFlow(row[InboundRoutesTable.flowJson]) ?: return@forEach
            flow.nodes.forEach { node ->
                if ((node.type == CallFlowNodeType.RING_GROUP || node.type == CallFlowNodeType.AVAILABILITY_CHECK) &&
                    extId in node.config.memberExtensionIds
                ) {
                    val label = node.label.ifBlank { node.id }
                    refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.memberExtensionIds"))
                }
            }
        }
        return refs
    }

    fun referencesToTrunk(trunkId: Int): List<ReferenceItem> {
        val refs = mutableListOf<ReferenceItem>()
        InboundRoutesTable.selectAll().where { InboundRoutesTable.trunkId eq trunkId }.forEach { row ->
            refs.add(ReferenceItem("inboundRoute", row[InboundRoutesTable.id], row[InboundRoutesTable.name], "trunkId"))
        }
        OutboundRoutesTable.selectAll().forEach { row ->
            val trunkIds = runCatching { json.decodeFromString<List<Int>>(row[OutboundRoutesTable.trunkIdsJson]) }.getOrDefault(emptyList())
            if (trunkId in trunkIds) {
                refs.add(ReferenceItem("outboundRoute", row[OutboundRoutesTable.id], row[OutboundRoutesTable.name], "trunkIds"))
            }
        }
        return refs
    }

    fun referencesToTimeGroup(groupId: Int): List<ReferenceItem> {
        val refs = TimeConditionsTable.selectAll().where { TimeConditionsTable.timeGroupId eq groupId }.map { row ->
            ReferenceItem("timeCondition", row[TimeConditionsTable.id], row[TimeConditionsTable.name], "timeGroupId")
        }.toMutableList()
        InboundRoutesTable.selectAll().forEach { row ->
            val routeId = row[InboundRoutesTable.id]
            val routeName = row[InboundRoutesTable.name]
            val flow = decodeFlow(row[InboundRoutesTable.flowJson]) ?: return@forEach
            flow.nodes.forEach { node ->
                if (node.type == CallFlowNodeType.TIME_CONDITION && node.config.timeGroupId == groupId) {
                    val label = node.label.ifBlank { node.id }
                    refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.timeGroupId"))
                }
            }
        }
        return refs
    }

    fun referencesToAudio(audioId: Int): List<ReferenceItem> {
        val refs = mutableListOf<ReferenceItem>()
        refs.addAll(referencesToDestination(DestinationType.ANNOUNCEMENT, audioId))
        RingGroupsTable.selectAll().forEach { row ->
            val id = row[RingGroupsTable.id]
            val name = row[RingGroupsTable.name]
            if (row[RingGroupsTable.connectingAudioId] == audioId) refs.add(ReferenceItem("ringGroup", id, name, "connectingAudioId"))
            if (row[RingGroupsTable.unavailableAudioId] == audioId) refs.add(ReferenceItem("ringGroup", id, name, "unavailableAudioId"))
        }
        IvrMenusTable.selectAll().forEach { row ->
            val id = row[IvrMenusTable.id]
            val name = row[IvrMenusTable.name]
            if (row[IvrMenusTable.greetingAudioId] == audioId) refs.add(ReferenceItem("ivr", id, name, "greetingAudioId"))
            if (row[IvrMenusTable.invalidAudioId] == audioId) refs.add(ReferenceItem("ivr", id, name, "invalidAudioId"))
            if (row[IvrMenusTable.timeoutAudioId] == audioId) refs.add(ReferenceItem("ivr", id, name, "timeoutAudioId"))
        }
        return refs
    }

    fun referencesToMohClass(mohName: String): List<ReferenceItem> {
        val refs = mutableListOf<ReferenceItem>()
        RingGroupsTable.selectAll().where { RingGroupsTable.mohClass eq mohName }.forEach { row ->
            refs.add(ReferenceItem("ringGroup", row[RingGroupsTable.id], row[RingGroupsTable.name], "mohClass"))
        }
        QueuesTable.selectAll().where { QueuesTable.mohClass eq mohName }.forEach { row ->
            refs.add(ReferenceItem("queue", row[QueuesTable.id], row[QueuesTable.name], "mohClass"))
        }
        AudioFilesTable.selectAll().where { AudioFilesTable.mohClass eq mohName }.forEach { row ->
            refs.add(ReferenceItem("audioFile", row[AudioFilesTable.id], row[AudioFilesTable.name], "mohClass"))
        }
        InboundRoutesTable.selectAll().forEach { row ->
            val routeId = row[InboundRoutesTable.id]
            val routeName = row[InboundRoutesTable.name]
            val flow = decodeFlow(row[InboundRoutesTable.flowJson]) ?: return@forEach
            flow.nodes.forEach { node ->
                if ((node.type == CallFlowNodeType.RING_GROUP || node.type == CallFlowNodeType.EXTENSION) &&
                    node.config.ringMusicMode == "MOH" &&
                    node.config.mohClass.ifBlank { "default" } == mohName
                ) {
                    val label = node.label.ifBlank { node.id }
                    refs.add(ReferenceItem("inboundRoute", routeId, routeName, "flow:$label.mohClass"))
                }
            }
        }
        return refs
    }

    private fun decodeFlow(flowJson: String?): CallFlowDefinition? {
        if (flowJson.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<CallFlowDefinition>(flowJson) }.getOrNull()
    }
}

object NumberConflictChecker {
    private val RESERVED_PARKING_RANGE = 700..709

    fun assertNumberFree(
        number: String,
        excludeExtensionId: Int? = null,
        excludeRingGroupId: Int? = null,
        excludeIvrId: Int? = null,
        excludeQueueId: Int? = null,
        excludeConferenceId: Int? = null,
    ) {
        val numeric = number.toIntOrNull()
        if (numeric != null && numeric in RESERVED_PARKING_RANGE) {
            throw ApiException.Conflict("Number '$number' is reserved for Call Parking (700-709)")
        }
        ExtensionsTable.selectAll().where { ExtensionsTable.number eq number }.firstOrNull()?.let {
            if (it[ExtensionsTable.id] != excludeExtensionId) {
                throw ApiException.Conflict("Number '$number' is already used by extension '${it[ExtensionsTable.name]}'")
            }
        }
        RingGroupsTable.selectAll().where { RingGroupsTable.number eq number }.firstOrNull()?.let {
            if (it[RingGroupsTable.id] != excludeRingGroupId) {
                throw ApiException.Conflict("Number '$number' is already used by ring group '${it[RingGroupsTable.name]}'")
            }
        }
        IvrMenusTable.selectAll().where { IvrMenusTable.number eq number }.firstOrNull()?.let {
            if (it[IvrMenusTable.id] != excludeIvrId) {
                throw ApiException.Conflict("Number '$number' is already used by IVR '${it[IvrMenusTable.name]}'")
            }
        }
        QueuesTable.selectAll().where { QueuesTable.number eq number }.firstOrNull()?.let {
            if (it[QueuesTable.id] != excludeQueueId) {
                throw ApiException.Conflict("Number '$number' is already used by queue '${it[QueuesTable.name]}'")
            }
        }
        ConferencesTable.selectAll().where { ConferencesTable.number eq number }.firstOrNull()?.let {
            if (it[ConferencesTable.id] != excludeConferenceId) {
                throw ApiException.Conflict("Number '$number' is already used by conference '${it[ConferencesTable.name]}'")
            }
        }
    }
}

/**
 * BUG-41: Verifies that referenced destination entity IDs exist in the database. Must be called inside a transaction.
 */
fun assertDestinationTargetExists(dest: Destination, field: String = "destination") {
    val id = dest.id
    when (dest.type) {
        DestinationType.EXTENSION, DestinationType.VOICEMAIL -> {
            if (id == null || ExtensionsTable.selectAll().where { ExtensionsTable.id eq id }.empty()) {
                throw ApiException.BadRequest("$field references non-existent extension id $id")
            }
        }
        DestinationType.RING_GROUP -> {
            if (id == null || RingGroupsTable.selectAll().where { RingGroupsTable.id eq id }.empty()) {
                throw ApiException.BadRequest("$field references non-existent ring group id $id")
            }
        }
        DestinationType.IVR -> {
            if (id == null || IvrMenusTable.selectAll().where { IvrMenusTable.id eq id }.empty()) {
                throw ApiException.BadRequest("$field references non-existent IVR id $id")
            }
        }
        DestinationType.QUEUE -> {
            if (id == null || QueuesTable.selectAll().where { QueuesTable.id eq id }.empty()) {
                throw ApiException.BadRequest("$field references non-existent queue id $id")
            }
        }
        DestinationType.CONFERENCE -> {
            if (id == null || ConferencesTable.selectAll().where { ConferencesTable.id eq id }.empty()) {
                throw ApiException.BadRequest("$field references non-existent conference id $id")
            }
        }
        DestinationType.TIME_CONDITION -> {
            if (id == null || TimeConditionsTable.selectAll().where { TimeConditionsTable.id eq id }.empty()) {
                throw ApiException.BadRequest("$field references non-existent time condition id $id")
            }
        }
        DestinationType.ANNOUNCEMENT -> {
            val row = id?.let { AudioFilesTable.selectAll().where { AudioFilesTable.id eq it }.singleOrNull() }
                ?: throw ApiException.BadRequest("$field references non-existent audio file id $id")
            if (row[AudioFilesTable.category] != "ANNOUNCEMENT") {
                throw ApiException.BadRequest("$field must reference an ANNOUNCEMENT audio file, not MOH")
            }
        }
        DestinationType.EXTERNAL, DestinationType.HANGUP, DestinationType.BUSY -> Unit
    }
}
