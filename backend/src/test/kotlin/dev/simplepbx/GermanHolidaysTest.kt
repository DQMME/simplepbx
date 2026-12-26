package dev.simplepbx

import dev.simplepbx.domain.GermanHolidays
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GermanHolidaysTest {
    @Test
    fun `computes accurate Easter Sunday dates`() {
        assertEquals(LocalDate.of(2024, 3, 31), GermanHolidays.easterSunday(2024))
        assertEquals(LocalDate.of(2025, 4, 20), GermanHolidays.easterSunday(2025))
        assertEquals(LocalDate.of(2026, 4, 5), GermanHolidays.easterSunday(2026))
        assertEquals(LocalDate.of(2027, 3, 28), GermanHolidays.easterSunday(2027))
    }

    @Test
    fun `returns all 9 nationwide German holidays for 2026`() {
        val holidays = GermanHolidays.nationwide(2026)
        assertEquals(9, holidays.size)
        val byName = holidays.associateBy { it.name }
        assertEquals("2026-01-01", byName["Neujahr"]?.date)
        assertEquals("2026-04-03", byName["Karfreitag"]?.date)
        assertEquals("2026-04-06", byName["Ostermontag"]?.date)
        assertEquals("2026-05-01", byName["Tag der Arbeit"]?.date)
        assertEquals("2026-05-14", byName["Christi Himmelfahrt"]?.date)
        assertEquals("2026-05-25", byName["Pfingstmontag"]?.date)
        assertEquals("2026-10-03", byName["Tag der Deutschen Einheit"]?.date)
        assertEquals("2026-12-25", byName["1. Weihnachtstag"]?.date)
        assertEquals("2026-12-26", byName["2. Weihnachtstag"]?.date)
        assertTrue(byName["Neujahr"]!!.recurring)
        assertTrue(!byName["Karfreitag"]!!.recurring)
    }
}
