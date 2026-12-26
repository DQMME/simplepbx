package dev.simplepbx.services

import dev.simplepbx.db.CdrRecordsTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.CdrRecordDto
import dev.simplepbx.domain.PagedCdrResponse
import dev.simplepbx.security.AsteriskSanitizer
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.lowerCase
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.time.LocalDate

data class CdrFilter(
    val direction: String? = null,
    val disposition: String? = null,
    val search: String? = null,
    val from: String? = null,
    val to: String? = null,
    val page: Int = 1,
    val pageSize: Int = 50,
)

class CdrService(private val db: DatabaseFactory) {
    suspend fun query(filter: CdrFilter): PagedCdrResponse = db.dbQuery {
        val page = filter.page.coerceAtLeast(1)
        val pageSize = filter.pageSize.coerceIn(1, 200)
        val baseQuery = buildFilteredQuery(filter)
        val total = baseQuery.count()
        val items = buildFilteredQuery(filter)
            .orderBy(CdrRecordsTable.startTime to SortOrder.DESC, CdrRecordsTable.id to SortOrder.DESC)
            .limit(pageSize)
            .offset(((page - 1) * pageSize).toLong())
            .map { it.toDto() }
        PagedCdrResponse(items = items, total = total, page = page, pageSize = pageSize)
    }

    suspend fun exportCsv(filter: CdrFilter): String = db.dbQuery {
        val rows = buildFilteredQuery(filter)
            .orderBy(CdrRecordsTable.startTime to SortOrder.DESC, CdrRecordsTable.id to SortOrder.DESC)
            .limit(MAX_CSV_EXPORT_ROWS)
            .map { it.toDto() }
        buildString {
            appendLine("StartTime,Direction,Source,Destination,Disposition,DurationSeconds,BillableSeconds,Trunk,Userfield")
            rows.forEach { r ->
                append(AsteriskSanitizer.sanitizeCsvField(r.startTime)).append(',')
                append(AsteriskSanitizer.sanitizeCsvField(r.direction)).append(',')
                append(AsteriskSanitizer.sanitizeCsvField(r.src)).append(',')
                append(AsteriskSanitizer.sanitizeCsvField(r.dst)).append(',')
                append(AsteriskSanitizer.sanitizeCsvField(r.disposition)).append(',')
                append(r.durationSeconds).append(',')
                append(r.billsec).append(',')
                append(AsteriskSanitizer.sanitizeCsvField(r.trunkName)).append(',')
                appendLine(AsteriskSanitizer.sanitizeCsvField(r.userfield))
            }
        }
    }

    /**
     * BUG-10 & BUG-40: Push filtering, counting, and pagination into SQL; handle inclusive YYYY-MM-DD end dates.
     */
    private fun buildFilteredQuery(filter: CdrFilter): Query {
        var query = CdrRecordsTable.selectAll()
        val dir = filter.direction?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "ALL" }
        val disp = filter.disposition?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "ALL" }
        val search = filter.search?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val from = filter.from?.trim()?.takeIf { it.isNotEmpty() }
        val to = filter.to?.trim()?.takeIf { it.isNotEmpty() }

        if (dir != null) {
            query = query.andWhere { CdrRecordsTable.direction eq dir }
        }
        if (disp != null) {
            query = query.andWhere { CdrRecordsTable.disposition eq disp }
        }
        if (from != null) {
            query = query.andWhere { CdrRecordsTable.startTime greaterEq from }
        }
        if (to != null) {
            val nextDay = if (DATE_ONLY_REGEX.matches(to)) {
                runCatching { LocalDate.parse(to).plusDays(1).toString() }.getOrNull()
            } else {
                null
            }
            query = if (nextDay != null) {
                query.andWhere { CdrRecordsTable.startTime less nextDay }
            } else {
                query.andWhere { CdrRecordsTable.startTime lessEq to }
            }
        }
        if (search != null) {
            val escaped = search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val pattern = "%$escaped%"
            query = query.andWhere {
                (CdrRecordsTable.src.lowerCase() like pattern) or
                    (CdrRecordsTable.dst.lowerCase() like pattern) or
                    (CdrRecordsTable.trunkName.lowerCase() like pattern) or
                    (CdrRecordsTable.userfield.lowerCase() like pattern)
            }
        }
        return query
    }

    private fun ResultRow.toDto() = CdrRecordDto(
        id = this[CdrRecordsTable.id],
        uniqueId = this[CdrRecordsTable.uniqueId],
        startTime = this[CdrRecordsTable.startTime],
        answerTime = this[CdrRecordsTable.answerTime],
        endTime = this[CdrRecordsTable.endTime],
        src = this[CdrRecordsTable.src],
        dst = this[CdrRecordsTable.dst],
        direction = this[CdrRecordsTable.direction],
        disposition = this[CdrRecordsTable.disposition],
        durationSeconds = this[CdrRecordsTable.durationSeconds],
        billsec = this[CdrRecordsTable.billsec],
        trunkName = this[CdrRecordsTable.trunkName],
        userfield = this[CdrRecordsTable.userfield],
    )

    companion object {
        private val DATE_ONLY_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        private const val MAX_CSV_EXPORT_ROWS = 50_000
    }
}
