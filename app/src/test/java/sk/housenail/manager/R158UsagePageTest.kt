package sk.housenail.manager
import org.junit.Assert.*
import org.junit.Test

class R158UsagePageTest {
    @Test fun validatesOwnerListPageAndCursor() {
        val rows = (1..25).map { R158UsageRow("id%02d".format(it), "Guest", listOf("ios", "web"), 100L) }
        val page = R158UsagePage(1,"ios",rows,"id25",1000L)
        assertTrue(page.valid("ios",null))
        assertFalse(page.valid("android",null))
        assertFalse(page.valid("ios","id01"))
        assertFalse(page.copy(next="id24").valid("ios",null))
        assertFalse(page.copy(rows=rows.reversed()).valid("ios",null))
        assertFalse(page.copy(rows=rows.dropLast(1)+rows.first()).valid("ios",null))
        assertFalse(page.copy(rows=listOf(rows.first().copy(platforms=listOf("web"))),next=null).valid("ios",null))
        assertTrue(page.copy(rows=emptyList(),next=null).valid("ios","id25"))
    }
}
