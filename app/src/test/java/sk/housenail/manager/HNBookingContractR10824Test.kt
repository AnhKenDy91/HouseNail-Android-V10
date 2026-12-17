package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class HNBookingContractR10824Test {
    private val c = HNBookingContractR10824
    @Test fun exactWorkerKeyAndScope() {
        val id = c.expectedID("12345678-1234-4234-8234-123456789abc", "2026-12-17", "10:30", "gel",
            " Nguyễn Văn A ", "0901234567", "a@example.test", "A/B \"x\" \\ 😀\nline", 2)
        assertEquals("HN-f775e0d907e7e40a78dd228b54e1d50c", id)
        assertEquals("c8a27643e412cd420e55d87d7ebba6e64e9b3eef603edaaf743d6ecac619b3bc", c.managementScope("token-test"))
        assertEquals("abc", c.trim("\uFEFF\u00A0abc\u2029"))
        assertEquals("\u0085abc\u0085", c.trim("\u0085abc\u0085"))
    }
    @Test fun rejectWrongScheduleAndUnversionedWrites() {
        val s = HNBookingContractR10824.Schedule("HN-"+"a".repeat(32),"2026-12-17","10:30","gel",2,"active")
        assertTrue(s.matches(s))
        assertFalse(s.copy(date="2026-12-18").matches(s))
        assertFalse(s.copy(status="cancelled").matches(s))
        assertFalse(s.copy(guests=3).matches(s))
        assertFalse(s.copy(date="2026-02-31").valid())
        assertTrue(c.nonnegativeInt(1L) == 1)
        assertNull(c.nonnegativeInt("1"))
        assertNull(c.nonnegativeInt(-1))
    }
    @Test fun rejectFalseCompletionAndReward() {
        assertTrue(c.validReward("a","a",true,0,"reward_confirmation_required","b".repeat(64)))
        assertFalse(c.validReward("bad","a",true,0,"reward_confirmation_required","b".repeat(64)))
        assertTrue(c.validCompletion("a","a","2026-12-17T10:00:00.000Z",2,"awarded",true,false))
        assertFalse(c.validCompletion("a","a","2026-12-17T10:00:00.000Z",2,"awarded",false,false))
        assertFalse(c.validCompletion("a","a","bad",1,"awarded",false,false))
    }
    @Test fun manualReviewRequiresFreshSeparatedEvidence() {
        assertTrue(c.manualReviewReady(0,120000,1000,31000,31000))
        assertFalse(c.manualReviewReady(0,119999,1000,31000,31000))
        assertFalse(c.manualReviewReady(0,120000,1000,30999,31000))
        assertFalse(c.manualReviewReady(0,120000,1000,31000,91001))
    }

    @Test fun slotsRequireSameConnectionAndServerRevision() {
        assertTrue(c.slotProofCurrent(2,2,7,7,1000,61000))
        assertFalse(c.slotProofCurrent(2,3,7,7,1000,1100))
        assertFalse(c.slotProofCurrent(2,2,7,8,1000,1100))
        assertFalse(c.slotProofCurrent(2,2,7,7,1000,61001))
        assertFalse(c.slotProofCurrent(2,2,7,7,1000,999))
        assertFalse(c.slotProofCurrent(2,2,7,7,-1,1000))
    }

    @Test fun reviewEvidenceMustMatchConnectionAndRevision() {
        assertTrue(c.evidenceCurrent(2,2,7,7))
        assertFalse(c.evidenceCurrent(2,3,7,7))
        assertFalse(c.evidenceCurrent(2,2,7,8))
    }
    @Test fun completionReconciliationRequiresCompletedUnawardedBooking() {
        assertTrue(c.eligibleCompletion(true,false,false,0,true,false,true))
        assertFalse(c.eligibleCompletion(true,false,false,1,true,false,true))
        assertFalse(c.eligibleCompletion(true,false,false,null,true,false,true))
        assertFalse(c.eligibleCompletion(false,false,false,0,true,true,true))
        assertFalse(c.eligibleCompletion(true,true,false,0,true,false,true))
        assertFalse(c.eligibleCompletion(true,false,true,0,true,false,true))
        assertTrue(c.eligibleCompletion(false,false,false,0,true,true,false))
        assertFalse(c.eligibleCompletion(false,false,false,0,false,true,false))
        assertFalse(c.eligibleCompletion(true,false,false,0,true,true,false))
    }
}
