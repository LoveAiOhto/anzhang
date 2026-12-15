package cn.anzuo.ledger

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

internal enum class BillPeriod {
    DAY, WEEK, MONTH, YEAR;

    fun containing(date: LocalDate): DateRange = when (this) {
        DAY -> DateRange(date, date.plusDays(1))
        WEEK -> {
            val start = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            DateRange(start, start.plusWeeks(1))
        }
        MONTH -> {
            val start = date.withDayOfMonth(1)
            DateRange(start, start.plusMonths(1))
        }
        YEAR -> {
            val start = date.withDayOfYear(1)
            DateRange(start, start.plusYears(1))
        }
    }

    data class DateRange(val start: LocalDate, val end: LocalDate) {
        fun startMillis(zone: ZoneId): Long = start.atStartOfDay(zone).toInstant().toEpochMilli()
        fun endMillis(zone: ZoneId): Long = end.atStartOfDay(zone).toInstant().toEpochMilli()
    }
}
