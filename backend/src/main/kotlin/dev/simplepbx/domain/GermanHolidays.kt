package dev.simplepbx.domain

import java.time.LocalDate

data class HolidayPresetEntry(
    val name: String,
    val date: String,
    val recurring: Boolean,
)

object GermanHolidays {
    /**
     * Exact Anonymous Gregorian (Meeus/Jones/Butcher) Easter Sunday calculation.
     */
    fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = ((h + l - 7 * m + 114) % 31) + 1
        return LocalDate.of(year, month, day)
    }

    fun nationwide(year: Int): List<HolidayPresetEntry> {
        require(year in 1970..2100) { "Year must be between 1970 and 2100" }
        val easter = easterSunday(year)
        return listOf(
            HolidayPresetEntry("Neujahr", LocalDate.of(year, 1, 1).toString(), recurring = true),
            HolidayPresetEntry("Karfreitag", easter.minusDays(2).toString(), recurring = false),
            HolidayPresetEntry("Ostermontag", easter.plusDays(1).toString(), recurring = false),
            HolidayPresetEntry("Tag der Arbeit", LocalDate.of(year, 5, 1).toString(), recurring = true),
            HolidayPresetEntry("Christi Himmelfahrt", easter.plusDays(39).toString(), recurring = false),
            HolidayPresetEntry("Pfingstmontag", easter.plusDays(50).toString(), recurring = false),
            HolidayPresetEntry("Tag der Deutschen Einheit", LocalDate.of(year, 10, 3).toString(), recurring = true),
            HolidayPresetEntry("1. Weihnachtstag", LocalDate.of(year, 12, 25).toString(), recurring = true),
            HolidayPresetEntry("2. Weihnachtstag", LocalDate.of(year, 12, 26).toString(), recurring = true),
        )
    }
}
