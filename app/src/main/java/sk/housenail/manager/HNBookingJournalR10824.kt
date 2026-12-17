package sk.housenail.manager

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** One unresolved schedule write per verified account; no customer contact data or credentials. */
internal object HNBookingJournalR10824 {
    private const val alias = "hn.manager.booking-journal.r10824"
    private const val aad = "hn-booking-journal-r10824:"
    private var directory: File? = null
    private val contract = HNBookingContractR10824

    data class Pending(val key: String, val operation: String, val expected: HNBookingContractR10824.Schedule,
                       val previousDate: String, val previousTime: String, val version: Int?, val createdAt: Long) {
        fun valid() = key.matches(Regex("[a-f0-9-]{36}")) && expected.valid() && createdAt > 0L &&
            when (operation) {
                "create" -> contract.validID(expected.id) && expected.status == "active" &&
                    previousDate.isEmpty() && previousTime.isEmpty() && version == null
                "move" -> expected.status == "active" && contract.validDate(previousDate) &&
                    contract.validTime(previousTime) && version != null && version >= 0
                "cancel" -> expected.status == "cancelled" && previousDate == expected.date &&
                    previousTime == expected.time && version != null && version >= 0
                else -> false
            }
        fun matchesReceipt(receipt: JSONObject): Boolean {
            val row = schedule(receipt) ?: return false
            if (!row.matches(expected)) return false
            return when (operation) {
                "create" -> receipt.opt("ok") == true
                "move" -> contract.validTime(receipt.opt("endTime") as? String ?: "") &&
                    receipt.opt("previousDate") == previousDate && receipt.opt("previousTime") == previousTime
                "cancel" -> contract.validTime(receipt.opt("endTime") as? String ?: "")
                else -> false
            }
        }
        fun matchesCurrent(row: HNBookingContractR10824.Schedule): Boolean =
            row.valid() && row.id == expected.id && (operation == "create" || row.matches(expected))
    }
    @JvmStatic @Synchronized fun initialize(context: Context) {
        directory = context.noBackupFilesDir
    }
    fun newEntry(operation: String, expected: HNBookingContractR10824.Schedule,
                 previousDate: String = "", previousTime: String = "", version: Int? = null): Pending =
        Pending(UUID.randomUUID().toString(), operation, expected, previousDate, previousTime, version, System.currentTimeMillis())
    fun schedule(row: JSONObject): HNBookingContractR10824.Schedule? {
        val value = HNBookingContractR10824.Schedule(
            row.opt("id") as? String ?: return null, row.opt("date") as? String ?: return null,
            row.opt("time") as? String ?: return null, row.opt("serviceId") as? String ?: return null,
            contract.nonnegativeInt(row.opt("guestCount")) ?: return null, row.opt("status") as? String ?: return null)
        return value.takeIf { it.valid() }
    }
    private fun identity(ticket: HNNativeSession.Ticket): String {
        val scope = HNNativeSession.verifiedScope(ticket) ?: throw ApiClient.AuthException()
        check(HNNativeSession.isCurrent(ticket))
        return contract.hash(scope)
    }
    private fun file(hash: String) = File(requireNotNull(directory) { "Bộ nhớ giao dịch chưa sẵn sàng." },
        "hn_booking_pending_" + hash + ".bin")
    private fun exists(file: File) = file.exists() || File(file.path + ".bak").exists() || File(file.path + ".new").exists()
    @Synchronized fun read(ticket: HNNativeSession.Ticket): Pending? {
        val hash = identity(ticket)
        val file = file(hash)
        if (!exists(file)) return null
        val committed = HNSealedFiles.read(file, alias, aad + hash)
        val raw = committed ?: HNSealedFiles.readInterrupted(file, alias, aad + hash)
            ?: error("Chưa đọc được nhật ký giao dịch. Không tự xóa khi chưa đối chiếu.")
        val j = JSONObject(raw.toString(Charsets.UTF_8))
        val expected = schedule(j.getJSONObject("expected")) ?: error("Mã lịch lưu không hợp lệ.")
        val version = if (j.isNull("version")) null else contract.nonnegativeInt(j.get("version")) ?: error("Phiên bản lưu không hợp lệ.")
        val entry = Pending(j.getString("key"), j.getString("operation"), expected, j.getString("previousDate"),
            j.getString("previousTime"), version, j.getLong("createdAt")).also { require(it.valid()) }
        check(HNNativeSession.isCurrent(ticket))
        if (committed == null) {
            // Recover only an authenticated, valid pending entry; never silently drop evidence.
            HNSealedFiles.promoteInterrupted(file, alias, aad + hash, raw)
            check(HNSealedFiles.read(file, alias, aad + hash)?.contentEquals(raw) == true)
        }
        return entry
    }
    @Synchronized fun begin(ticket: HNNativeSession.Ticket, entry: Pending) {
        val hash = identity(ticket)
        val file = file(hash)
        require(entry.valid())
        check(!exists(file)) { "Cần đối chiếu giao dịch trước khi tạo, đổi hoặc hủy lịch." }
        val s = entry.expected
        val data = JSONObject().put("key", entry.key).put("operation", entry.operation)
            .put("expected", JSONObject().put("id", s.id).put("date", s.date).put("time", s.time)
                .put("serviceId", s.service).put("guestCount", s.guests).put("status", s.status))
            .put("previousDate", entry.previousDate).put("previousTime", entry.previousTime)
            .put("version", entry.version ?: JSONObject.NULL).put("createdAt", entry.createdAt)
        HNSealedFiles.write(file, alias, aad + hash, data.toString().toByteArray(Charsets.UTF_8))
        check(HNNativeSession.isCurrent(ticket) && read(ticket) == entry) { "Chưa xác nhận được nhật ký an toàn; không gửi giao dịch." }
    }
    @Synchronized fun finish(ticket: HNNativeSession.Ticket, entry: Pending) {
        val hash = identity(ticket)
        check(read(ticket) == entry) { "Nhật ký giao dịch đã thay đổi." }
        val file = file(hash)
        HNSealedFiles.erase(file)
        check(!exists(file)) { "Chưa đóng được nhật ký giao dịch." }
    }

    /** Uncached scoped reads. Absence or a different schedule never proves a failed write. */
    fun lookup(api: ApiClient, ticket: HNNativeSession.Ticket, entry: Pending): HNBookingContractR10824.Schedule? {
        check(read(ticket) == entry)
        val id = entry.expected.id
        val exact = if (contract.validID(id)) {
            val value = api.callForSession(ticket, "adminBookingCreateReceipt", JSONArray().put(id))
            if (value.length() == 1 && value.has("_value") && value.isNull("_value")) null
            else (schedule(value) ?: error("Biên nhận tra cứu không hợp lệ.")).also { require(it.id == id) }
        } else null
        val result = exact ?: run {
            val days = listOf(entry.expected.date, entry.previousDate).filter { it.isNotBlank() }.distinct()
            val found = mutableListOf<HNBookingContractR10824.Schedule>()
            for (day in days) {
                val rows = api.fullSmartRead(ticket, "adminList", JSONArray().put(day).put(day)).getJSONArray("_value")
                val ids = HashSet<String>()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val rowID = row.opt("id") as? String ?: error("Mã lịch không hợp lệ.")
                    require(rowID.isNotBlank() && ids.add(rowID) && row.opt("date") == day)
                    if (rowID == id) found.add(schedule(row) ?: error("Lịch chưa hợp lệ."))
                }
            }
            require(found.size <= 1) { "Lịch vừa thay đổi. Hãy đối chiếu lại." }
            found.singleOrNull()
        }
        check(HNNativeSession.isCurrent(ticket) && read(ticket) == entry)
        return result
    }
}
