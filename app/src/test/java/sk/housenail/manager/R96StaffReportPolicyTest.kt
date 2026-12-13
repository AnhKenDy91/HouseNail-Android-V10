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
