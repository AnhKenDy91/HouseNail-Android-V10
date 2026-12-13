package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class R97InboxPolicyTest {
    private val scope="aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    private fun row(id:Long=1,read:Boolean=false)=R97InboxPolicy.Route(id,"new","b1","2026-12-13",null,1797148800,read,"customer_android")
    @Test fun exactScopeAndDescendingCursorRequired(){
        val p=R97InboxPolicy
        assertTrue(p.validPage(scope,2,2,listOf(row(2),row(1)),false,null,null))
        assertFalse(p.validPage(scope,2,1,listOf(row(2),row(1)),false,null,null))
        assertFalse(p.validPage(scope,2,2,listOf(row(1),row(2)),false,null,null))
        assertFalse(p.validPage(scope,2,2,listOf(row(2),row(2)),false,null,null))
        assertFalse(p.validPage(scope,1,1,listOf(row(2)),false,null,null))
        assertFalse(p.validPage(scope,2,1,listOf(row(2)),false,null,2))
        assertFalse(p.validPage(scope,2,1,listOf(row(2)),true,2,null))
        assertFalse(p.validPage("wrong",2,1,listOf(row(2)),false,null,null))
        assertTrue(p.validPage(scope,100,50,(100L downTo 51L).map{row(it)},true,51,null))
    }
    @Test fun memberAndBookingRoutingCannotMix(){
        val p=R97InboxPolicy
        assertTrue(p.validRoute(row()))
        assertFalse(p.validRoute(row().copy(date="2026-02-29")))
        assertFalse(p.validRoute(row().copy(memberId=scope)))
        val member=row().copy(event="member_card_created",bookingId=null,date=null,memberId=scope)
        assertTrue(p.validRoute(member))
        assertFalse(p.validRoute(member.copy(bookingId="b1")))
        assertFalse(p.validRoute(member.copy(memberId="invalid")))
    }
    @Test fun movedBookingLookupRespectsStaffCalendarLimit(){
        val day=LocalDate.of(2026,12,13)
        val ranges=R97InboxPolicy.bookingRanges(day)
        assertEquals(day to day,ranges.first())
        assertTrue(ranges.all{it.second>=it.first&&ChronoUnit.DAYS.between(it.first,it.second)<=31})
        assertEquals(day.plusDays(60),ranges.last().second)
    }
}
