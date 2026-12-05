package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class HNCalendarReadPolicyTest {
    private data class Row(val id: String?, val date: String?)
    private val today = "2026-12-05"
    private val tomorrow = "2026-12-06"
    private fun validate(vararg rows: Row) =
        HNCalendarReadPolicy.validate(today, rows.toList(), { it.id }, { it.date })

    @Test fun confirmedEmpty() { assertTrue(validate().isEmpty()) }
    @Test fun validRows() { assertEquals(2, validate(Row("1", today), Row("2", today)).size) }
    @Test(expected = IllegalArgumentException::class)
    fun wrongDay() { validate(Row("1", tomorrow)) }
    @Test(expected = IllegalArgumentException::class)
    fun mixedDates() { validate(Row("1", today), Row("2", tomorrow)) }
    @Test(expected = IllegalArgumentException::class)
    fun duplicateId() { validate(Row("1", today), Row("1", today)) }
    @Test(expected = IllegalArgumentException::class)
    fun emptyId() { validate(Row("", today)) }
    @Test(expected = IllegalArgumentException::class)
    fun nullId() { validate(Row(null, today)) }
    @Test(expected = IllegalArgumentException::class)
    fun absentDate() { validate(Row("1", null)) }
    @Test fun acceptsCurrentOnly() {
        assertTrue(HNCalendarReadPolicy.accepts(today, today, 1, 1, true))
        assertFalse(HNCalendarReadPolicy.accepts(today, tomorrow, 1, 1, true))
        assertFalse(HNCalendarReadPolicy.accepts(today, today, 1, 2, true))
        assertFalse(HNCalendarReadPolicy.accepts(today, today, 1, 1, false))
    }
}
