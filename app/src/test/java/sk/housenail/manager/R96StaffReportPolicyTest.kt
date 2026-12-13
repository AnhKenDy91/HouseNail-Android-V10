package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class R96StaffReportPolicyTest {
    private val p=R96StaffReportPolicy
    @Test fun dayBucketsAndRemainingExcludeUnknown() {
        val day=LocalDate.parse("2026-12-13")
        val b=p.buckets("Ngày",R93ParityPolicy.range("Ngày",day))
        assertEquals(5,b.size)
        assertTrue(b[1].matches(day.toString(),"Đang làm"))
        assertFalse(b[1].matches(day.toString(),"Cần kiểm tra"))
        assertTrue(b[4].matches(day.toString(),"Cần kiểm tra"))
        assertFalse(b[0].matches("2026-12-14","Hoàn thành"))
        assertTrue(p.matches("Đã hủy","Tất cả"))
        assertTrue(p.matches("Đã đến","Chờ làm"))
    }
    @Test fun weekAndMonthBucketsAreContiguousAndBounded() {
        val week=p.buckets("Tuần",R93ParityPolicy.range("Tuần",LocalDate.parse("2026-12-13")))
        assertEquals(7,week.size)
        assertEquals("07/12",week.first().label)
        val month=p.buckets("Tháng",R93ParityPolicy.range("Tháng",LocalDate.parse("2024-02-20")))
        assertEquals(listOf("1–7","8–14","15–21","22–28","29–29"),month.map{it.label})
        assertEquals(29,month.sumOf{it.range.days})
        assertTrue(month.last().matches("2024-02-29","Đã hủy"))
        assertFalse(month.last().matches("2024-03-01","Hoàn thành"))
    }
    @Test fun progressDistinguishesUnavailableAndVerifiedZero() {
        assertNull(p.progress(null))
        val empty=p.progress(emptyList())!!
        assertEquals(0,empty.active);assertNull(empty.fraction)
        val rows=p.progress(listOf("Hoàn thành","Đang làm","Cần kiểm tra","Đã hủy","Không đến"))!!
        assertEquals(1,rows.completed);assertEquals(4,rows.active);assertEquals(1,rows.remaining)
        assertEquals(.25,rows.fraction!!,0.000001)
        assertNull(p.progress(listOf("Đã hủy"))!!.fraction)
    }
    @Test fun summaryAndPeriodControlsMatchIpa() {
        assertEquals(listOf("Còn lại","Hoàn thành","Đã đến (tổng)","Tất cả","Không đến","Đã hủy"),p.summaryFilters)
        assertEquals("Còn phải phục vụ",p.summaryTitle("Còn lại"))
        val month=R93ParityPolicy.range("Tháng",LocalDate.parse("2026-12-13"))
        assertEquals("01/12/2026 – 31/12/2026",p.dateLabel(month))
        assertEquals(LocalDate.parse("2027-01-01"),p.shift("Tháng",month,1))
        assertEquals(LocalDate.parse("2026-11-01"),p.shift("Tháng",month,-1))
    }
    @Test fun confirmationExpiresAndCannotCrossReconnect() {
        assertTrue(p.current(true,4,4,1000,91000,false))
        assertFalse(p.current(true,4,4,1000,91001,false))
        assertFalse(p.current(true,4,5,1000,1001,false))
        assertFalse(p.current(false,4,4,1000,1001,false))
        assertFalse(p.current(true,4,4,1000,999,false))
        assertFalse(p.current(true,4,4,1000,1001,true))
        assertFalse(p.current(true,4,4,-1,1001,false))
    }
}
