package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R93BookingNoticeDiffTest {
    private val prior=R93BookingNoticeDiff.Row("booking",1L,"2026-12-13","10:00","10:30","active")
    @Test fun onlyActualChangesNotify(){
        assertEquals("move",R93BookingNoticeDiff.diff(listOf(prior),listOf(prior.copy(version=2,time="11:00"))).single().event)
        assertEquals("cancel",R93BookingNoticeDiff.diff(listOf(prior),listOf(prior.copy(version=2,status="cancelled"))).single().event)
        assertTrue(R93BookingNoticeDiff.diff(listOf(prior),listOf(prior.copy(version=2))).isEmpty())
        assertTrue(R93BookingNoticeDiff.diff(listOf(prior),emptyList()).isEmpty())
        assertTrue(R93BookingNoticeDiff.diff(emptyList(),listOf(prior)).isEmpty())
    }
    @Test fun rejectsOldOrAmbiguousObservations(){
        assertTrue(R93BookingNoticeDiff.diff(listOf(prior),listOf(prior.copy(version=0,status="cancelled"))).isEmpty())
        assertTrue(R93BookingNoticeDiff.diff(listOf(prior),listOf(prior.copy(status="cancelled"))).isEmpty())
        assertTrue(R93BookingNoticeDiff.diff(listOf(prior,prior),listOf(prior.copy(version=2,status="cancelled"))).isEmpty())
        assertTrue(R93BookingNoticeDiff.diff(listOf(prior.copy(status="cancelled")),listOf(prior.copy(version=2,status="cancelled"))).isEmpty())
    }
}
