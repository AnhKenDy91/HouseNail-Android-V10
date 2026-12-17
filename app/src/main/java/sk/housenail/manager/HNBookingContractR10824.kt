package sk.housenail.manager

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Locale
import java.util.UUID

/** Pure R108.24 wire contract. A receipt is not a new edit version. */
internal object HNBookingContractR10824 {
    private val whitespace = "\u0009\u000A\u000B\u000C\u000D\u0020\u00A0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF"
    fun trim(value: String) = value.trim { it in whitespace }
    fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }
    @JvmStatic fun managementScope(token: String) = hash("hn-management-scope:v1:" + token)
    fun validID(value: String) = value.matches(Regex("HN-[a-f0-9]{32}"))
    fun validDate(value: String) = value.length == 10 && runCatching { LocalDate.parse(value).toString() == value }.getOrDefault(false)
    fun validTime(value: String) = value.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))
    fun validSelection(date: String, time: String, service: String, guests: Int, status: String) =
        validDate(date) && validTime(time) && service.isNotEmpty() && service.length <= 120 && guests in 1..5 &&
            status in listOf("active", "cancelled", "completed", "no_show")
    fun nonnegativeInt(value: Any?): Int? = when (value) {
        is Int -> value.takeIf { it >= 0 }
        is Long -> value.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
        else -> null
    }
    // JS JSON.stringify uses literal solidus and Unicode; only lone surrogates and JSON controls are escaped.
    private fun quote(value: String): String = buildString {
        append('"')
        for (i in value.indices) {
            val c = value[i]
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000c' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    val lone = (c.isHighSurrogate() && (i + 1 >= value.length || !value[i + 1].isLowSurrogate())) ||
                        (c.isLowSurrogate() && (i == 0 || !value[i - 1].isHighSurrogate()))
                    if (c.code < 32 || lone) append("\\u" + "%04x".format(Locale.ROOT, c.code)) else append(c)
                }
            }
        }
        append('"')
    }
    fun expectedID(requestID: String, date: String, time: String, service: String,
                   name: String, phone: String, email: String, note: String, guests: Int): String {
        require(UUID.fromString(requestID).toString().equals(requestID, ignoreCase = true))
        require(validSelection(date, time, service, guests, "active"))
        val material = listOf(requestID, date, time, service, trim(name), trim(phone), trim(email), trim(note))
        return "HN-" + hash(material.joinToString(",", "[true,", ",$guests]", transform = ::quote)).take(32)
    }
    data class Schedule(val id: String, val date: String, val time: String, val service: String, val guests: Int, val status: String) {
        fun valid() = id.isNotBlank() && validSelection(date, time, service, guests, status)
        fun matches(expected: Schedule) = valid() && this == expected
    }
    fun validReward(id: String, expectedID: String, confirmation: Boolean, points: Int?, status: String, token: String?) =
        id == expectedID && confirmation && points == 0 && status == "reward_confirmation_required" &&
            token?.matches(Regex("[a-f0-9]{64}")) == true
    fun validCompletion(id: String, expectedID: String, completedAt: String, points: Int?, status: String, replayed: Boolean, confirmation: Boolean) =
        id == expectedID && !confirmation && points != null && points >= 0 && (points <= 1 || replayed) &&
            status in listOf("awarded", "no_card", "ambiguous", "card_locked", "attendance_only", "legacy_attendance_only") &&
            (points == 0 || status == "awarded") && runCatching { OffsetDateTime.parse(completedAt); true }.getOrDefault(false)
    fun slotProofCurrent(epoch: Long, currentEpoch: Long, revision: Long, currentRevision: Long,
                         checkedAt: Long, now: Long): Boolean =
        epoch == currentEpoch && revision == currentRevision && checkedAt >= 0L && now >= checkedAt &&
            now - checkedAt <= 60_000L
    fun evidenceCurrent(epoch: Long, currentEpoch: Long, revision: Long, currentRevision: Long): Boolean =
        epoch == currentEpoch && revision == currentRevision
    fun eligibleCompletion(completed: Boolean, cancelled: Boolean, noShow: Boolean, points: Int?,
                           started: Boolean, active: Boolean, reconcile: Boolean): Boolean =
        !cancelled && !noShow && if (reconcile) completed && points == 0 else !completed && started && active
    fun manualReviewReady(createdAt: Long, wallNow: Long, firstRead: Long?, checkedAt: Long, elapsedNow: Long) =
        firstRead != null && wallNow >= createdAt && wallNow - createdAt >= 120_000L &&
            checkedAt >= firstRead && checkedAt - firstRead >= 30_000L && elapsedNow >= checkedAt && elapsedNow - checkedAt <= 60_000L
}
