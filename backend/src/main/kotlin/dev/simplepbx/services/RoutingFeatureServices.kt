package dev.simplepbx.services

import dev.simplepbx.asterisk.ConfigApplyService
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.AudioFilesTable
import dev.simplepbx.db.ConferencesTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.db.ExtensionsTable
import dev.simplepbx.db.HolidaysTable
import dev.simplepbx.db.IvrMenusTable
import dev.simplepbx.db.IvrOptionsTable
import dev.simplepbx.db.MohClassesTable
import dev.simplepbx.db.QueueMembersTable
import dev.simplepbx.db.QueuesTable
import dev.simplepbx.db.RingGroupsTable
import dev.simplepbx.db.TimeConditionsTable
import dev.simplepbx.db.TimeGroupsTable
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.ConferenceDto
import dev.simplepbx.domain.ConferenceRequest
import dev.simplepbx.domain.DestinationType
import dev.simplepbx.domain.GermanHolidays
import dev.simplepbx.domain.HolidayDto
import dev.simplepbx.domain.HolidayRequest
import dev.simplepbx.domain.IvrMenuDto
import dev.simplepbx.domain.IvrMenuRequest
import dev.simplepbx.domain.IvrOptionDto
import dev.simplepbx.domain.MohClassDto
import dev.simplepbx.domain.MohClassRequest
import dev.simplepbx.domain.QueueDto
import dev.simplepbx.domain.QueueMemberDto
import dev.simplepbx.domain.QueueRequest
import dev.simplepbx.domain.RingGroupDto
import dev.simplepbx.domain.RingGroupRequest
import dev.simplepbx.domain.TimeConditionDto
import dev.simplepbx.domain.TimeConditionRequest
import dev.simplepbx.domain.TimeGroupDto
import dev.simplepbx.domain.TimeGroupRequest
import dev.simplepbx.domain.TimeRuleDto
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.nio.file.Files

class RingGroupService(
    private val db: DatabaseFactory,
    private val json: Json,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
) {
    private val allowedStrategies = setOf("RING_ALL", "HUNT", "MEMORY_HUNT", "RANDOM")
    private val allowedRingMusicModes = setOf("RINGBACK", "MOH")

    suspend fun list(): List<RingGroupDto> = db.dbQuery {
        RingGroupsTable.selectAll().map { it.toDto() }.sortedBy { it.number }
    }

    suspend fun get(id: Int): RingGroupDto = db.dbQuery {
        RingGroupsTable.selectAll().where { RingGroupsTable.id eq id }
            .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Ring group not found")
    }

    suspend fun create(req: RingGroupRequest): RingGroupDto {
        val number = AsteriskSanitizer.validateExtensionNumber(req.number)
        val name = AsteriskSanitizer.validateName(req.name)
        val strategy = req.strategy.uppercase()
        if (strategy !in allowedStrategies) throw ApiException.BadRequest("Invalid ring group strategy")
        if (req.ringTimeout !in 5..180) throw ApiException.BadRequest("ringTimeout must be between 5 and 180")
        val cidPrefix = AsteriskSanitizer.validateCidPrefix(req.cidPrefix)
        val mohClass = AsteriskSanitizer.validateMohClass(req.mohClass.ifBlank { "default" })
        val ringMusicMode = req.ringMusicMode.uppercase()
        if (ringMusicMode !in allowedRingMusicModes) {
            throw ApiException.BadRequest("ringMusicMode must be RINGBACK or MOH")
        }
        val failover = validateDestination(req.failoverDest, "failoverDest")
        val members = req.memberExtensionIds.distinct()

        val id = db.dbQuery {
            NumberConflictChecker.assertNumberFree(number)
            if (MohClassesTable.selectAll().where { MohClassesTable.name eq mohClass }.empty()) {
                throw ApiException.BadRequest("MoH class '$mohClass' does not exist")
            }
            validateAnnouncementAudio(req.connectingAudioId, "connectingAudioId")
            validateAnnouncementAudio(req.unavailableAudioId, "unavailableAudioId")
            assertDestinationTargetExists(failover, "failoverDest")
            val extIds = ExtensionsTable.selectAll().map { it[ExtensionsTable.id] }.toSet()
            members.forEach { if (it !in extIds) throw ApiException.BadRequest("Extension id $it does not exist") }
            RingGroupsTable.insert {
                it[RingGroupsTable.number] = number
                it[RingGroupsTable.name] = name
                it[RingGroupsTable.strategy] = strategy
                it[memberExtensionIdsJson] = json.encodeToString(members)
                it[ringTimeout] = req.ringTimeout
                it[RingGroupsTable.cidPrefix] = cidPrefix
                it[RingGroupsTable.mohClass] = mohClass
                it[RingGroupsTable.ringMusicMode] = ringMusicMode
                it[connectingAudioId] = req.connectingAudioId
                it[unavailableAudioId] = req.unavailableAudioId
                it[voicemailSkipGreeting] = req.voicemailSkipGreeting
                it[failoverDestJson] = json.encodeToString(failover)
                it[enabled] = req.enabled
            } get RingGroupsTable.id
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun update(id: Int, req: RingGroupRequest): RingGroupDto {
        val number = AsteriskSanitizer.validateExtensionNumber(req.number)
        val name = AsteriskSanitizer.validateName(req.name)
        val strategy = req.strategy.uppercase()
        if (strategy !in allowedStrategies) throw ApiException.BadRequest("Invalid ring group strategy")
        if (req.ringTimeout !in 5..180) throw ApiException.BadRequest("ringTimeout must be between 5 and 180")
        val cidPrefix = AsteriskSanitizer.validateCidPrefix(req.cidPrefix)
        val mohClass = AsteriskSanitizer.validateMohClass(req.mohClass.ifBlank { "default" })
        val ringMusicMode = req.ringMusicMode.uppercase()
        if (ringMusicMode !in allowedRingMusicModes) {
            throw ApiException.BadRequest("ringMusicMode must be RINGBACK or MOH")
        }
        val failover = validateDestination(req.failoverDest, "failoverDest")
        val members = req.memberExtensionIds.distinct()

        db.dbQuery {
            if (RingGroupsTable.selectAll().where { RingGroupsTable.id eq id }.empty()) {
                throw ApiException.NotFound("Ring group not found")
            }
            NumberConflictChecker.assertNumberFree(number, excludeRingGroupId = id)
            if (MohClassesTable.selectAll().where { MohClassesTable.name eq mohClass }.empty()) {
                throw ApiException.BadRequest("MoH class '$mohClass' does not exist")
            }
            validateAnnouncementAudio(req.connectingAudioId, "connectingAudioId")
            validateAnnouncementAudio(req.unavailableAudioId, "unavailableAudioId")
            assertDestinationTargetExists(failover, "failoverDest")
            val extIds = ExtensionsTable.selectAll().map { it[ExtensionsTable.id] }.toSet()
            members.forEach { if (it !in extIds) throw ApiException.BadRequest("Extension id $it does not exist") }
            RingGroupsTable.update({ RingGroupsTable.id eq id }) {
                it[RingGroupsTable.number] = number
                it[RingGroupsTable.name] = name
                it[RingGroupsTable.strategy] = strategy
                it[memberExtensionIdsJson] = json.encodeToString(members)
                it[ringTimeout] = req.ringTimeout
                it[RingGroupsTable.cidPrefix] = cidPrefix
                it[RingGroupsTable.mohClass] = mohClass
                it[RingGroupsTable.ringMusicMode] = ringMusicMode
                it[connectingAudioId] = req.connectingAudioId
                it[unavailableAudioId] = req.unavailableAudioId
                it[voicemailSkipGreeting] = req.voicemailSkipGreeting
                it[failoverDestJson] = json.encodeToString(failover)
                it[enabled] = req.enabled
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            RingGroupsTable.selectAll().where { RingGroupsTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("Ring group not found")
            refs.assertNoReferences("Ring group", refs.referencesToDestination(DestinationType.RING_GROUP, id))
            RingGroupsTable.deleteWhere { RingGroupsTable.id eq id }
        }
        configApply.markDirty()
    }

    private fun validateAnnouncementAudio(audioId: Int?, field: String) {
        if (audioId == null) return
        val row = AudioFilesTable.selectAll().where { AudioFilesTable.id eq audioId }.singleOrNull()
            ?: throw ApiException.BadRequest("$field references non-existent audio file id $audioId")
        if (row[AudioFilesTable.category] != "ANNOUNCEMENT") {
            throw ApiException.BadRequest("$field must reference an ANNOUNCEMENT audio file, not MOH")
        }
    }

    private fun ResultRow.toDto() = RingGroupDto(
        id = this[RingGroupsTable.id],
        number = this[RingGroupsTable.number],
        name = this[RingGroupsTable.name],
        strategy = this[RingGroupsTable.strategy],
        memberExtensionIds = json.decodeFromString(this[RingGroupsTable.memberExtensionIdsJson]),
        ringTimeout = this[RingGroupsTable.ringTimeout],
        cidPrefix = this[RingGroupsTable.cidPrefix],
        mohClass = this[RingGroupsTable.mohClass],
        ringMusicMode = this[RingGroupsTable.ringMusicMode],
        connectingAudioId = this[RingGroupsTable.connectingAudioId],
        unavailableAudioId = this[RingGroupsTable.unavailableAudioId],
        voicemailSkipGreeting = this[RingGroupsTable.voicemailSkipGreeting],
        failoverDest = json.decodeFromString(this[RingGroupsTable.failoverDestJson]),
        enabled = this[RingGroupsTable.enabled],
    )
}

class IvrService(
    private val db: DatabaseFactory,
    private val json: Json,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
) {
    suspend fun list(): List<IvrMenuDto> = db.dbQuery {
        val opts = IvrOptionsTable.selectAll().groupBy(
            { it[IvrOptionsTable.ivrId] },
            { IvrOptionDto(it[IvrOptionsTable.digit], json.decodeFromString(it[IvrOptionsTable.destinationJson])) },
        )
        IvrMenusTable.selectAll().map { it.toDto(opts[it[IvrMenusTable.id]].orEmpty()) }.sortedBy { it.name.lowercase() }
    }

    suspend fun get(id: Int): IvrMenuDto = db.dbQuery {
        val row = IvrMenusTable.selectAll().where { IvrMenusTable.id eq id }
            .singleOrNull() ?: throw ApiException.NotFound("IVR menu not found")
        val opts = IvrOptionsTable.selectAll().where { IvrOptionsTable.ivrId eq id }.map {
            IvrOptionDto(it[IvrOptionsTable.digit], json.decodeFromString(it[IvrOptionsTable.destinationJson]))
        }
        row.toDto(opts)
    }

    suspend fun create(req: IvrMenuRequest): IvrMenuDto {
        val number = req.number?.takeIf { it.isNotBlank() }?.let { AsteriskSanitizer.validateExtensionNumber(it) }
        val name = AsteriskSanitizer.validateName(req.name)
        if (req.timeoutSeconds !in 2..60) throw ApiException.BadRequest("timeoutSeconds must be between 2 and 60")
        if (req.maxRetries !in 1..10) throw ApiException.BadRequest("maxRetries must be between 1 and 10")
        val invalidDest = validateDestination(req.invalidDest, "invalidDest")
        val timeoutDest = validateDestination(req.timeoutDest, "timeoutDest")
        val validatedOpts = validateOptions(req.options)

        val id = db.dbQuery {
            if (number != null) NumberConflictChecker.assertNumberFree(number)
            validateAudioRefs(req.greetingAudioId, req.invalidAudioId, req.timeoutAudioId)
            assertDestinationTargetExists(invalidDest, "invalidDest")
            assertDestinationTargetExists(timeoutDest, "timeoutDest")
            validatedOpts.forEach { assertDestinationTargetExists(it.destination, "options[${it.digit}].destination") }
            val newId = IvrMenusTable.insert {
                it[IvrMenusTable.number] = number
                it[IvrMenusTable.name] = name
                it[greetingAudioId] = req.greetingAudioId
                it[invalidAudioId] = req.invalidAudioId
                it[timeoutAudioId] = req.timeoutAudioId
                it[timeoutSeconds] = req.timeoutSeconds
                it[maxRetries] = req.maxRetries
                it[directDialExtensions] = req.directDialExtensions
                it[invalidDestJson] = json.encodeToString(invalidDest)
                it[timeoutDestJson] = json.encodeToString(timeoutDest)
                it[enabled] = req.enabled
            } get IvrMenusTable.id
            validatedOpts.forEach { opt ->
                IvrOptionsTable.insert {
                    it[ivrId] = newId
                    it[digit] = opt.digit
                    it[destinationJson] = json.encodeToString(opt.destination)
                }
            }
            newId
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun update(id: Int, req: IvrMenuRequest): IvrMenuDto {
        val number = req.number?.takeIf { it.isNotBlank() }?.let { AsteriskSanitizer.validateExtensionNumber(it) }
        val name = AsteriskSanitizer.validateName(req.name)
        if (req.timeoutSeconds !in 2..60) throw ApiException.BadRequest("timeoutSeconds must be between 2 and 60")
        if (req.maxRetries !in 1..10) throw ApiException.BadRequest("maxRetries must be between 1 and 10")
        val invalidDest = validateDestination(req.invalidDest, "invalidDest")
        val timeoutDest = validateDestination(req.timeoutDest, "timeoutDest")
        val validatedOpts = validateOptions(req.options)

        db.dbQuery {
            if (IvrMenusTable.selectAll().where { IvrMenusTable.id eq id }.empty()) {
                throw ApiException.NotFound("IVR menu not found")
            }
            if (number != null) NumberConflictChecker.assertNumberFree(number, excludeIvrId = id)
            validateAudioRefs(req.greetingAudioId, req.invalidAudioId, req.timeoutAudioId)
            assertDestinationTargetExists(invalidDest, "invalidDest")
            assertDestinationTargetExists(timeoutDest, "timeoutDest")
            validatedOpts.forEach { assertDestinationTargetExists(it.destination, "options[${it.digit}].destination") }
            IvrMenusTable.update({ IvrMenusTable.id eq id }) {
                it[IvrMenusTable.number] = number
                it[IvrMenusTable.name] = name
                it[greetingAudioId] = req.greetingAudioId
                it[invalidAudioId] = req.invalidAudioId
                it[timeoutAudioId] = req.timeoutAudioId
                it[timeoutSeconds] = req.timeoutSeconds
                it[maxRetries] = req.maxRetries
                it[directDialExtensions] = req.directDialExtensions
                it[invalidDestJson] = json.encodeToString(invalidDest)
                it[timeoutDestJson] = json.encodeToString(timeoutDest)
                it[enabled] = req.enabled
            }
            IvrOptionsTable.deleteWhere { IvrOptionsTable.ivrId eq id }
            validatedOpts.forEach { opt ->
                IvrOptionsTable.insert {
                    it[ivrId] = id
                    it[digit] = opt.digit
                    it[destinationJson] = json.encodeToString(opt.destination)
                }
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            IvrMenusTable.selectAll().where { IvrMenusTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("IVR menu not found")
            refs.assertNoReferences("IVR menu", refs.referencesToDestination(DestinationType.IVR, id))
            IvrOptionsTable.deleteWhere { IvrOptionsTable.ivrId eq id }
            IvrMenusTable.deleteWhere { IvrMenusTable.id eq id }
        }
        configApply.markDirty()
    }

    private fun validateOptions(options: List<IvrOptionDto>): List<IvrOptionDto> {
        val seen = mutableSetOf<String>()
        return options.map { opt ->
            val digit = AsteriskSanitizer.validateIvrDigit(opt.digit)
            if (!seen.add(digit)) throw ApiException.BadRequest("Duplicate IVR digit '$digit'")
            IvrOptionDto(digit, validateDestination(opt.destination, "options[$digit].destination"))
        }
    }

    private fun validateAudioRefs(vararg ids: Int?) {
        ids.filterNotNull().forEach { audioId ->
            val row = AudioFilesTable.selectAll().where { AudioFilesTable.id eq audioId }.singleOrNull()
                ?: throw ApiException.BadRequest("Audio file id $audioId does not exist")
            if (row[AudioFilesTable.category] != "ANNOUNCEMENT") {
                throw ApiException.BadRequest("IVR audio file id $audioId must have category ANNOUNCEMENT, not MOH")
            }
        }
    }

    private fun ResultRow.toDto(opts: List<IvrOptionDto>) = IvrMenuDto(
        id = this[IvrMenusTable.id],
        number = this[IvrMenusTable.number],
        name = this[IvrMenusTable.name],
        greetingAudioId = this[IvrMenusTable.greetingAudioId],
        invalidAudioId = this[IvrMenusTable.invalidAudioId],
        timeoutAudioId = this[IvrMenusTable.timeoutAudioId],
        timeoutSeconds = this[IvrMenusTable.timeoutSeconds],
        maxRetries = this[IvrMenusTable.maxRetries],
        directDialExtensions = this[IvrMenusTable.directDialExtensions],
        invalidDest = json.decodeFromString(this[IvrMenusTable.invalidDestJson]),
        timeoutDest = json.decodeFromString(this[IvrMenusTable.timeoutDestJson]),
        options = opts.sortedBy { it.digit },
        enabled = this[IvrMenusTable.enabled],
    )
}

class TimeGroupService(
    private val db: DatabaseFactory,
    private val json: Json,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
) {
    suspend fun list(): List<TimeGroupDto> = db.dbQuery {
        TimeGroupsTable.selectAll().map { it.toDto() }.sortedBy { it.name.lowercase() }
    }

    suspend fun get(id: Int): TimeGroupDto = db.dbQuery {
        TimeGroupsTable.selectAll().where { TimeGroupsTable.id eq id }
            .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Time group not found")
    }

    suspend fun create(req: TimeGroupRequest): TimeGroupDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val rules = validateRules(req.rules)
        val id = db.dbQuery {
            if (!TimeGroupsTable.selectAll().where { TimeGroupsTable.name eq name }.empty()) {
                throw ApiException.Conflict("Time group '$name' already exists")
            }
            TimeGroupsTable.insert {
                it[TimeGroupsTable.name] = name
                it[rulesJson] = json.encodeToString(rules)
            } get TimeGroupsTable.id
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun update(id: Int, req: TimeGroupRequest): TimeGroupDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val rules = validateRules(req.rules)
        db.dbQuery {
            if (TimeGroupsTable.selectAll().where { TimeGroupsTable.id eq id }.empty()) {
                throw ApiException.NotFound("Time group not found")
            }
            TimeGroupsTable.selectAll().where { TimeGroupsTable.name eq name }.firstOrNull()?.let {
                if (it[TimeGroupsTable.id] != id) throw ApiException.Conflict("Time group '$name' already exists")
            }
            TimeGroupsTable.update({ TimeGroupsTable.id eq id }) {
                it[TimeGroupsTable.name] = name
                it[rulesJson] = json.encodeToString(rules)
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            TimeGroupsTable.selectAll().where { TimeGroupsTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("Time group not found")
            refs.assertNoReferences("Time group", refs.referencesToTimeGroup(id))
            TimeGroupsTable.deleteWhere { TimeGroupsTable.id eq id }
        }
        configApply.markDirty()
    }

    private fun validateRules(rules: List<TimeRuleDto>): List<TimeRuleDto> {
        if (rules.isEmpty()) throw ApiException.BadRequest("At least one time rule is required")
        return rules.map { rule ->
            TimeRuleDto(
                startTime = AsteriskSanitizer.validateTimeHHMM(rule.startTime, "startTime"),
                endTime = AsteriskSanitizer.validateTimeHHMM(rule.endTime, "endTime"),
                daysOfWeek = AsteriskSanitizer.validateDaysOfWeek(rule.daysOfWeek),
            )
        }
    }

    private fun ResultRow.toDto() = TimeGroupDto(
        id = this[TimeGroupsTable.id],
        name = this[TimeGroupsTable.name],
        rules = json.decodeFromString(this[TimeGroupsTable.rulesJson]),
    )
}

class HolidayService(
    private val db: DatabaseFactory,
    private val configApply: ConfigApplyService,
) {
    suspend fun list(): List<HolidayDto> = db.dbQuery {
        HolidaysTable.selectAll().map { it.toDto() }.sortedBy { it.date }
    }

    suspend fun create(req: HolidayRequest): HolidayDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val date = AsteriskSanitizer.validateIsoDate(req.date)
        val id = db.dbQuery {
            HolidaysTable.insert {
                it[HolidaysTable.name] = name
                it[HolidaysTable.date] = date
                it[recurring] = req.recurring
            } get HolidaysTable.id
        }
        configApply.markDirty()
        return HolidayDto(id, name, date, req.recurring)
    }

    suspend fun update(id: Int, req: HolidayRequest): HolidayDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val date = AsteriskSanitizer.validateIsoDate(req.date)
        db.dbQuery {
            val updated = HolidaysTable.update({ HolidaysTable.id eq id }) {
                it[HolidaysTable.name] = name
                it[HolidaysTable.date] = date
                it[recurring] = req.recurring
            }
            if (updated == 0) throw ApiException.NotFound("Holiday not found")
        }
        configApply.markDirty()
        return HolidayDto(id, name, date, req.recurring)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            val deleted = HolidaysTable.deleteWhere { HolidaysTable.id eq id }
            if (deleted == 0) throw ApiException.NotFound("Holiday not found")
        }
        configApply.markDirty()
    }

    suspend fun importGermanPreset(year: Int): List<HolidayDto> {
        if (year !in 1970..2100) throw ApiException.BadRequest("Year must be between 1970 and 2100")
        val entries = GermanHolidays.nationwide(year)
        val all = db.dbQuery {
            val existing = HolidaysTable.selectAll().map { row ->
                Triple(row[HolidaysTable.name], row[HolidaysTable.date], row[HolidaysTable.recurring])
            }.toSet()
            entries.forEach { entry ->
                val alreadyExists = if (entry.recurring) {
                    val mmdd = entry.date.substring(5)
                    existing.any { it.third && it.second.substring(5) == mmdd } ||
                        existing.any { it.first == entry.name && it.second == entry.date }
                } else {
                    existing.any { it.second == entry.date && it.first == entry.name }
                }
                if (!alreadyExists) {
                    HolidaysTable.insert {
                        it[name] = entry.name
                        it[date] = entry.date
                        it[recurring] = entry.recurring
                    }
                }
            }
            HolidaysTable.selectAll().map { it.toDto() }.sortedBy { it.date }
        }
        configApply.markDirty()
        return all
    }

    private fun ResultRow.toDto() = HolidayDto(
        id = this[HolidaysTable.id],
        name = this[HolidaysTable.name],
        date = this[HolidaysTable.date],
        recurring = this[HolidaysTable.recurring],
    )
}

class TimeConditionService(
    private val db: DatabaseFactory,
    private val json: Json,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
) {
    private val allowedOverrides = setOf("AUTO", "FORCE_OPEN", "FORCE_CLOSED")

    suspend fun list(): List<TimeConditionDto> = db.dbQuery {
        TimeConditionsTable.selectAll().map { it.toDto() }.sortedBy { it.name.lowercase() }
    }

    suspend fun get(id: Int): TimeConditionDto = db.dbQuery {
        TimeConditionsTable.selectAll().where { TimeConditionsTable.id eq id }
            .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Time condition not found")
    }

    suspend fun create(req: TimeConditionRequest): TimeConditionDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val override = req.manualOverride.uppercase()
        if (override !in allowedOverrides) throw ApiException.BadRequest("Invalid manualOverride")
        val matchDest = validateDestination(req.matchDest, "matchDest")
        val noMatchDest = validateDestination(req.noMatchDest, "noMatchDest")

        val id = db.dbQuery {
            if (!TimeConditionsTable.selectAll().where { TimeConditionsTable.name eq name }.empty()) {
                throw ApiException.Conflict("Time condition '$name' already exists")
            }
            if (req.timeGroupId != null && TimeGroupsTable.selectAll().where { TimeGroupsTable.id eq req.timeGroupId }.empty()) {
                throw ApiException.BadRequest("Referenced time group does not exist")
            }
            assertDestinationTargetExists(matchDest, "matchDest")
            assertDestinationTargetExists(noMatchDest, "noMatchDest")
            TimeConditionsTable.insert {
                it[TimeConditionsTable.name] = name
                it[timeGroupId] = req.timeGroupId
                it[useHolidays] = req.useHolidays
                it[manualOverride] = override
                it[matchDestJson] = json.encodeToString(matchDest)
                it[noMatchDestJson] = json.encodeToString(noMatchDest)
            } get TimeConditionsTable.id
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun update(id: Int, req: TimeConditionRequest): TimeConditionDto {
        val name = AsteriskSanitizer.validateName(req.name)
        val override = req.manualOverride.uppercase()
        if (override !in allowedOverrides) throw ApiException.BadRequest("Invalid manualOverride")
        val matchDest = validateDestination(req.matchDest, "matchDest")
        val noMatchDest = validateDestination(req.noMatchDest, "noMatchDest")

        db.dbQuery {
            if (TimeConditionsTable.selectAll().where { TimeConditionsTable.id eq id }.empty()) {
                throw ApiException.NotFound("Time condition not found")
            }
            TimeConditionsTable.selectAll().where { TimeConditionsTable.name eq name }.firstOrNull()?.let {
                if (it[TimeConditionsTable.id] != id) throw ApiException.Conflict("Time condition '$name' already exists")
            }
            if (req.timeGroupId != null && TimeGroupsTable.selectAll().where { TimeGroupsTable.id eq req.timeGroupId }.empty()) {
                throw ApiException.BadRequest("Referenced time group does not exist")
            }
            assertDestinationTargetExists(matchDest, "matchDest")
            assertDestinationTargetExists(noMatchDest, "noMatchDest")
            TimeConditionsTable.update({ TimeConditionsTable.id eq id }) {
                it[TimeConditionsTable.name] = name
                it[timeGroupId] = req.timeGroupId
                it[useHolidays] = req.useHolidays
                it[manualOverride] = override
                it[matchDestJson] = json.encodeToString(matchDest)
                it[noMatchDestJson] = json.encodeToString(noMatchDest)
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun setOverride(id: Int, manualOverride: String): TimeConditionDto {
        val override = manualOverride.uppercase()
        if (override !in allowedOverrides) throw ApiException.BadRequest("Invalid manualOverride")
        db.dbQuery {
            val updated = TimeConditionsTable.update({ TimeConditionsTable.id eq id }) {
                it[TimeConditionsTable.manualOverride] = override
            }
            if (updated == 0) throw ApiException.NotFound("Time condition not found")
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            TimeConditionsTable.selectAll().where { TimeConditionsTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("Time condition not found")
            refs.assertNoReferences("Time condition", refs.referencesToDestination(DestinationType.TIME_CONDITION, id))
            TimeConditionsTable.deleteWhere { TimeConditionsTable.id eq id }
        }
        configApply.markDirty()
    }

    private fun ResultRow.toDto() = TimeConditionDto(
        id = this[TimeConditionsTable.id],
        name = this[TimeConditionsTable.name],
        timeGroupId = this[TimeConditionsTable.timeGroupId],
        useHolidays = this[TimeConditionsTable.useHolidays],
        manualOverride = this[TimeConditionsTable.manualOverride],
        matchDest = json.decodeFromString(this[TimeConditionsTable.matchDestJson]),
        noMatchDest = json.decodeFromString(this[TimeConditionsTable.noMatchDestJson]),
    )
}

class QueueService(
    private val db: DatabaseFactory,
    private val json: Json,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
) {
    private val allowedStrategies = setOf("ringall", "leastrecent", "fewestcalls", "random", "rrmemory", "linear")

    suspend fun list(): List<QueueDto> = db.dbQuery {
        val exts = ExtensionsTable.selectAll().associate {
            it[ExtensionsTable.id] to (it[ExtensionsTable.number] to it[ExtensionsTable.name])
        }
        val membersByQ = QueueMembersTable.selectAll().groupBy(
            { it[QueueMembersTable.queueId] },
            {
                val extId = it[QueueMembersTable.extensionId]
                val info = exts[extId]
                QueueMemberDto(extId, info?.first, info?.second, it[QueueMembersTable.penalty])
            },
        )
        QueuesTable.selectAll().map { it.toDto(membersByQ[it[QueuesTable.id]].orEmpty()) }.sortedBy { it.number }
    }

    suspend fun get(id: Int): QueueDto = db.dbQuery {
        val row = QueuesTable.selectAll().where { QueuesTable.id eq id }
            .singleOrNull() ?: throw ApiException.NotFound("Queue not found")
        val exts = ExtensionsTable.selectAll().associate {
            it[ExtensionsTable.id] to (it[ExtensionsTable.number] to it[ExtensionsTable.name])
        }
        val members = QueueMembersTable.selectAll().where { QueueMembersTable.queueId eq id }.map {
            val extId = it[QueueMembersTable.extensionId]
            val info = exts[extId]
            QueueMemberDto(extId, info?.first, info?.second, it[QueueMembersTable.penalty])
        }
        row.toDto(members)
    }

    suspend fun create(req: QueueRequest): QueueDto {
        val number = AsteriskSanitizer.validateExtensionNumber(req.number)
        val name = AsteriskSanitizer.validateName(req.name)
        val strategy = req.strategy.lowercase()
        if (strategy !in allowedStrategies) throw ApiException.BadRequest("Invalid queue strategy")
        val mohClass = AsteriskSanitizer.validateMohClass(req.mohClass.ifBlank { "default" })
        if (req.memberTimeout !in 5..120) throw ApiException.BadRequest("memberTimeout must be between 5 and 120")
        if (req.wrapupTime !in 0..300) throw ApiException.BadRequest("wrapupTime must be between 0 and 300")
        if (req.maxWaitSeconds !in 0..3600) throw ApiException.BadRequest("maxWaitSeconds must be between 0 and 3600")
        if (req.announceFrequency !in 0..600) throw ApiException.BadRequest("announceFrequency must be between 0 and 600")
        val failover = validateDestination(req.failoverDest, "failoverDest")

        val id = db.dbQuery {
            NumberConflictChecker.assertNumberFree(number)
            if (MohClassesTable.selectAll().where { MohClassesTable.name eq mohClass }.empty()) {
                throw ApiException.BadRequest("MoH class '$mohClass' does not exist")
            }
            assertDestinationTargetExists(failover, "failoverDest")
            val extIds = ExtensionsTable.selectAll().map { it[ExtensionsTable.id] }.toSet()
            req.members.forEach {
                if (it.extensionId !in extIds) throw ApiException.BadRequest("Extension id ${it.extensionId} does not exist")
                if (it.penalty !in 0..100) throw ApiException.BadRequest("penalty must be between 0 and 100")
            }
            val newId = QueuesTable.insert {
                it[QueuesTable.number] = number
                it[QueuesTable.name] = name
                it[QueuesTable.strategy] = strategy
                it[QueuesTable.mohClass] = mohClass
                it[memberTimeout] = req.memberTimeout
                it[wrapupTime] = req.wrapupTime
                it[maxWaitSeconds] = req.maxWaitSeconds
                it[announceFrequency] = req.announceFrequency
                it[announcePosition] = req.announcePosition
                it[joinEmpty] = req.joinEmpty
                it[leaveWhenEmpty] = req.leaveWhenEmpty
                it[failoverDestJson] = json.encodeToString(failover)
                it[enabled] = req.enabled
            } get QueuesTable.id
            req.members.distinctBy { it.extensionId }.forEach { member ->
                QueueMembersTable.insert {
                    it[queueId] = newId
                    it[extensionId] = member.extensionId
                    it[penalty] = member.penalty
                }
            }
            newId
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun update(id: Int, req: QueueRequest): QueueDto {
        val number = AsteriskSanitizer.validateExtensionNumber(req.number)
        val name = AsteriskSanitizer.validateName(req.name)
        val strategy = req.strategy.lowercase()
        if (strategy !in allowedStrategies) throw ApiException.BadRequest("Invalid queue strategy")
        val mohClass = AsteriskSanitizer.validateMohClass(req.mohClass.ifBlank { "default" })
        if (req.memberTimeout !in 5..120) throw ApiException.BadRequest("memberTimeout must be between 5 and 120")
        if (req.wrapupTime !in 0..300) throw ApiException.BadRequest("wrapupTime must be between 0 and 300")
        if (req.maxWaitSeconds !in 0..3600) throw ApiException.BadRequest("maxWaitSeconds must be between 0 and 3600")
        if (req.announceFrequency !in 0..600) throw ApiException.BadRequest("announceFrequency must be between 0 and 600")
        val failover = validateDestination(req.failoverDest, "failoverDest")

        db.dbQuery {
            if (QueuesTable.selectAll().where { QueuesTable.id eq id }.empty()) {
                throw ApiException.NotFound("Queue not found")
            }
            NumberConflictChecker.assertNumberFree(number, excludeQueueId = id)
            if (MohClassesTable.selectAll().where { MohClassesTable.name eq mohClass }.empty()) {
                throw ApiException.BadRequest("MoH class '$mohClass' does not exist")
            }
            assertDestinationTargetExists(failover, "failoverDest")
            val extIds = ExtensionsTable.selectAll().map { it[ExtensionsTable.id] }.toSet()
            req.members.forEach {
                if (it.extensionId !in extIds) throw ApiException.BadRequest("Extension id ${it.extensionId} does not exist")
                if (it.penalty !in 0..100) throw ApiException.BadRequest("penalty must be between 0 and 100")
            }
            QueuesTable.update({ QueuesTable.id eq id }) {
                it[QueuesTable.number] = number
                it[QueuesTable.name] = name
                it[QueuesTable.strategy] = strategy
                it[QueuesTable.mohClass] = mohClass
                it[memberTimeout] = req.memberTimeout
                it[wrapupTime] = req.wrapupTime
                it[maxWaitSeconds] = req.maxWaitSeconds
                it[announceFrequency] = req.announceFrequency
                it[announcePosition] = req.announcePosition
                it[joinEmpty] = req.joinEmpty
                it[leaveWhenEmpty] = req.leaveWhenEmpty
                it[failoverDestJson] = json.encodeToString(failover)
                it[enabled] = req.enabled
            }
            QueueMembersTable.deleteWhere { QueueMembersTable.queueId eq id }
            req.members.distinctBy { it.extensionId }.forEach { member ->
                QueueMembersTable.insert {
                    it[queueId] = id
                    it[extensionId] = member.extensionId
                    it[penalty] = member.penalty
                }
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            QueuesTable.selectAll().where { QueuesTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("Queue not found")
            refs.assertNoReferences("Queue", refs.referencesToDestination(DestinationType.QUEUE, id))
            QueueMembersTable.deleteWhere { QueueMembersTable.queueId eq id }
            QueuesTable.deleteWhere { QueuesTable.id eq id }
        }
        configApply.markDirty()
    }

    private fun ResultRow.toDto(members: List<QueueMemberDto>) = QueueDto(
        id = this[QueuesTable.id],
        number = this[QueuesTable.number],
        name = this[QueuesTable.name],
        strategy = this[QueuesTable.strategy],
        mohClass = this[QueuesTable.mohClass],
        memberTimeout = this[QueuesTable.memberTimeout],
        wrapupTime = this[QueuesTable.wrapupTime],
        maxWaitSeconds = this[QueuesTable.maxWaitSeconds],
        announceFrequency = this[QueuesTable.announceFrequency],
        announcePosition = this[QueuesTable.announcePosition],
        joinEmpty = this[QueuesTable.joinEmpty],
        leaveWhenEmpty = this[QueuesTable.leaveWhenEmpty],
        failoverDest = json.decodeFromString(this[QueuesTable.failoverDestJson]),
        members = members.sortedBy { it.penalty },
        enabled = this[QueuesTable.enabled],
    )
}

class ConferenceService(
    private val db: DatabaseFactory,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
) {
    suspend fun list(): List<ConferenceDto> = db.dbQuery {
        ConferencesTable.selectAll().map { it.toDto() }.sortedBy { it.number }
    }

    suspend fun get(id: Int): ConferenceDto = db.dbQuery {
        ConferencesTable.selectAll().where { ConferencesTable.id eq id }
            .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Conference not found")
    }

    suspend fun findByNumber(number: String): ConferenceDto = db.dbQuery {
        ConferencesTable.selectAll().where { ConferencesTable.number eq number }
            .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Conference '$number' not found")
    }

    suspend fun create(req: ConferenceRequest): ConferenceDto {
        val number = AsteriskSanitizer.validateExtensionNumber(req.number)
        val name = AsteriskSanitizer.validateName(req.name)
        val userPin = AsteriskSanitizer.validatePin(req.userPin, "userPin")
        val adminPin = AsteriskSanitizer.validatePin(req.adminPin, "adminPin")
        if (req.maxMembers !in 2..500) throw ApiException.BadRequest("maxMembers must be between 2 and 500")
        val id = db.dbQuery {
            NumberConflictChecker.assertNumberFree(number)
            ConferencesTable.insert {
                it[ConferencesTable.number] = number
                it[ConferencesTable.name] = name
                it[ConferencesTable.userPin] = userPin
                it[ConferencesTable.adminPin] = adminPin
                it[waitForAdmin] = req.waitForAdmin
                it[startMuted] = req.startMuted
                it[maxMembers] = req.maxMembers
                it[enabled] = req.enabled
            } get ConferencesTable.id
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun update(id: Int, req: ConferenceRequest): ConferenceDto {
        val number = AsteriskSanitizer.validateExtensionNumber(req.number)
        val name = AsteriskSanitizer.validateName(req.name)
        val userPin = AsteriskSanitizer.validatePin(req.userPin, "userPin")
        val adminPin = AsteriskSanitizer.validatePin(req.adminPin, "adminPin")
        if (req.maxMembers !in 2..500) throw ApiException.BadRequest("maxMembers must be between 2 and 500")
        db.dbQuery {
            if (ConferencesTable.selectAll().where { ConferencesTable.id eq id }.empty()) {
                throw ApiException.NotFound("Conference not found")
            }
            NumberConflictChecker.assertNumberFree(number, excludeConferenceId = id)
            ConferencesTable.update({ ConferencesTable.id eq id }) {
                it[ConferencesTable.number] = number
                it[ConferencesTable.name] = name
                it[ConferencesTable.userPin] = userPin
                it[ConferencesTable.adminPin] = adminPin
                it[waitForAdmin] = req.waitForAdmin
                it[startMuted] = req.startMuted
                it[maxMembers] = req.maxMembers
                it[enabled] = req.enabled
            }
        }
        configApply.markDirty()
        return get(id)
    }

    suspend fun delete(id: Int) {
        db.dbQuery {
            ConferencesTable.selectAll().where { ConferencesTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("Conference not found")
            refs.assertNoReferences("Conference", refs.referencesToDestination(DestinationType.CONFERENCE, id))
            ConferencesTable.deleteWhere { ConferencesTable.id eq id }
        }
        configApply.markDirty()
    }

    private fun ResultRow.toDto() = ConferenceDto(
        id = this[ConferencesTable.id],
        number = this[ConferencesTable.number],
        name = this[ConferencesTable.name],
        userPin = this[ConferencesTable.userPin],
        adminPin = this[ConferencesTable.adminPin],
        waitForAdmin = this[ConferencesTable.waitForAdmin],
        startMuted = this[ConferencesTable.startMuted],
        maxMembers = this[ConferencesTable.maxMembers],
        enabled = this[ConferencesTable.enabled],
    )
}

class MohClassService(
    private val config: AppConfig,
    private val db: DatabaseFactory,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
) {
    private val allowedModes = setOf("files", "sort=alpha", "sort=random", "custom")

    suspend fun list(): List<MohClassDto> = db.dbQuery {
        MohClassesTable.selectAll().map {
            MohClassDto(it[MohClassesTable.id], it[MohClassesTable.name], it[MohClassesTable.mode])
        }.sortedBy { it.name.lowercase() }
    }

    suspend fun create(req: MohClassRequest): MohClassDto {
        val name = AsteriskSanitizer.validateMohClass(req.name, "name")
        val mode = req.mode.trim().lowercase()
        if (mode !in allowedModes) {
            throw ApiException.BadRequest("Invalid MoH mode '$mode'. Allowed: ${allowedModes.joinToString(",")}")
        }
        val id = db.dbQuery {
            if (!MohClassesTable.selectAll().where { MohClassesTable.name eq name }.empty()) {
                throw ApiException.Conflict("MoH class '$name' already exists")
            }
            MohClassesTable.insert {
                it[MohClassesTable.name] = name
                it[MohClassesTable.mode] = mode
            } get MohClassesTable.id
        }
        runCatching { Files.createDirectories(config.mohDir.resolve(name)) }
        configApply.markDirty()
        return MohClassDto(id, name, mode)
    }

    suspend fun delete(id: Int) {
        val deletedName = db.dbQuery {
            val row = MohClassesTable.selectAll().where { MohClassesTable.id eq id }
                .singleOrNull() ?: throw ApiException.NotFound("MoH class not found")
            val name = row[MohClassesTable.name]
            if (name == "default") {
                throw ApiException.BadRequest("The default Music on Hold class cannot be deleted")
            }
            refs.assertNoReferences("MoH class", refs.referencesToMohClass(name))
            MohClassesTable.deleteWhere { MohClassesTable.id eq id }
            name
        }
        // BUG-55: Remove empty MoH directory on delete
        runCatching {
            val dir = AsteriskSanitizer.assertContainedPath(config.mohDir, config.mohDir.resolve(deletedName))
            if (Files.isDirectory(dir) && Files.list(dir).use { it.findAny().isEmpty }) {
                Files.deleteIfExists(dir)
            }
        }
        configApply.markDirty()
    }
}
