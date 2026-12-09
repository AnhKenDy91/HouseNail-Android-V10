package sk.housenail.manager

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

/** Native Android parity rules for the Manager 21.10.128 paper-link and report flows. */
internal object Manager128Policy {
    private val proofPattern = Regex("^HNL[A-F0-9]{64}$")
    private val paperPattern = Regex("^HNP[A-F0-9]{32}$")
    fun linkProof(raw: String): String? = raw.trim().takeIf(proofPattern::matches)
    fun paperCode(raw: String): String? = raw.trim().takeIf(paperPattern::matches)

    fun bookingEnd(date: String, end: String): LocalDateTime? =
        runCatching { LocalDate.parse(date).atTime(LocalTime.parse(end)) }.getOrNull()

    fun isRemaining(date: String, end: String, month: YearMonth, now: LocalDateTime): Boolean {
        val finish = bookingEnd(date, end) ?: return false
        return YearMonth.from(finish) == month && !finish.toLocalDate().isBefore(now.toLocalDate()) &&
            !finish.isBefore(now)
    }

    fun validCustom(start: LocalDate, end: LocalDate): Boolean =
        !end.isBefore(start) && java.time.temporal.ChronoUnit.DAYS.between(start, end) <= 365

    fun range(period: String, anchor: LocalDate, custom: Pair<LocalDate, LocalDate>? = null): Pair<LocalDate, LocalDate> =
        when (period) {
            "Ngày" -> anchor to anchor
            "Tuần" -> anchor.minusDays((anchor.dayOfWeek.value - 1).toLong()).let { it to it.plusDays(6) }
            "Năm" -> anchor.withDayOfYear(1).let { it to it.plusYears(1).minusDays(1) }
            "Tùy chọn" -> requireNotNull(custom).also { require(validCustom(it.first, it.second)) }
            else -> anchor.withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
        }

    fun csvCell(value: String): String {
        val safe = if (value.trimStart().firstOrNull() in listOf('=', '+', '@', '-')) "'" + value else value
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }

    fun validExpiry(seconds: Int): Boolean = seconds in 1..120
    fun validCursor(before: Long?, next: Long?, seq: List<Long>): Boolean =
        seq.all { it > 0 } && seq.zipWithNext().all { (first, second) -> first > second } &&
            (before == null || seq.all { it < before }) &&
            (next == null || (seq.isNotEmpty() && next == seq.last() && (before == null || next < before)))
}
