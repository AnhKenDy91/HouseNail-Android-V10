package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class R93ParityPolicyTest {
    private val p=R93ParityPolicy
    @Test fun managerThemeChoicesMatchIpaAndPreserveSavedEmerald() {
        assertEquals(listOf("mint","emerald","pearl","obsidian"),p.managerThemes.map{it.first})
        assertEquals("Luxury Emerald",p.managerThemes.toMap()["emerald"])
        assertEquals("emerald",p.managerTheme("emerald"))
        assertEquals("mint",p.managerTheme(null));assertEquals("mint",p.managerTheme("unknown"))
    }
    @Test fun dashboardStatusAndReportDateMatchIpa() {
        val selected=LocalDate.parse("2026-12-01");val today=LocalDate.parse("2026-12-13")
        assertEquals(selected,p.staffReportStart(selected,today));assertEquals(today,p.staffReportStart(null,today))
        assertEquals("Đã đặt",p.dashboardStateLabel("Đang chờ"))
        assertEquals("Đang phục vụ",p.dashboardStateLabel("Đang làm"))
        assertEquals("Cần kiểm tra",p.dashboardStateLabel("Cần kiểm tra"))
    }
    @Test fun comparesEqualElapsedDaysAcrossMonthAndLeapYear() {
        val a=p.comparison("Tháng",LocalDate.parse("2026-03-15"),LocalDate.parse("2026-03-31"))!!
        assertEquals(28,a.days); assertEquals("2026-03-28",a.current.to.toString())
        assertEquals("2026-02-28",a.previous.to.toString())
        val leap=p.comparison("Năm",LocalDate.parse("2024-12-31"),LocalDate.parse("2024-12-31"))!!
        assertEquals(365,leap.days)
        assertNull(p.comparison("Tháng",LocalDate.parse("2027-01-01"),LocalDate.parse("2026-12-13")))
    }
    @Test fun mondayWeekAndKnownPhoneNormalization() {
        assertEquals("2026-12-07",p.range("Tuần",LocalDate.parse("2026-12-13")).from.toString())
        assertEquals("0901234567",p.phoneKey("+421 901 234 567"))
        assertEquals("0901234567",p.phoneKey("00421 901 234 567"))
        assertNull(p.phoneKey("tel:0901234567"))
    }
    @Test fun bookingStatesAreExactAndUnknownIsNotTerminal() {
        val now=LocalDateTime.parse("2026-12-13T10:00")
        assertTrue(p.matches("Đã hủy","Lịch đã đặt","2026-12-13","09:00","09:30",now))
        assertTrue(p.matches("Cần kiểm tra","Lịch còn lại","2026-12-13","09:00","09:30",now))
        assertFalse(p.matches("Cần kiểm tra","Cần phục vụ","2026-12-13","09:00","09:30",now))
        assertTrue(p.matches("Hoàn thành","Đã đến (tổng)","2026-12-13","09:00","09:30",now))
        assertTrue(p.matches("Đang chờ","Sắp đến","2026-12-13","10:30","11:00",now))
        assertFalse(p.matches("Đang chờ","Sắp đến","2026-12-13","10:31","11:00",now))
    }
    @Test fun exactSourceAndCustomerGroupsRejectDuplicateOrMissingIds() {
        val rows=listOf(R93ParityPolicy.BookingKey("a","Hoàn thành","+421901234567","phone"),
            R93ParityPolicy.BookingKey("b","Hoàn thành","0901234567","online"),
            R93ParityPolicy.BookingKey("c","Đã hủy","0909876543","online"))
        // Nested data classes are named through their declaring type, not object instances.
        val group=R93ParityPolicy.SourceGroups(listOf("b"),emptyList(),listOf("a"),listOf("c"))
        assertTrue(p.validSources(rows,1,group))
        assertFalse(p.validSources(rows,1,group.copy(unknown=listOf("b"))))
        assertTrue(p.validContacts(rows,1,listOf("a"),emptyList()))
        assertFalse(p.validContacts(rows,1,listOf("a"),listOf("b")))
        assertFalse(p.validContacts(rows,1,listOf("c"),emptyList()))
        assertEquals(listOf("b","c"),p.fallbackSources(rows).unknown)
    }
    @Test fun staffAssignmentIndexPreservesSharedBookingsAndUnassignedRows() {
        val rows=listOf("a","b","c","d")
        val ids=mapOf("a" to setOf("one"),"b" to setOf("one","two"),"c" to emptySet(),"d" to setOf("two"))
        val indexed=p.groupByAssignment(rows){ids.getValue(it)}
        assertEquals(listOf("a","b"),indexed["one"])
        assertEquals(listOf("b","d"),indexed["two"])
        assertEquals(setOf("one","two"),indexed.keys)
        assertTrue(p.groupByAssignment(emptyList<String>()){emptySet()}.isEmpty())
    }
    @Test fun slotsRejectElapsedAndMalformedTimes() {
        val now=LocalDateTime.parse("2026-12-13T10:01")
        assertEquals(listOf("10:30","11:00"),p.validSlots(now.toLocalDate(),listOf("10:00","10:30","11:00","11:00","25:00","x"),now))
        assertTrue(p.validSlots(now.toLocalDate().minusDays(1),listOf("11:00"),now).isEmpty())
    }
    @Test fun countsAreNotDownloads() {
        assertTrue(R93ParityPolicy.Usage(1,10,5,3,3,4,4,2,3).valid)
        assertFalse(R93ParityPolicy.Usage(1,10,5,3,3,6,4,2,3).valid)
        assertFalse(R93ParityPolicy.Usage(1,10,5,3,3,4,4,2,4).valid)
    }
}
