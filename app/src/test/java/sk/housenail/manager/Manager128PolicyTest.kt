package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth

class Manager128PolicyTest {
    @Test fun proofAndPaperAreNotInterchangeable() {
        val paper = "HNP" + "A".repeat(32)
        val token = "HNL" + "F".repeat(64)
        assertEquals(paper, Manager128Policy.paperCode(paper))
        assertEquals(token, Manager128Policy.linkProof(token))
        assertNull(Manager128Policy.paperCode(token))
        assertNull(Manager128Policy.linkProof(paper))
        assertNull(Manager128Policy.linkProof("https://housenail.sk/" + token))
        assertNull(Manager128Policy.linkProof("HNL" + "a".repeat(64)))
        assertFalse(Manager128Policy.validExpiry(0))
        assertTrue(Manager128Policy.validExpiry(120))
        assertFalse(Manager128Policy.validExpiry(121))
    }

    @Test fun monthlyRemainingIncludesTodayAndFutureButNotExpiredOrOtherMonth() {
        val now = LocalDateTime.parse("2026-12-09T15:00:00")
        val month = YearMonth.of(2026, 12)
        assertTrue(Manager128Policy.isRemaining("2026-12-09", "15:00", month, now))
        assertTrue(Manager128Policy.isRemaining("2026-12-31", "09:00", month, now))
        assertFalse(Manager128Policy.isRemaining("2026-12-09", "14:59", month, now))
        assertFalse(Manager128Policy.isRemaining("2027-01-01", "09:00", month, now))
        assertFalse(Manager128Policy.isRemaining("2026-12-10", "invalid", month, now))
    }

    @Test fun rejectsRepeatedOrForwardActivityCursor() {
        assertTrue(Manager128Policy.validCursor(null, 8L, listOf(10L, 9L, 8L)))
        assertTrue(Manager128Policy.validCursor(8L, null, listOf(7L, 6L)))
        assertFalse(Manager128Policy.validCursor(8L, 8L, listOf(8L)))
        assertFalse(Manager128Policy.validCursor(null, 9L, listOf(10L, 8L)))
        assertFalse(Manager128Policy.validCursor(null, null, listOf(10L, 10L)))
    }
}
