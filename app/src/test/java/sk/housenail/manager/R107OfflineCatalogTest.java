package sk.housenail.manager;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class R107OfflineCatalogTest {
    @Test public void keysAreBoundedAndDoNotIndexPrivateIdentifiers(){
        for(String s:Arrays.asList("calendar:2026-12-13","calendar:2024-02-29","members:1","members:100","report:2026-01-01:2026-12-31","staff-report:2026-12-13:2026-12-13"))assertTrue(s,R107OfflineCatalog.valid(s));
        for(String s:Arrays.asList("calendar:2026-02-29","calendar:2026-13-01","members:0","members:001","members:101","report:latest","report:2026-12-14:2026-12-13","report:2026-01-01:2027-01-02","history:0900000000","transport:foo","members:HNP012345","report:2026-12-13:2026-12-13:extra"))assertFalse(s,R107OfflineCatalog.valid(s));
    }
    @Test public void rolesNeverCrossAndNewestKeysAreUnique(){
        List<String> prior=Arrays.asList("report:2026-12-13:2026-12-13","calendar:2026-12-12","calendar:2026-12-12","staff-report:2026-12-13:2026-12-13","history:1234567");
        assertEquals(Arrays.asList("calendar:2026-12-12","staff-report:2026-12-13:2026-12-13"),R107OfflineCatalog.update(prior,"calendar:2026-12-12",true));
        assertEquals(Arrays.asList("report:2026-12-13:2026-12-13","calendar:2026-12-12"),R107OfflineCatalog.update(prior,"staff-report:2026-12-13:2026-12-13",false));
        List<String> many=new ArrayList<>();for(int i=0;i<400;i++)many.add("calendar:"+java.time.LocalDate.of(2026,1,1).plusDays(i));
        assertEquals(R107OfflineCatalog.LIMIT,R107OfflineCatalog.update(many,"members:1",false).size());
        assertEquals("members:1",R107OfflineCatalog.update(many,"members:1",false).get(0));
    }
    @Test public void onlyExactOpaqueReferencesAreAccepted(){
        String ref=String.join("",Collections.nCopies(64,"a"));
        assertTrue(R107OfflineCatalog.historyRef(ref));
        assertFalse(R107OfflineCatalog.historyRef(ref.toUpperCase(java.util.Locale.ROOT)));
        assertFalse(R107OfflineCatalog.historyRef("../"+ref));assertFalse(R107OfflineCatalog.historyRef("0901234567"));
        assertFalse(R107OfflineCatalog.historyRef(null));
    }
}
