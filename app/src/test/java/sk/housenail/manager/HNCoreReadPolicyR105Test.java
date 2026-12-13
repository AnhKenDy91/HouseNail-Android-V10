package sk.housenail.manager;

import org.junit.Test;
import static org.junit.Assert.*;

public final class HNCoreReadPolicyR105Test {
    @Test public void calendarRangeMatchesWorker() {
        assertTrue(HNCoreReadPolicyR105.calendarSupportsDelta("2026-12-01","2027-01-01"));
        assertFalse(HNCoreReadPolicyR105.calendarSupportsDelta("2026-12-01","2027-01-02"));
        assertFalse(HNCoreReadPolicyR105.calendarSupportsDelta("2026-02-30","2026-03-01"));
        assertFalse(HNCoreReadPolicyR105.calendarSupportsDelta("2026-12-02","2026-12-01"));
        assertTrue(HNCoreReadPolicyR105.calendarSupportsDelta("2026-12-13","2026-12-13"));
    }
    @Test public void noFallbackForUnauthorizedOrWrite() {
        assertTrue(HNCoreReadPolicyR105.optionalProtocolRejected("adminList",400,"SMART_SYNC_INVALID",""));
        assertTrue(HNCoreReadPolicyR105.optionalProtocolRejected("adminBookingConfig",400,"","Unknown action"));
        assertTrue(HNCoreReadPolicyR105.optionalProtocolRejected("adminList",400,"",
            "Yêu cầu không thể thực hiện. Vui lòng kiểm tra thông tin và thử lại."));
        assertFalse(HNCoreReadPolicyR105.optionalProtocolRejected("adminList",401,"SMART_SYNC_INVALID",""));
        assertFalse(HNCoreReadPolicyR105.optionalProtocolRejected("adminList",403,"SMART_SYNC_INVALID",""));
        assertFalse(HNCoreReadPolicyR105.optionalProtocolRejected("adminCreateBooking",400,"SMART_SYNC_INVALID",""));
        assertFalse(HNCoreReadPolicyR105.optionalProtocolRejected("adminList",500,"SMART_SYNC_INVALID",""));
        assertFalse(HNCoreReadPolicyR105.optionalProtocolRejected("adminList",400,"STAFF_CALENDAR_RANGE",""));
    }
    @Test public void scopeInvalidation() {
        assertTrue(HNCoreReadPolicyR105.sameReadScope(1,1,2,2,true));
        assertFalse(HNCoreReadPolicyR105.sameReadScope(1,2,2,2,true));
        assertFalse(HNCoreReadPolicyR105.sameReadScope(1,1,2,3,true));
        assertFalse(HNCoreReadPolicyR105.sameReadScope(1,1,2,2,false));
    }
    @Test public void versionCompatibility() {
        assertEquals("R92",HNCoreReadPolicyR105.backendBuild("R92",null));
        assertEquals("R98-smart-core-preview",HNCoreReadPolicyR105.backendBuild("R92","R98-smart-core-preview"));
        assertEquals("R92",HNCoreReadPolicyR105.backendBuild("R92","bad build"));
        assertEquals("R92",HNCoreReadPolicyR105.backendBuild("R92",""));
    }
}
