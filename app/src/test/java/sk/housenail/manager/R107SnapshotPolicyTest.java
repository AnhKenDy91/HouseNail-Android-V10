package sk.housenail.manager;

import org.junit.Test;
import static org.junit.Assert.*;

public class R107SnapshotPolicyTest {
    @Test public void onlySanitizedNonCalendarDisplaysUseLongRetention(){
        for(String k:new String[]{"display:members","display:members:1","display:report:latest","display:staff-report:latest","display:history:latest"})
            assertEquals("hash.long.bin",R107SnapshotPolicy.fileName("hash",k));
        for(String k:new String[]{"transport:report:latest","display:calendar:2026-12-13","transport:members","display:unknown","members"})
            assertEquals("hash.bin",R107SnapshotPolicy.fileName("hash",k));
    }
    @Test public void exactAgeBoundariesAndFutureRecords(){
        long now=40*R107SnapshotPolicy.DAY;
        for(long limit:new long[]{R107SnapshotPolicy.SHORT_AGE,R107SnapshotPolicy.DISPLAY_AGE,R107SnapshotPolicy.GRANT_AGE}){
            assertTrue(R107SnapshotPolicy.fresh(now-limit+1,now,limit));
            assertFalse(R107SnapshotPolicy.fresh(now-limit,now,limit));
            assertFalse(R107SnapshotPolicy.fresh(now+1,now,limit));
        }
        assertEquals(7*R107SnapshotPolicy.DAY,R107SnapshotPolicy.fileAge("hash.bin"));
        assertEquals(30*R107SnapshotPolicy.DAY,R107SnapshotPolicy.fileAge("hash.long.bin"));
        assertEquals(R107SnapshotPolicy.DAY,R107SnapshotPolicy.GRANT_AGE);
    }
    @Test public void twoStoresRespectCombinedBudgetAndRecordCount(){
        assertEquals(64L*1024*1024,R107SnapshotPolicy.LOCAL_BUDGET+R107SnapshotPolicy.VERIFIED_BUDGET);
        assertEquals(256,R107SnapshotPolicy.LOCAL_COUNT+R107SnapshotPolicy.VERIFIED_COUNT);
        long now=40*R107SnapshotPolicy.DAY;
        assertTrue(R107SnapshotPolicy.retain(now,now,"h.long.bin",1,R107SnapshotPolicy.LOCAL_BUDGET-1,R107SnapshotPolicy.LOCAL_COUNT-1));
        assertFalse(R107SnapshotPolicy.retain(now,now,"h.long.bin",2,R107SnapshotPolicy.LOCAL_BUDGET-1,0));
        assertFalse(R107SnapshotPolicy.retain(now,now,"h.long.bin",1,0,R107SnapshotPolicy.LOCAL_COUNT));
        assertFalse(R107SnapshotPolicy.retain(now,now,"h.long.bin",0,0,0));
        assertFalse(R107SnapshotPolicy.retain(now-8*R107SnapshotPolicy.DAY,now,"legacy.bin",1,0,0));
        assertTrue(R107SnapshotPolicy.retain(now-8*R107SnapshotPolicy.DAY,now,"h.long.bin",1,0,0));
    }
}
