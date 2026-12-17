package sk.housenail.manager

/** The same owner-only, bounded cursor contract as the native iOS report. */
internal data class R158UsageRow(val id: String, val name: String, val platforms: List<String>, val lastSeenAt: Long?)
internal data class R158UsagePage(val version: Int, val platform: String, val rows: List<R158UsageRow>,
                                 val next: String?, val asOf: Long?) {
    fun valid(expected: String, after: String?): Boolean {
        if (version != 1 || platform != expected || expected !in allowedPlatforms || rows.size > 25) return false
        if (asOf != null && asOf !in 1L..253402300799999L) return false
        val ids = rows.map { it.id }
        if (ids.any { it.isBlank() } || ids != ids.sorted() || ids.distinct().size != ids.size) return false
        if (after != null && ids.any { it <= after }) return false
        if (rows.any { row ->
            expected !in row.platforms || row.platforms.any { it !in allowedPlatforms } ||
                row.platforms.distinct().size != row.platforms.size ||
                (row.lastSeenAt != null && row.lastSeenAt !in 0L..253402300799999L)
        }) return false
        return next == null || (rows.size == 25 && next == ids.lastOrNull())
    }
    companion object { val allowedPlatforms = setOf("ios", "android", "web") }
}
