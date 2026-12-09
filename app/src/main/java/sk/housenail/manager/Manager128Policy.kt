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

    fun validExpiry(seconds: Int): Boolean = seconds in 1..120
    fun validCursor(before: Long?, next: Long?, seq: List<Long>): Boolean =
        seq.all { it > 0 } && seq.zipWithNext().all { (first, second) -> first > second } &&
            (before == null || seq.all { it < before }) &&
            (next == null || (seq.isNotEmpty() && next == seq.last() && (before == null || next < before)))
}
