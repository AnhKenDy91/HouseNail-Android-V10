package sk.housenail.manager

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import java.util.Locale

/** Port of Manager iOS 21.10.150 R93 Models/CustomerReport/BusinessOverviewModels.
 *  Source: ec2d0bbe21b489f648b8a97aa898239fc0e54ecc.
 *  Never infer new contacts, actual attendance or booking source from loyalty points.
 */
internal object R93ParityPolicy {
    val salonZone: ZoneId = ZoneId.of("Europe/Bratislava")
    val periods = listOf("Ngày", "Tuần", "Tháng", "Năm")
    // Same device-local theme choices and dashboard labels as iOS V14.
    val managerThemes = listOf("mint" to "Mint Atelier", "emerald" to "Luxury Emerald", "pearl" to "Pearl Ivory", "obsidian" to "Royal Obsidian")
    fun managerTheme(value: String?): String = value?.takeIf { key -> managerThemes.any { it.first == key } } ?: "mint"
    fun staffReportStart(selected: LocalDate?, today: LocalDate): LocalDate = selected ?: today
    fun dashboardStateLabel(category: String): String = when(category) {
        "Đang chờ" -> "Đã đặt"
        "Đang làm" -> "Đang phục vụ"
        else -> category
    }
    data class Range(val from: LocalDate, val to: LocalDate) {
        init { require(!to.isBefore(from) && ChronoUnit.DAYS.between(from, to) <= 365) }
        fun contains(date: String): Boolean = runCatching { LocalDate.parse(date) in from..to }.getOrDefault(false)
        val days: Int get() = ChronoUnit.DAYS.between(from, to).toInt() + 1
    }
    data class Comparison(val current: Range, val previous: Range, val days: Int) {
        fun label(currentCount: Int, previousCount: Int): String {
            require(currentCount >= 0 && previousCount >= 0)
            if (previousCount == 0) return if (currentCount == 0) "Cả hai kỳ chưa có lượt" else "+$currentCount lượt · kỳ trước 0"
            val change = (currentCount.toDouble() - previousCount) / previousCount
            val percent = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1; minimumFractionDigits = 0 }.format(abs(change) * 100)
            return (if (change > 0) "+" else if (change < 0) "−" else "") + percent + "% · so với $days ngày đầu kỳ trước"
        }
    }
    fun range(period: String, anchor: LocalDate): Range = when (period) {
        "Ngày" -> Range(anchor, anchor)
        "Tuần" -> anchor.minusDays((anchor.dayOfWeek.value - 1).toLong()).let { Range(it, it.plusDays(6)) }
        "Tháng" -> anchor.withDayOfMonth(1).let { Range(it, it.plusMonths(1).minusDays(1)) }
        "Năm" -> anchor.withDayOfYear(1).let { Range(it, it.plusYears(1).minusDays(1)) }
        else -> error("Kỳ báo cáo không hợp lệ.")
    }
    fun shift(period: String, anchor: LocalDate, step: Long): LocalDate = when (period) {
        "Ngày" -> anchor.plusDays(step)
        "Tuần" -> anchor.plusWeeks(step)
        "Tháng" -> anchor.plusMonths(step)
        "Năm" -> anchor.plusYears(step)
        else -> error("Kỳ báo cáo không hợp lệ.")
    }
    fun comparison(period: String, anchor: LocalDate, today: LocalDate): Comparison? {
        val current = range(period, anchor)
        if (today < current.from) return null
        val prior = range(period, current.from.minusDays(1))
        val days = minOf(current.days, prior.days, (ChronoUnit.DAYS.between(current.from, today) + 1).coerceAtMost(366).toInt())
        if (days <= 0) return null
        return Comparison(Range(current.from, current.from.plusDays(days.toLong() - 1)),
            Range(prior.from, prior.from.plusDays(days.toLong() - 1)), days)
    }
    fun category(status: String, attendance: String?, stage: String?): String {
        if (status.lowercase(Locale.ROOT) in setOf("cancelled", "canceled")) return "Đã hủy"
        if (attendance == "no_show" || status.lowercase(Locale.ROOT) == "no_show") return "Không đến"
        if (status == "completed") return "Hoàn thành"
        if (status != "active") return "Cần kiểm tra"
        return when (stage ?: "pending") {
            "pending" -> "Đang chờ"
            "arrived" -> "Đã đến"
            "serving" -> "Đang làm"
            else -> "Cần kiểm tra"
        }
    }
    private val serving = setOf("Đang chờ", "Đã đến", "Đang làm")
    private val terminal = setOf("Hoàn thành", "Không đến", "Đã hủy")
    fun matches(category: String, filter: String, date: String, start: String, end: String, now: LocalDateTime): Boolean = when (filter) {
        "Lịch đã đặt" -> true
        "Lịch còn lại" -> category !in terminal
        "Tất cả", "Lịch chưa hủy" -> category != "Đã hủy"
        "Cần phục vụ" -> category in serving
        "Đã đến (tổng)" -> category in setOf("Đã đến", "Đang làm", "Hoàn thành")
        "Quá giờ" -> category in serving && date == now.toLocalDate().toString() &&
            runCatching { LocalDate.parse(date).atTime(LocalTime.parse(end)) <= now }.getOrDefault(false)
        "Sắp đến" -> category == "Đang chờ" && date == now.toLocalDate().toString() &&
            runCatching { LocalDate.parse(date).atTime(LocalTime.parse(start)) in now..now.plusMinutes(30) }.getOrDefault(false)
        else -> category == filter
    }
    fun phoneKey(raw: String?): String? {
        val value = raw.orEmpty().trim()
        if (value.isEmpty() || value.any { it !in "+0123456789() .-" }) return null
        var digits = value.filter { it in '0'..'9' }
        digits = when {
            digits.startsWith("00421") -> "0" + digits.drop(5)
            digits.startsWith("421") -> "0" + digits.drop(3)
            else -> digits
        }
        return digits.takeIf { it.length in 7..15 }
    }
    // Shared appointments appear once in each assigned staff member's list;
    // unassigned appointments do not enter any staff bucket.
    fun <T> groupByAssignment(rows: List<T>, ids: (T) -> Set<String>): Map<String, List<T>> {
        val result = linkedMapOf<String, MutableList<T>>()
        for (row in rows) for (id in ids(row)) result.getOrPut(id) { mutableListOf() }.add(row)
        return result
    }
    data class BookingKey(val id: String, val category: String, val phone: String?, val bookingSource: String)
    data class SourceGroups(val app: List<String>, val web: List<String>, val management: List<String>, val unknown: List<String>) {
        val all get() = app + web + management + unknown
    }
    fun validSources(rows: List<BookingKey>, version: Int, groups: SourceGroups): Boolean =
        version == 1 && rows.all { it.id.isNotBlank() } && rows.map { it.id }.toSet().size == rows.size &&
        groups.all.size == rows.size && groups.all.toSet().size == groups.all.size &&
        groups.all.toSet() == rows.map { it.id }.toSet()
    fun fallbackSources(rows: List<BookingKey>) = SourceGroups(emptyList(), emptyList(),
        rows.filter { it.bookingSource == "phone" }.map { it.id },
        rows.filter { it.bookingSource != "phone" }.map { it.id })
    fun validContacts(rows: List<BookingKey>, version: Int, newIds: List<String>, returningIds: List<String>): Boolean {
        if (version != 1 || rows.map { it.id }.toSet().size != rows.size) return false
        val ids = newIds + returningIds
        if (ids.toSet().size != ids.size) return false
        val completed = rows.filter { it.category == "Hoàn thành" }.associateBy { it.id }
        val picked = ids.map { completed[it] ?: return false }
        val phones = picked.map { phoneKey(it.phone) ?: return false }
        return phones.toSet().size == ids.size && phones.toSet() == completed.values.mapNotNull { phoneKey(it.phone) }.toSet()
    }
    data class Usage(val version: Int, val totalAccounts: Int, val appAccounts: Int, val iosAccounts: Int,
                     val androidAccounts: Int, val recentAppAccounts: Int, val webAccounts: Int,
                     val bothAccounts: Int, val unclassifiedAccounts: Int) {
        val valid: Boolean get() = version == 1 &&
            listOf(totalAccounts, appAccounts, iosAccounts, androidAccounts, recentAppAccounts, webAccounts, bothAccounts, unclassifiedAccounts).all { it in 0..totalAccounts } &&
            maxOf(iosAccounts, androidAccounts) <= appAccounts && appAccounts - iosAccounts <= androidAccounts &&
            recentAppAccounts <= appAccounts && bothAccounts <= minOf(appAccounts, webAccounts) &&
            (totalAccounts - appAccounts).toLong() == (webAccounts - bothAccounts).toLong() + unclassifiedAccounts
    }
    fun validVersion(value: String) = value.matches(Regex("[0-9a-f]{64}"))
    fun validSlots(date: LocalDate, raw: List<String>, now: LocalDateTime): List<String> {
        if (date < now.toLocalDate()) return emptyList()
        return raw.mapNotNull { value ->
            if (!value.matches(Regex("[0-9]{2}:[0-9]{2}"))) return@mapNotNull null
            val time = runCatching { LocalTime.parse(value) }.getOrNull() ?: return@mapNotNull null
            value.takeIf { date.atTime(time) >= now }
        }.distinct().sorted()
    }
}
