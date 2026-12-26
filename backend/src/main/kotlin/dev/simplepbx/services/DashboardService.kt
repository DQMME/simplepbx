package dev.simplepbx.services

import dev.simplepbx.asterisk.LiveStateService
import dev.simplepbx.db.CdrRecordsTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.db.ExtensionsTable
import dev.simplepbx.db.SipTrunksTable
import dev.simplepbx.db.SystemSettingsTable
import dev.simplepbx.domain.CdrRecordDto
import dev.simplepbx.domain.DashboardDto
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.time.LocalDate
import java.time.ZoneId

class DashboardService(
    private val db: DatabaseFactory,
    private val liveState: LiveStateService,
    private val voicemail: VoicemailService,
) {
    suspend fun getDashboard(): DashboardDto {
        val live = liveState.state.value
        val unreadVm = runCatching { voicemail.unreadCount() }.getOrDefault(0)
        return db.dbQuery {
            val settings = SystemSettingsTable.selectAll().single()
            val tz = runCatching { ZoneId.of(settings[SystemSettingsTable.timezone]) }.getOrDefault(ZoneId.of("Europe/Berlin"))
            val today = LocalDate.now(tz)
            val todayStart = today.toString()
            val tomorrowStart = today.plusDays(1).toString()

            val extCount = ExtensionsTable.selectAll().count().toInt()
            val trunkCount = SipTrunksTable.selectAll().count().toInt()

            // BUG-40: Aggregate counts directly in SQL instead of loading all CDR rows into heap
            val callsToday = CdrRecordsTable.selectAll()
                .where { CdrRecordsTable.startTime greaterEq todayStart }
                .andWhere { CdrRecordsTable.startTime less tomorrowStart }
                .count()
            val answeredToday = CdrRecordsTable.selectAll()
                .where { CdrRecordsTable.startTime greaterEq todayStart }
                .andWhere { CdrRecordsTable.startTime less tomorrowStart }
                .andWhere { CdrRecordsTable.disposition eq "ANSWERED" }
                .count()
            val missedToday = CdrRecordsTable.selectAll()
                .where { CdrRecordsTable.startTime greaterEq todayStart }
                .andWhere { CdrRecordsTable.startTime less tomorrowStart }
                .andWhere { CdrRecordsTable.direction eq "INBOUND" }
                .andWhere { CdrRecordsTable.disposition neq "ANSWERED" }
                .count()

            val recent = CdrRecordsTable.selectAll()
                .orderBy(CdrRecordsTable.startTime to SortOrder.DESC, CdrRecordsTable.id to SortOrder.DESC)
                .limit(10)
                .map { row ->
                    CdrRecordDto(
                        id = row[CdrRecordsTable.id],
                        uniqueId = row[CdrRecordsTable.uniqueId],
                        startTime = row[CdrRecordsTable.startTime],
                        answerTime = row[CdrRecordsTable.answerTime],
                        endTime = row[CdrRecordsTable.endTime],
                        src = row[CdrRecordsTable.src],
                        dst = row[CdrRecordsTable.dst],
                        direction = row[CdrRecordsTable.direction],
                        disposition = row[CdrRecordsTable.disposition],
                        durationSeconds = row[CdrRecordsTable.durationSeconds],
                        billsec = row[CdrRecordsTable.billsec],
                        trunkName = row[CdrRecordsTable.trunkName],
                        userfield = row[CdrRecordsTable.userfield],
                    )
                }

            DashboardDto(
                amiConnected = live.amiConnected,
                configDirty = settings[SystemSettingsTable.configDirty],
                lastAppliedAt = settings[SystemSettingsTable.lastAppliedAt],
                extensionCount = extCount,
                onlineExtensions = live.endpoints.count { it.status == "ONLINE" },
                trunkCount = trunkCount,
                registeredTrunks = live.trunks.count {
                    it.status.equals("Registered", ignoreCase = true) ||
                        it.status.equals("Reachable", ignoreCase = true)
                },
                activeCallCount = live.activeCalls.size,
                unreadVoicemails = unreadVm,
                callsToday = callsToday,
                answeredToday = answeredToday,
                missedToday = missedToday,
                recentCalls = recent,
            )
        }
    }
}
