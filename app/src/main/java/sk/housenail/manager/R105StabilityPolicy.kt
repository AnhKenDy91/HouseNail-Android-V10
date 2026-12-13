package sk.housenail.manager

/** UI classification and exact-identity reconciliation; neither authorizes a write. */
internal object R105PaperRecoveryPolicy {
    fun matches(paper: String, expectedID: String, expectedIssuance: String?,
                newGuestName: String?, actualCode: String, state: String,
                actualID: String?, actualIssuance: String?,
                linkedCode: String?, linkedID: String?, linkedIssuance: String?,
                locked: Boolean, linkedAt: String?, name: String?): Boolean =
        state == "active" && actualCode == paper && expectedID.isNotBlank() &&
            actualID == expectedID && !actualIssuance.isNullOrBlank() &&
            (expectedIssuance == null || actualIssuance == expectedIssuance) &&
            linkedCode == paper && linkedID == expectedID && linkedIssuance == actualIssuance &&
            !locked && (newGuestName == null || (name == newGuestName && linkedAt == actualIssuance))
}

internal enum class R105FeedbackKind(val label: String) {
    Information("Thông báo"), Success("Thành công"), Warning("Cần kiểm tra"), Error("Có lỗi cần kiểm tra");
    companion object {
        fun classify(message: String): R105FeedbackKind {
            val value = message.trim()
            // Unknown messages stay neutral. A successful-looking partial
            // operation with a warning is not presented as a verified success.
            if (listOf("Chưa xác nhận", "Chưa kiểm tra", "Hãy ", "Cần ", "Mất kết nối", "Phiên ").any(value::startsWith)) return Warning
            if (listOf("Không ", "Lỗi ").any(value::startsWith)) return Error
            if (listOf("Đã cộng ", "Đã hoàn tác ", "Đã tạo lịch khách gọi đến.", "Đã đổi lịch hẹn.",
                    "Đã xuất báo cáo CSV.", "Đã bật thông báo lịch hẹn mới.",
                    "Đã xác nhận trạng thái thẻ giấy.", "Ghép thẻ thành công. Điểm hiện có được giữ nguyên.").any {
                    value == it || (it.endsWith(" ") && value.startsWith(it)) } &&
                !value.contains("chưa", ignoreCase = true) && !value.contains("lỗi", ignoreCase = true)) return Success
            return Information
        }
    }
}

internal object R105ReportRetry {
    fun permits(code: String, http: Int): Boolean =
        (http == 503 && code == "REPORT_SYNC_WARMING") ||
            (http == 409 && code == "REPORT_SYNC_CHANGED")
}
