package sk.housenail.manager;

import org.junit.Test;
import static org.junit.Assert.*;

public class R107ParityGuardTest {
    @Test public void printJournalsAreOwnerScoped(){
        String a=R107ParityGuard.printOwnerKey("owner\nalpha");
        assertNotNull(a);assertEquals(64,a.length());
        assertEquals(a,R107ParityGuard.printOwnerKey("owner\nalpha"));
        assertNotEquals(a,R107ParityGuard.printOwnerKey("owner\nbeta"));
        assertNull(R107ParityGuard.printOwnerKey("staff\nalpha"));
        assertNull(R107ParityGuard.printOwnerKey("owner\n"));
        assertNull(R107ParityGuard.printOwnerKey(null));
    }
    @Test public void pendingLotValidatesUuidAndCount(){
        String id="fedcba98-7654-4321-8765-123456789abc";
        assertTrue(R107ParityGuard.pendingLot(id,1));
        assertTrue(R107ParityGuard.pendingLot(id,2000));
        assertFalse(R107ParityGuard.pendingLot(id,0));
        assertFalse(R107ParityGuard.pendingLot(id,2001));
        assertFalse(R107ParityGuard.pendingLot("../"+id,100));
        assertFalse(R107ParityGuard.pendingLot("1-1-1-1-1",100));
        assertFalse(R107ParityGuard.pendingLot(null,100));
    }
    @Test public void notificationAgeIsBounded(){
        long now=1800000000L;
        assertTrue(R107ParityGuard.recentEvent(now,now));
        assertTrue(R107ParityGuard.recentEvent(now-1800,now));
        assertFalse(R107ParityGuard.recentEvent(now-1801,now));
        assertTrue(R107ParityGuard.recentEvent(now+60,now));
        assertFalse(R107ParityGuard.recentEvent(now+61,now));
        assertFalse(R107ParityGuard.recentEvent(0,now));
        assertFalse(R107ParityGuard.recentEvent(Long.MAX_VALUE,now));
    }
    @Test public void newBookingRequiresExactCurrentServerRow(){
        String id="booking-1",day="2026-12-13";
        assertTrue(R107ParityGuard.sameNewBooking(id,id,day,id,day,"active",false));
        assertFalse(R107ParityGuard.sameNewBooking(id,id,day,id,day,"cancelled",false));
        assertFalse(R107ParityGuard.sameNewBooking(id,id,day,id,day,"active",true));
        assertFalse(R107ParityGuard.sameNewBooking(id,"different",day,id,day,"active",false));
        assertFalse(R107ParityGuard.sameNewBooking(id,id,day,"other",day,"active",false));
        assertFalse(R107ParityGuard.sameNewBooking(id,id,day,id,"2026-12-14","active",false));
        assertFalse(R107ParityGuard.sameNewBooking(id,id,"2026-02-29",id,"2026-02-29","active",false));
        assertFalse(R107ParityGuard.sameNewBooking("", "",day,"",day,"active",false));
        assertFalse(R107ParityGuard.sameNewBooking(null,id,day,id,day,"active",false));
    }
}
