package sk.housenail.manager

internal object HNCalendarReadPolicy {
    fun accepts(requestDay: String, currentDay: String, requestGeneration: Int,
                currentGeneration: Int, authenticated: Boolean): Boolean =
        authenticated && requestDay == currentDay && requestGeneration == currentGeneration

    fun <T> validate(day: String, rows: List<T>, id: (T) -> String?, date: (T) -> String?): List<T> {
        val seen = HashSet<String>()
        for (row in rows) {
            val key = id(row)
            require(!key.isNullOrBlank() && date(row) == day && seen.add(key)) {
                "Dữ liệu lịch không đúng ngày hoặc có mã trùng."
            }
        }
        return rows
    }
}
